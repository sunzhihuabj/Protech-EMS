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
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S38 工作台聚合回归（UI 开发包 03 规格阶段二）：GET /api/v1/workbench/summary。
 *  ①内部 job 落九板指标快照（CT.AMOUNT.MONTH / PRJ.PROGRESS.AVG 等可取数）；
 *  ②Administrator 造数：KB 卡片上板并打红灯（BLOCKED→AMBER）+ 发起审批（admin 自己审）；
 *  ③admin GET summary → code=0，greeting/today 非空，metrics 恰 4 项
 *    （快照型 value 可 null、待审批为实时数），红灯卡映射 bizType/level，
 *    待办映射 APPROVAL/title 拼接/waitingHours。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class S38WorkbenchSummaryTest {

    private static final long APPROVAL_TARGET_ID = 938001L;
    private static Long redCardId;

    @Autowired
    private TestRestTemplate rest;

    private static String token;

    private static final class Resp {
        final Map<String, Object> body;
        Resp(Map<String, Object> body) { this.body = body; }
        int code() {
            Object code = body.get("code");
            if (code == null) throw new AssertionError("非标准响应: " + body);
            return ((Number) code).intValue();
        }
        @SuppressWarnings("unchecked")
        <T> T data() { return (T) body.get("data"); }
        Map<String, Object> body() { return body; }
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

    private void loginAs(String username) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = Map.of("username", username, "password", "12345678", "client", "web");
        token = (String) ((Map<?, ?>) ((Map<?, ?>) rest
                .postForEntity("/api/v1/auth/login", new HttpEntity<>(body, headers), Map.class)
                .getBody()).get("data")).get("accessToken");
    }

    @Test
    @Order(1)
    @DisplayName("S38-① 内部 job 落指标快照（工作台快照型指标数据源）")
    void seedMetricSnapshots() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(com.projlife.security.web.InternalKeyFilter.HEADER, "dev-only-internal-key");
        Map<?, ?> resp = rest.exchange("/api/internal/jobs/kb/metric-fetch",
                HttpMethod.POST, new HttpEntity<>(headers), Map.class).getBody();
        assertEquals(0, ((Number) resp.get("code")).intValue(), String.valueOf(resp));
        int fetched = ((Number) ((Map<?, ?>) resp.get("data")).get("fetched")).intValue();
        assertTrue(fetched >= 2, "CT.AMOUNT.MONTH/PRJ.PROGRESS.AVG 在空库也应可取数，实测 fetched=" + fetched);
    }

    @Test
    @Order(2)
    @DisplayName("S38-② 造数：红灯卡（BLOCKED）+ 审批待办（admin 自审）")
    void seedRedLightAndApproval() {
        loginAs("Administrator");
        // KB 卡片：五要素齐 → 打红灯（BLOCKED→AMBER 灯）
        Map<String, Object> card = new HashMap<>();
        card.put("boardId", 1);
        card.put("title", "S38 工作台红灯验证：主设备到货阻塞吊装");
        card.put("ownerId", 30L);
        card.put("promiseDate", LocalDate.now().plusDays(7).toString());
        Resp created = post("/api/v1/kb/cards", card);
        assertEquals(0, created.code(), created.body().toString());
        redCardId = Long.valueOf(String.valueOf((Object) created.data()));
        Map<String, String> block = new HashMap<>();
        block.put("blockReason", "S38 验证：上游交付延期 5 天，吊装无法进场");
        Resp blocked = post("/api/v1/kb/cards/" + redCardId + "/block", block);
        assertEquals(0, blocked.code(), blocked.body().toString());
        // 审批：admin 发起、admin 审 → myPending 命中
        Map<String, Object> approval = new HashMap<>();
        approval.put("approvalType", "BUDGET");
        approval.put("targetId", APPROVAL_TARGET_ID);
        approval.put("targetDesc", "S38 工作台待办验证单");
        approval.put("chain", List.of(Map.of("approverId", 30)));
        Resp submitted = post("/api/v1/approval/submit", approval);
        assertEquals(0, submitted.code(), submitted.body().toString());
    }

    @Test
    @Order(3)
    @DisplayName("S38-③ 契约：code=0 + greeting/today + metrics 恰 4 项 + 红灯/待办映射")
    void summaryContract() {
        loginAs("Administrator");
        Resp resp = get("/api/v1/workbench/summary");
        assertEquals(0, resp.code(), resp.body().toString());
        Map<?, ?> data = resp.data();
        assertNotNull(data, "data 载荷");
        // greeting / today
        assertNotNull(data.get("greeting"), "greeting 非空");
        assertTrue(!String.valueOf(data.get("greeting")).isEmpty());
        assertTrue(String.valueOf(data.get("today")).contains("星期"),
                "today 应含星期几中文，实测 " + data.get("today"));
        // metrics：恰 4 项，key/label 齐；value 可 null（快照缺失隐藏是前端职责）
        List<?> metrics = (List<?>) data.get("metrics");
        assertNotNull(metrics);
        assertEquals(4, metrics.size(), "metrics 恰 4 项: " + metrics);
        Map<String, Map<?, ?>> byKey = new HashMap<>();
        for (Object m : metrics) {
            Map<?, ?> metric = (Map<?, ?>) m;
            assertNotNull(metric.get("key"));
            assertNotNull(metric.get("label"), "label 必填: " + metric);
            assertTrue(!String.valueOf(metric.get("label")).isEmpty());
            byKey.put(String.valueOf(metric.get("key")), metric);
            Object spark = metric.get("spark");
            if (spark != null) {
                assertTrue(((List<?>) spark).size() >= 8, "spark 有值必须 ≥8 点: " + metric);
            }
        }
        assertTrue(byKey.keySet().containsAll(
                List.of("signing", "projects", "overdue", "approve")), "key 全集: " + byKey.keySet());
        // 快照型：内部 job 已落快照 → value 非 null（COALESCE 空库也给 0，非造数）
        assertNotNull(byKey.get("signing").get("value"), "CT.AMOUNT.MONTH 快照已落，signing 应有值");
        assertNotNull(byKey.get("projects").get("value"), "PRJ.PROGRESS.AVG 快照已落，projects 应有值");
        // overdue=CT.PAYMENT.RATE：空库分母 0 不落快照 → value 可 null（不造假数）
        // approve=实时待审批数：admin 有 1 个 PENDING 节点
        Object approveValue = byKey.get("approve").get("value");
        assertNotNull(approveValue, "待审批数为实时计数，不应为 null");
        assertTrue(((Number) approveValue).intValue() >= 1, "admin 应有 ≥1 条待审批，实测 " + approveValue);
        // redLights：红灯卡映射 bizType=KB_CARD / level=AMBER / owner 人名
        List<?> redLights = (List<?>) data.get("redLights");
        assertNotNull(redLights, "红灯数组（可空）");
        Map<?, ?> light = (Map<?, ?>) redLights.stream()
                .filter(l -> String.valueOf(((Map<?, ?>) l).get("bizId")).equals(String.valueOf(redCardId)))
                .findFirst().map(o -> (Object) o).orElse(null);
        assertNotNull(light, "红灯卡应出现在 redLights: " + redLights);
        assertEquals("KB_CARD", light.get("bizType"));
        assertEquals("AMBER", light.get("level"), "BLOCKED 卡为 AMBER 灯");
        assertEquals("S38 工作台红灯验证：主设备到货阻塞吊装", light.get("title"));
        assertNotNull(light.get("owner"), "owner 应解析为 realName");
        assertTrue(String.valueOf(light.get("detail")).contains("延期"), "detail=卡点说明");
        // todos：APPROVAL 待办映射 title 拼接 / bizUrl / submitter / waitingHours
        List<?> todos = (List<?>) data.get("todos");
        assertNotNull(todos, "待办数组（可空）");
        Map<?, ?> todo = (Map<?, ?>) todos.stream()
                .filter(t -> String.valueOf(((Map<?, ?>) t).get("bizId")).equals(String.valueOf(APPROVAL_TARGET_ID)))
                .findFirst().map(o -> (Object) o).orElse(null);
        assertNotNull(todo, "审批待办应出现在 todos: " + todos);
        assertEquals("APPROVAL", todo.get("type"));
        String title = String.valueOf(todo.get("title"));
        assertTrue(title.startsWith("审批：") && title.contains("BUDGET") && title.contains("S38 工作台待办验证单"),
                "title 应拼接 approvalType+targetDesc，实测 " + title);
        assertEquals("/approval", todo.get("bizUrl"));
        assertNotNull(todo.get("submitter"), "submitter 应解析为提交人");
        assertNotNull(todo.get("waitingHours"), "waitingHours 向上取整");
        // Long→String 全局序列化（坑册既有项）：双类型防御解析
        Object whRaw = todo.get("waitingHours");
        long waitingHours = whRaw instanceof Number ? ((Number) whRaw).longValue() : Long.parseLong(String.valueOf(whRaw));
        assertTrue(waitingHours >= 0);
    }
}
