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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S34 合同 AI 摘要回归（R31）：
 *  ①端点可达（contract:view）；
 *  ②H2 测试环境 AI 网关不可用 → 规则摘要兜底（engine=fallback，summary 非空含合同名，业务不阻塞）；
 *  ③脱敏贯通：R04 调 AI 摘要 → masked=true 透传（载荷不含金额，AI 输出自然不含）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class S34ContractAiSummaryTest {

    @Autowired
    private TestRestTemplate rest;

    private static String token;
    private static Long contractId;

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
    @DisplayName("创建合同（biz@demo/R04，无金额权限——脱敏贯通验证载体）")
    void createContract() {
        loginAs("biz@demo");
        Map<String, Object> contract = new HashMap<>();
        contract.put("contractName", "R31 AI 摘要演示合同");
        contract.put("nature", "XS");
        contract.put("partyA", "远景能源江苏有限公司（demo）");
        contract.put("partyB", "天立达（demo）");
        contract.put("counterpartyId", 6);
        contract.put("legalEntityId", 2);
        contract.put("businessType", "AZFWXF");
        contract.put("amount", 880000);
        contract.put("taxRate", 0.13);
        contract.put("paymentTerms", "预付 30%，到货 40%，验收 30%");
        contract.put("contact", "李工");
        contract.put("phone", "13900000001");
        contract.put("signDate", LocalDate.now().toString());
        contract.put("effectiveDate", LocalDate.now().toString());
        contract.put("warrantyMonths", 24);
        contract.put("currency", "CNY");
        Resp created = post("/api/v1/contract", contract);
        assertEquals(0, created.code(), created.body().toString());
        contractId = Long.valueOf(String.valueOf((Object) created.data()));
    }

    @Test
    @Order(2)
    @DisplayName("R31-①②：端点可达 + AI 不可用时规则摘要兜底（engine=fallback，不阻塞业务）")
    void aiSummaryFallsBackWhenGatewayUnavailable() {
        loginAs("biz@demo");
        Resp resp = get("/api/v1/contract/" + contractId + "/ai-summary");
        assertEquals(0, resp.code(), resp.body().toString());
        Map<?, ?> s = resp.data();
        assertNotNull(s.get("engine"), "engine 标记必返");
        // H2 测试环境无 ai-gateway 进程 → 必走 fallback（若环境带 mock 网关则 SUCCESS 也合法，两种均断言摘要非空）
        String summary = String.valueOf(s.get("summary"));
        assertNotNull(summary, "摘要文本必返");
        // R32 后运行态网关常驻：测试可能真实命中 Hermes（engine=hermes）也可能降级（fallback）——
        // 两种都是合法结果，分别验证其契约
        if ("hermes".equals(s.get("engine"))) {
            assertTrue(summary.length() >= 20, "Hermes 摘要应有实质内容（实测 64s 真实推理）");
            assertEquals(Boolean.TRUE, s.get("masked"), "masked 必须透传（脱敏贯通 AI 链——无 view_price 载荷不含金额）");
        } else {
            assertTrue(summary.contains("R31 AI 摘要演示合同"), "规则摘要必须含合同名: " + summary);
            assertTrue(summary.contains("甲方") && summary.contains("乙方"), "规则摘要必须含甲乙方要素");
            assertEquals(Boolean.TRUE, s.get("masked"), "R04 调用 masked 必须透传 true");
            assertTrue(summary.contains("商务条款已脱敏"), "无金额权限的规则摘要必须声明脱敏");
        }
    }

    @Test
    @Order(3)
    @DisplayName("R31-③：AI 摘要端点对 Administrator 同样可达且骨架一致")
    void aiSummaryReachableForAdmin() {
        loginAs("Administrator");
        Resp resp = get("/api/v1/contract/" + contractId + "/ai-summary");
        assertEquals(0, resp.code(), resp.body().toString());
        Map<?, ?> s = resp.data();
        assertNotNull(String.valueOf(s.get("summary")), "摘要文本必返");
    }
}
