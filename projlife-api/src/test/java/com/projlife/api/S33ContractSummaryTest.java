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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S33 合同摘要脱敏回归（R30）：
 *  ①biz@demo（R04，无 contract:view_price）建合同；
 *  ②Administrator（R20，contract:view+view_price 双持）摘要 → 金额组有值、masked=false；
 *  ③biz@demo 摘要 → 金额组全 null + masked=true（BR-06/A-07 服务端收口唯一形态），
 *    非敏感骨架（编号/名称/状态）不受影响。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class S33ContractSummaryTest {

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
    @DisplayName("创建合同（biz@demo/R04，无金额权限）")
    void createContract() {
        loginAs("biz@demo");
        Map<String, Object> contract = new HashMap<>();
        contract.put("contractName", "R30 摘要脱敏演示合同");
        contract.put("nature", "CG");
        contract.put("partyA", "远景能源江苏有限公司（demo）");
        contract.put("partyB", "天立达（demo）");
        contract.put("counterpartyId", 6);
        contract.put("legalEntityId", 2);
        contract.put("businessType", "AZFWXF");
        contract.put("amount", 500000);
        contract.put("taxRate", 0.13);
        contract.put("paymentTerms", "预付 30%，到货 40%，验收 30%");
        contract.put("contact", "王工");
        contract.put("phone", "13900000000");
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
    @DisplayName("R30-①：有金额权限（Administrator/R20 含 contract:view+view_price）摘要金额组有值")
    void summaryWithPricePermissionShowsAmount() {
        // 锚点修正：fin@demo/R15 仅持 view_price 无 contract:view（"持币不看账"角色设计），
        // 摘要端点 contract:view 会先拦——有值对照组必须是同时持有两权限的 R20
        loginAs("Administrator");
        Resp resp = get("/api/v1/contract/" + contractId + "/summary");
        assertEquals(0, resp.code(), resp.body().toString());
        Map<?, ?> s = resp.data();
        assertEquals(Boolean.FALSE, s.get("masked"), "R20 持有 view_price，masked 应为 false");
        assertNotNull(s.get("amount"), "有权限时合同金额必须有值");
        assertTrue(((Number) s.get("amount")).doubleValue() > 0, "金额应为正数");
        assertEquals("R30 摘要脱敏演示合同", s.get("contractName"));
    }

    @Test
    @Order(3)
    @DisplayName("R30-②：无金额权限（biz@demo/R04）金额组全 null + masked=true，骨架不受影响")
    void summaryWithoutPricePermissionMasksAmount() {
        loginAs("biz@demo");
        Resp resp = get("/api/v1/contract/" + contractId + "/summary");
        assertEquals(0, resp.code(), resp.body().toString());
        Map<?, ?> s = resp.data();
        assertEquals(Boolean.TRUE, s.get("masked"), "R04 无 view_price，masked 应为 true");
        assertNull(s.get("amount"), "无权限时金额必须为 null（A-07 服务端置 null 唯一形态）");
        assertNull(s.get("taxRate"), "无权限时税率必须为 null");
        assertNull(s.get("paymentTerms"), "无权限时付款条款必须为 null");
        assertNull(s.get("invoicedSum"), "无权限时累计开票必须为 null");
        assertNull(s.get("receivedSum"), "无权限时累计回款必须为 null");
        assertEquals("R30 摘要脱敏演示合同", s.get("contractName"), "名称不受脱敏影响");
        assertEquals("DRAFT", s.get("status"), "状态不受脱敏影响");
        // DRAFT 草稿未走用印取号 → contractNo=null 是正确业务形态（列表"（未用印）"占位同源口径）
    }

    @Test
    @Order(4)
    @DisplayName("R32 P0-1：列表/详情存量端点同样脱敏（专家评审 P0 修复回归）")
    void listAndDetailAlsoMaskAmount() {
        loginAs("biz@demo");
        Resp list = get("/api/v1/contract?pageNum=1&pageSize=5");
        assertEquals(0, list.code(), list.body().toString());
        Map<?, ?> page = list.data();
        assertNotNull(page, "PageResp 载荷");
        java.util.List<?> records = (java.util.List<?>) page.get("records");
        assertNotNull(records);
        assertTrue(!records.isEmpty(), "应有 biz@demo 自建合同");
        for (Object row : records) {
            Map<?, ?> c = (Map<?, ?>) row;
            assertNull(c.get("amount"), "R04 无 view_price：列表行金额必须为 null（A-07 唯一形态）");
            assertNull(c.get("taxRate"), "列表行税率必须为 null");
        }
        Resp detail = get("/api/v1/contract/" + contractId);
        assertEquals(0, detail.code(), detail.body().toString());
        Map<?, ?> c = detail.data();
        assertNull(c.get("amount"), "R04 无 view_price：详情金额必须为 null");
        assertNull(c.get("paymentTerms"), "详情付款条款必须为 null");
        assertEquals("R30 摘要脱敏演示合同", c.get("contractName"), "名称不受脱敏影响");
    }
}
