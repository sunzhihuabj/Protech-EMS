package com.projlife.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S43 九板红灯预警回归（R45，docs/KB-REDLIGHT-ROLES.md）：
 * ①建两张红灯卡（biz 名下/eng 名下）+ 指标红灯 → 数据范围四档过滤
 *   （admin ALL 全见 / biz SELF 仅本人 / boss DEPT 本部门责任人 / eng PROJECT 仅本人+相关板指标）；
 * ②升级通知补发（backdoor 置 updated_at → escalate → CRITICAL）；
 * ③责任人四类操作（progress/replan/link/followup）+ 跟进提醒扫描（内部端点，CAS 清空）；
 * ④跨部门协同全流程（发起→受理→重复受理 400 幂等阻断）；
 * ⑤统计端点（总量/等级占比/板分布/闭环时效）。
 * 坑位：JUnit5 每方法新建实例——跨 @Order 状态一律 static（S40 教训）；
 * 预期 4xx 的 POST 一律 JDK HttpClient 直发（TestRestTemplate 4xx+POST 抛 HttpRetryException）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class S43RedLightTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static String token;
    private static Long cardBiz;    // 责任人=biz(user 2, 部门 4)，admin 创建
    private static Long cardEng;    // 责任人=eng(user 4, 部门 15)，admin 创建，承诺日已过
    private static Long coopId;
    private static String metricCode = "S43.TEST.RED";

    private static final class Resp {
        final Map<String, Object> body;

        Resp(Map<String, Object> body) {
            this.body = body;
        }

        int code() {
            Object code = body.get("code");
            if (code == null) {
                throw new AssertionError("非标准响应: " + body);
            }
            return ((Number) code).intValue();
        }

        @SuppressWarnings("unchecked")
        <T> T data() {
            return (T) body.get("data");
        }

        Map<String, Object> body() {
            return body;
        }
    }

    private Resp post(String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return new Resp(rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class).getBody());
    }

    private Resp get(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return new Resp(rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), Map.class).getBody());
    }

    /** 预期 4xx 的 POST：JDK HttpClient 直发，拿到真实响应体（TestRestTemplate 4xx+POST 会抛异常） */
    @SuppressWarnings("unchecked")
    private Map<String, Object> postRaw(String path, String json) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(rest.getRootUri() + path))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        HttpResponse<String> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
        return new com.fasterxml.jackson.databind.ObjectMapper().readValue(resp.body(), Map.class);
    }

    private void loginAs(String username) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = Map.of("username", username, "password", "12345678", "client", "web");
        token = (String) ((Map<?, ?>) ((Map<?, ?>) rest
                .postForEntity("/api/v1/auth/login", new HttpEntity<>(body, headers), Map.class)
                .getBody()).get("data")).get("accessToken");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> redRows(String levels) {
        Resp resp = get("/api/v1/kb/redlights?pageNum=1&pageSize=50"
                + (levels == null || levels.isEmpty() ? "" : "&levels=" + levels));
        assertEquals(0, resp.code(), resp.body().toString());
        Map<String, Object> page = resp.data();
        return (List<Map<String, Object>>) page.get("records");
    }

    /** 按 id 取卡片行（限定 type=CARD——卡片/快照各自自增 id 会撞号，必须按类型区分） */
    private Map<String, Object> cardRow(List<Map<String, Object>> rows, Long id) {
        return rows.stream()
                .filter(r -> "CARD".equals(r.get("type"))
                        && Long.valueOf(String.valueOf(r.get("id"))).equals(id))
                .findFirst().orElse(null);
    }

    @Test
    @Order(1)
    @DisplayName("S43-①：建两张红灯卡（biz 名下/eng 名下，后者承诺日已过）")
    void createRedCards() {
        loginAs("admin@demo");
        Resp bizCard = post("/api/v1/kb/cards", Map.of(
                "boardId", 2, "title", "S43 物料短缺交付受阻卡", "ownerId", 2, "promiseDate", "2026-12-20"));
        assertEquals(0, bizCard.code(), bizCard.body().toString());
        // 全局 Long→字符串序列化（R41 已知口径），id 一律字符串解析；
        // 显式 Object 接收——泛型 T 直接喂 String.valueOf 会被推断成 char[] 重载（运行时 CCE）
        Object bizId = bizCard.data();
        cardBiz = Long.valueOf(String.valueOf(bizId));

        Resp engCard = post("/api/v1/kb/cards", Map.of(
                "boardId", 3, "title", "S43 现场安装无图纸卡点", "ownerId", 4, "promiseDate", "2026-11-01"));
        assertEquals(0, engCard.code(), engCard.body().toString());
        Object engId = engCard.data();
        cardEng = Long.valueOf(String.valueOf(engId));

        assertEquals(0, post("/api/v1/kb/cards/" + cardBiz + "/block",
                Map.of("blockReason", "关键物料断供，交付计划无法执行")).code());
        assertEquals(0, post("/api/v1/kb/cards/" + cardEng + "/block",
                Map.of("blockReason", "现场图纸未审批放行，安装停滞")).code());
    }

    @Test
    @Order(2)
    @DisplayName("S43-②：ALL 档（admin）全见 + 分级/逾期字段正确")
    void scopeAll() {
        loginAs("admin@demo");
        List<Map<String, Object>> rows = redRows("CRITICAL,HIGH");
        assertTrue(rows.size() >= 2, "ALL 档应至少见 2 张红灯卡，实际 " + rows.size() + " 行：" + rows);
        Map<String, Object> eng = cardRow(rows, cardEng);
        assertNotNull(eng, "应含 cardEng 行");
        assertEquals("HIGH", eng.get("severity"), "未升级红灯应为 HIGH");
        assertTrue(Integer.parseInt(String.valueOf(eng.get("overdueDays"))) >= 30, "承诺日 2026-11-01 已逾期 ≥30 天");
        assertNotNull(eng.get("ownerName"), "责任人姓名必须解析（非裸工号）");
    }

    @Test
    @Order(3)
    @DisplayName("S43-③：SELF 档（biz@demo R04）仅见本人名下，不见 eng 名下")
    void scopeSelf() {
        loginAs("biz@demo");
        List<Map<String, Object>> rows = redRows(null);
        assertNotNull(cardRow(rows, cardBiz), "SELF 应见本人名下 cardBiz");
        assertNull(cardRow(rows, cardEng), "SELF 不得见 eng 名下 cardEng");
    }

    @Test
    @Order(4)
    @DisplayName("S43-④：DEPT 档（boss@demo R05 商务部）仅见部门内责任人红灯")
    void scopeDept() {
        loginAs("boss@demo");
        List<Map<String, Object>> rows = redRows(null);
        assertNotNull(cardRow(rows, cardBiz), "DEPT 档应见同部门责任人（biz 部门 4）的 cardBiz");
        assertNull(cardRow(rows, cardEng), "DEPT 档不得见其他部门（eng 部门 15）的 cardEng");
        for (Map<String, Object> row : rows) {
            if ("CARD".equals(row.get("type"))) {
                assertEquals("4", String.valueOf(row.get("ownerDeptId")),
                        "DEPT 档所有卡片行责任人部门必须等于登录人部门 4");
            }
        }
    }

    @Test
    @Order(5)
    @DisplayName("S43-⑤：PROJECT 档（eng@demo R14）仅本人名下 + 本人相关板的指标红灯")
    void scopeProject() {
        loginAs("admin@demo");
        assertEquals(0, post("/api/v1/kb/metrics", Map.of(
                "metricCode", metricCode, "boardId", 3, "metricName", "S43 演示指标", "target", 100)).code());
        Resp snap = post("/api/v1/kb/metrics/" + metricCode + "/snapshots",
                Map.of("period", "2026-12", "value", "60"));
        assertEquals(0, snap.code(), snap.body().toString());
        assertEquals("RED", ((Map<?, ?>) snap.data()).get("status"), "60/100 <0.8 应红");

        loginAs("eng@demo");
        List<Map<String, Object>> rows = redRows("CRITICAL,HIGH,MEDIUM");
        assertNotNull(cardRow(rows, cardEng), "PROJECT 档应见本人名下 cardEng");
        assertNull(cardRow(rows, cardBiz), "PROJECT 档不得见 biz 名下 cardBiz");
        assertTrue(rows.stream().anyMatch(r -> "METRIC".equals(r.get("type"))
                        && metricCode.equals(r.get("bizKey"))),
                "eng 在板 3 有卡片，应见板 3 的指标红灯行");
        loginAs("biz@demo");
        assertFalse(redRows("CRITICAL,HIGH,MEDIUM").stream()
                        .anyMatch(r -> "METRIC".equals(r.get("type")) && metricCode.equals(r.get("bizKey"))),
                "biz 在板 3 无卡片，不得见该板指标红灯");
    }

    @Test
    @Order(6)
    @DisplayName("S43-⑥：升级通知补发（backdoor 置 4 天前 → escalate → CRITICAL）")
    void escalateNotifies() {
        loginAs("admin@demo");
        jdbcTemplate.update("UPDATE kb_card SET updated_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusDays(4)), cardBiz);
        Long backdoor = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM kb_card WHERE id = ? AND status = 'BLOCKED' AND updated_at < ?",
                Long.class, cardBiz, Timestamp.valueOf(LocalDateTime.now().minusDays(3)));
        Resp escalated = post("/api/v1/kb/cards/escalate", Map.of());
        assertEquals(0, escalated.code(), escalated.body().toString());
        assertTrue(((Number) escalated.data()).intValue() >= 1,
                "应至少升级 1 张（backdoor 命中=" + backdoor + "，响应=" + escalated.body() + "）");
        Map<String, Object> row = cardRow(redRows(null), cardBiz);
        assertNotNull(row, "升级后应仍见 cardBiz");
        assertEquals("CRITICAL", row.get("severity"), "升级后应为 CRITICAL");
    }

    @Test
    @Order(7)
    @DisplayName("S43-⑦：责任人操作（progress/replan/link）全链路日志留痕")
    void interactions() {
        loginAs("admin@demo");
        assertEquals(0, post("/api/v1/kb/cards/" + cardEng + "/progress",
                Map.of("note", "已联系工艺组加急审批图纸")).code());
        assertEquals(0, post("/api/v1/kb/cards/" + cardEng + "/replan",
                Map.of("promiseDate", "2027-01-15", "note", "图纸审批通过后重排")).code());
        assertEquals(0, post("/api/v1/kb/cards/" + cardEng + "/link",
                Map.of("bizType", "MO", "bizNo", "MO-2026-0001")).code());
        Resp logs = get("/api/v1/kb/cards/" + cardEng + "/logs");
        assertEquals(0, logs.code(), logs.body().toString());
        String actions = logs.data().toString();
        assertTrue(actions.contains("PROGRESS") && actions.contains("REPLAN") && actions.contains("LINK"),
                "时间线应含三类动作：" + actions);
        // 列表行同步反映全链路字段
        Map<String, Object> row = cardRow(redRows(null), cardEng);
        assertNotNull(row, "应含 cardEng 行");
        assertEquals("MO", row.get("bizType"), "关联单据类型应回显");
        assertEquals("MO-2026-0001", row.get("bizNo"), "关联单据编号应回显");
    }

    @Test
    @Order(8)
    @DisplayName("S43-⑧：跟进提醒（followup → 内部扫描通知并 CAS 清空）")
    void followupRemind() {
        loginAs("admin@demo");
        String at = LocalDateTime.now().plusMinutes(2).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        assertEquals(0, post("/api/v1/kb/cards/" + cardEng + "/followup",
                Map.of("nextFollowupAt", at, "note", "提醒跟进图纸审批")).code());
        // 提醒时间必须"已到期"才进扫描集——backdoor 拨到 1 分钟前（服务层校验只允许设未来时间）
        jdbcTemplate.update("UPDATE kb_card SET next_followup_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)), cardEng);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Key", "dev-only-internal-key");
        headers.setBearerAuth(token);
        Resp scan = new Resp(rest.exchange("/api/internal/jobs/kb/followup-remind", HttpMethod.POST,
                new HttpEntity<>(null, headers), Map.class).getBody());
        assertEquals(0, scan.code(), scan.body().toString());
        assertTrue(((Number) scan.data()).intValue() >= 1, "应至少提醒 1 张到期卡");

        Map<String, Object> row = cardRow(redRows(null), cardEng);
        assertNotNull(row, "应含 cardEng 行");
        assertNull(row.get("nextFollowupAt"), "提醒后 next_followup_at 应清空（一次性）");
        String actions = get("/api/v1/kb/cards/" + cardEng + "/logs").data().toString();
        assertTrue(actions.contains("FOLLOWUP_NOTIFIED"), "时间线应含 FOLLOWUP_NOTIFIED");
    }

    @Test
    @Order(9)
    @DisplayName("S43-⑨：跨部门协同全流程（发起→受理→重复受理 400 阻断）")
    void cooperationFlow() throws Exception {
        loginAs("biz@demo");
        Resp created = post("/api/v1/kb/cards/" + cardBiz + "/cooperations", Map.of(
                "toDeptId", 15, "requestType", "SUPPORT", "message", "请工程技术部支援现场调试与图纸放行"));
        assertEquals(0, created.code(), created.body().toString());
        coopId = Long.valueOf(String.valueOf(((Map<?, ?>) created.data()).get("id")));

        loginAs("eng@demo");
        assertEquals(0, post("/api/v1/kb/cooperations/" + coopId + "/respond",
                Map.of("accept", true, "respondMessage", "明日安排工程师支援")).code());

        Map<String, Object> twice = postRaw("/api/v1/kb/cooperations/" + coopId + "/respond",
                "{\"accept\":true,\"respondMessage\":\"再次受理\"}");
        assertTrue(((Number) twice.get("code")).intValue() != 0
                        && String.valueOf(twice.get("message")).contains("不可重复受理"),
                "重复受理应业务阻断（幂等）：" + twice);

        String actions = get("/api/v1/kb/cards/" + cardBiz + "/logs").data().toString();
        assertTrue(actions.contains("COOPERATE") && actions.contains("COOP_ACCEPT"),
                "卡片时间线应含协同发起与受理：" + actions);
    }

    @Test
    @Order(10)
    @DisplayName("S43-⑩：统计端点（总量/等级占比/板分布/闭环时效结构完整）")
    void stats() {
        loginAs("admin@demo");
        Resp resp = get("/api/v1/kb/redlights/stats");
        assertEquals(0, resp.code(), resp.body().toString());
        Map<String, Object> stats = resp.data();
        assertTrue(Long.parseLong(String.valueOf(stats.get("total"))) >= 2, "红灯总量 ≥2");
        assertNotNull(stats.get("severity"), "等级占比必须有");
        assertFalse(((List<?>) stats.get("boards")).isEmpty(), "板分布必须有");
        assertNotNull(stats.get("closure"), "闭环时效必须有");
    }

    private static void assertNull(Object actual, String message) {
        if (actual != null) {
            throw new AssertionError(message + "，实际 " + actual);
        }
    }
}
