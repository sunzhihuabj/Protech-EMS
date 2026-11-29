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

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S41 商机 Mapper 绑定回归（R41：@DataScopeRule 重声明 BaseMapper 方法缺 SQL → BindingException）：
 * 运行态实证 CrmOpportunityMapper.selectPage/selectList 报 Invalid bound statement（浏览器走查抓到，
 * S9S10 只调详情不调分页=测试盲区）。三条端点活 + SELF 档分页可见本人数据。
 * 修复口径：照 SysUserMapper.selectUserPage 先例补 @Select + ${ew.customSqlSegment}（03 册 §1.1）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class S41CrmMapperBindingTest {

    @Autowired
    private TestRestTemplate rest;

    // JUnit 5 默认每方法新建实例：跨 @Order 用例状态必须 static（S11/S40 同范式）
    private static String token;

    private void loginAs(String username) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = Map.of("username", username, "password", "12345678", "client", "web");
        Map<?, ?> resp = rest.postForEntity("/api/v1/auth/login", new HttpEntity<>(body, headers), Map.class).getBody();
        token = (String) ((Map<?, ?>) resp.get("data")).get("accessToken");
    }

    private int getCode(Map<?, ?> resp) {
        Object code = resp.get("code");
        return code instanceof Number ? ((Number) code).intValue() : 9001;
    }

    private Map<?, ?> get(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), Map.class).getBody();
    }

    @Test
    @Order(1)
    @DisplayName("S41-①：biz@demo 建商机（前置数据，SELF 档属主）")
    void setup() {
        loginAs("biz@demo");
        Map<String, Object> opp = new HashMap<>();
        opp.put("oppName", "S41 商机绑定回归（demo）");
        opp.put("customerId", 1);
        opp.put("expectAmount", 80000);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        org.springframework.http.ResponseEntity<Map> created = rest.exchange("/api/v1/crm/opportunities",
                HttpMethod.POST, new HttpEntity<>(opp, headers), Map.class);
        assertEquals(0, getCode(created.getBody()), "建商机应成功：" + created.getBody());
    }

    @Test
    @Order(2)
    @DisplayName("S41-②：商机分页端点活（selectPage 绑定修复）")
    void opportunityPageOk() {
        loginAs("biz@demo");
        Map<?, ?> resp = get("/api/v1/crm/opportunities?pageNum=1&pageSize=20");
        assertEquals(0, getCode(resp), "商机分页应 200（selectPage BindingException 修复）：" + resp);
        Map<?, ?> data = (Map<?, ?>) resp.get("data");
        assertTrue(((Number) Long.parseLong(String.valueOf(data.get("total")))).longValue() >= 1,
                "SELF 档分页应含本用例所建商机");
    }

    @Test
    @Order(3)
    @DisplayName("S41-③：销售漏斗端点活（selectList 绑定修复）")
    void funnelOk() {
        loginAs("biz@demo");
        Map<?, ?> resp = get("/api/v1/crm/funnel");
        assertEquals(0, getCode(resp), "漏斗统计应 200（selectList BindingException 修复）：" + resp);
    }

    @Test
    @Order(4)
    @DisplayName("S41-④：转化率按来源端点活（selectList 第二调用方）")
    void conversionOk() {
        loginAs("biz@demo");
        Map<?, ?> resp = get("/api/v1/crm/quotations/conversion-by-source");
        assertEquals(0, getCode(resp), "转化率统计应 200：" + resp);
    }
}
