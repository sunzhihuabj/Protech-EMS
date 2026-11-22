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

import com.projlife.cost.entity.CostBudget;
import com.projlife.cost.mapper.CostBudgetMapper;
import com.projlife.cost.mapper.CostItemMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S8 E2E（V4-05 M12 验收）：成本七项归集/合计校验/超支预警/EVM/VAGUE 拦截/红灯卡点必填/3 天升级。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class S8FlowTest {

    @Autowired
    private TestRestTemplate rest;

    /** 预算无创建端点（仅服务层消费），造数直连 mapper（S32 同款进程内直连模式） */
    @Autowired
    private CostBudgetMapper budgetMapper;

    @Autowired
    private CostItemMapper itemMapper;

    private static String token;
    private static Long cardId;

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

        Long longData() {
            Object d = body.get("data");
            return d == null ? null : Long.valueOf(String.valueOf(d));
        }

        Map<String, Object> body() {
            return body;
        }
    }

    private Resp get(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return new Resp(rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), Map.class).getBody());
    }

    private Resp post(String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return new Resp(rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class).getBody());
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
    @DisplayName("FR-COST-01/02：成本归集 + 七项合计校验")
    void costItems() {
        loginAs("fin@demo");
        assertEquals(0, post("/api/v1/cost/items",
                Map.of("projectId", 1, "costType", "MATERIAL", "amount", 300000,
                        "sourceType", "MANUAL", "occurredDate", LocalDate.now().toString())).code());
        assertEquals(0, post("/api/v1/cost/items",
                Map.of("projectId", 1, "costType", "LABOR", "amount", 100000,
                        "sourceType", "MANUAL", "occurredDate", LocalDate.now().toString())).code());
        Resp summary = get("/api/v1/cost/project/1/summary");
        assertEquals(0, summary.code());
        Map<String, Object> data = summary.data();
        @SuppressWarnings("unchecked")
        Map<String, Object> byType = (Map<String, Object>) data.get("byType");
        assertEquals(0, new BigDecimal("300000").compareTo(new BigDecimal(String.valueOf(byType.get("MATERIAL")))),
                "材料成本合计");
        assertEquals(0, new BigDecimal("400000").compareTo(new BigDecimal(String.valueOf(data.get("total")))),
                "总成本 400000");
    }

    @Test
    @Order(2)
    @DisplayName("FR-COST-07：超支预警三档——NO_BUDGET→GREEN→RED(超 20% 红灯)")
    void overrunCheck() {
        // 专用隔离项目 id（成本/预算表无 FK 校验；避开共享项目 1 的跨用例污染，保证数值断言确定性）
        final long projectId = 980801L;
        List<Long> itemIds = new ArrayList<>();
        loginAs("fin@demo");

        // 档 1：无预算 → NO_BUDGET
        Resp noBudget = get("/api/v1/cost/project/" + projectId + "/overrun");
        assertEquals(0, noBudget.code(), noBudget.body().toString());
        Map<String, Object> noBudgetData = noBudget.data();
        assertEquals("NO_BUDGET", noBudgetData.get("level"), "无预算必须判 NO_BUDGET");

        // 造 APPROVED 预算 400000（status=APPROVED 才计入 overrunCheck 口径）
        CostBudget budget = new CostBudget();
        budget.setProjectId(projectId);
        budget.setVersion("S8R1");
        budget.setCostCategory("MATERIAL");
        budget.setBudgetAmount(new BigDecimal("400000"));
        budget.setStatus("APPROVED");
        budgetMapper.insert(budget);

        // 档 2：成本 400000 = 预算 400000 → 超支 0% → GREEN
        Resp m1 = post("/api/v1/cost/items",
                Map.of("projectId", (int) projectId, "costType", "MATERIAL", "amount", 300000,
                        "sourceType", "MANUAL", "occurredDate", LocalDate.now().toString()));
        assertEquals(0, m1.code(), m1.body().toString());
        itemIds.add(m1.longData());
        Resp l1 = post("/api/v1/cost/items",
                Map.of("projectId", (int) projectId, "costType", "LABOR", "amount", 100000,
                        "sourceType", "MANUAL", "occurredDate", LocalDate.now().toString()));
        assertEquals(0, l1.code(), l1.body().toString());
        itemIds.add(l1.longData());
        Resp green = get("/api/v1/cost/project/" + projectId + "/overrun");
        assertEquals(0, green.code(), green.body().toString());
        Map<String, Object> greenData = green.data();
        assertEquals("GREEN", greenData.get("level"), "超支 0% 必须为 GREEN");
        assertEquals(0, new BigDecimal("400000").compareTo(
                new BigDecimal(String.valueOf(greenData.get("budget")))), "预算口径回读");
        assertEquals(0, new BigDecimal("400000").compareTo(
                new BigDecimal(String.valueOf(greenData.get("actual")))), "实际成本口径回读");

        // 档 3：追加成本 200000 → 600000/400000 超支 50% ≥20% → RED 红灯
        Resp m2 = post("/api/v1/cost/items",
                Map.of("projectId", (int) projectId, "costType", "MATERIAL", "amount", 200000,
                        "sourceType", "MANUAL", "occurredDate", LocalDate.now().toString()));
        assertEquals(0, m2.code(), m2.body().toString());
        itemIds.add(m2.longData());
        Resp red = get("/api/v1/cost/project/" + projectId + "/overrun");
        assertEquals(0, red.code(), red.body().toString());
        Map<String, Object> data = red.data();
        assertEquals("RED", data.get("level"), "超支 ≥20% 必须亮红灯（FR-COST-07）");
        assertNotNull(data.get("message"), "红灯必须带预警文案");
        assertTrue(String.valueOf(data.get("message")).contains("红灯"),
                "预警文案须标明红灯： " + data.get("message"));
        assertEquals(0, new BigDecimal("0.5000").compareTo(
                new BigDecimal(String.valueOf(data.get("overrunPct")))), "超支比例 = (600000-400000)/400000 = 0.5000");
        assertEquals(0, new BigDecimal("600000").compareTo(
                new BigDecimal(String.valueOf(data.get("actual")))), "实际成本累计 600000");

        // 清理回归数据（专用项目 id 无其他用例依赖）
        for (Long id : itemIds) {
            itemMapper.deleteById(id);
        }
        budgetMapper.deleteById(budget.getId());
    }

    @Test
    @Order(3)
    @DisplayName("FR-COST-05：EVM — SPI/CPI 计算")
    void evm() {
        Resp evm = post("/api/v1/cost/evm",
                Map.of("projectId", "1", "date", LocalDate.now().toString(),
                        "pv", "100000", "ev", "80000", "ac", "90000"));
        assertEquals(0, evm.code(), evm.body().toString());
        Map<String, Object> data = evm.data();
        // SPI = 80000/100000 = 0.8000; CPI = 80000/90000 = 0.8889
        assertEquals(0, new BigDecimal("0.8000").compareTo(new BigDecimal(String.valueOf(data.get("spi")))), "SPI");
        assertEquals(0, new BigDecimal("0.8889").compareTo(new BigDecimal(String.valueOf(data.get("cpi")))), "CPI");
    }

    @Test
    @Order(4)
    @DisplayName("FR-KB-04/05：五要素缺一拒绝 + VAGUE 拦截（UC-KB-01）")
    void cardVagueAndElements() {
        loginAs("biz@demo");
        // VAGUE 拦截
        Resp vague = post("/api/v1/kb/cards",
                Map.of("boardId", 1, "title", "跟进客户", "ownerId", 2,
                        "promiseDate", LocalDate.now().plusDays(7).toString()));
        assertEquals(1001, vague.code(), "VAGUE 应拦截");
        // 缺承诺日
        Resp noPromise = post("/api/v1/kb/cards",
                Map.of("boardId", 1, "title", "交付风场安装方案 V1", "ownerId", 2));
        assertEquals(1001, noPromise.code(), "缺承诺日应拒绝");
    }

    @Test
    @Order(5)
    @DisplayName("FR-KB-04/06：建卡成功 + 红灯卡点必填（UC-KB-02）")
    void cardBlockAndClose() {
        loginAs("biz@demo");
        Resp created = post("/api/v1/kb/cards",
                Map.of("boardId", 1, "title", "交付风场安装方案 V1（demo）", "ownerId", 2,
                        "promiseDate", LocalDate.now().plusDays(7).toString()));
        assertEquals(0, created.code(), created.body().toString());
        cardId = created.longData();

        // 红灯不填卡点（或 <5 字）→ 拒绝
        Resp noReason = post("/api/v1/kb/cards/" + cardId + "/block", Map.of("blockReason", "缺"));
        assertEquals(5001, noReason.code(), "红灯卡点必填");
        // 正常红灯
        assertEquals(0, post("/api/v1/kb/cards/" + cardId + "/block",
                Map.of("blockReason", "设备到货延迟 5 天，影响安装进度")).code());
    }

    @Test
    @Order(6)
    @DisplayName("FR-KB-07/10：红灯升级 + 三问过堂闭环")
    void escalateAndClose() {
        assertEquals(0, post("/api/v1/kb/cards/escalate", null).code());
        Resp closed = post("/api/v1/kb/cards/" + cardId + "/close",
                Map.of("solution", "设备已到货并安装完毕（demo 三问闭环）"));
        assertEquals(0, closed.code(), closed.body().toString());
    }
}
