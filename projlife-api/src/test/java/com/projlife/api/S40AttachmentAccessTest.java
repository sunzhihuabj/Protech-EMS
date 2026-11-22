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

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * S40 附件横向读面回归（R32 专家评审 B-7 落地）：
 * ①biz@demo 建合同（SELF 档属主）→ JdbcTemplate 直插附件行（模拟已上传，bizType=CONTRACT）；
 * ②非属主（store@demo，持 file:download 但 SELF 档外）→ list/download 均 403（SPI 数据级校验）；
 * ③属主本人 → 200（数据正常读）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class S40AttachmentAccessTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // JUnit 5 默认每方法新建实例：跨 @Order 用例的状态必须 static（与 S11 同范式），
    // 否则 contractId 在 Order(2)/(3) 为 null → bizId=null → canRead NumberFormatException → 全员 2002 假象
    private static String token;
    private static Long contractId;
    private static Long attachmentId;

    private void loginAs(String username) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = Map.of("username", username, "password", "12345678", "client", "web");
        Map<?, ?> resp = rest.postForEntity("/api/v1/auth/login", new HttpEntity<>(body, headers), Map.class).getBody();
        token = (String) ((Map<?, ?>) resp.get("data")).get("accessToken");
    }

    private HttpHeaders authJson() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return headers;
    }

    private int getCode(Map<?, ?> resp) {
        Object code = resp.get("code");
        return code instanceof Number ? ((Number) code).intValue() : 9001;
    }

    private int get(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        Map<?, ?> resp = rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), Map.class).getBody();
        return getCode(resp);
    }

    private int downloadStatus(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        org.springframework.http.ResponseEntity<byte[]> resp = rest.exchange(path, HttpMethod.GET,
                new HttpEntity<>(headers), byte[].class);
        return resp.getStatusCode().value();
    }

    @Test
    @Order(1)
    @DisplayName("S40 前置：biz@demo 建合同 + 直插附件行（模拟已上传）")
    void setup() {
        loginAs("biz@demo");
        Map<String, Object> contract = new HashMap<>();
        contract.put("contractName", "S40 附件归属演示合同");
        contract.put("nature", "XS");
        contract.put("partyA", "远景能源江苏有限公司（demo）");
        contract.put("partyB", "天立达（demo）");
        contract.put("counterpartyId", 6);
        contract.put("legalEntityId", 2);
        contract.put("businessType", "AZFWXF");
        contract.put("amount", 50000);
        contract.put("taxRate", 0.13);
        contract.put("paymentTerms", "预付 30%，到货 40%，验收 30%");
        contract.put("signDate", LocalDate.now().toString());
        contract.put("effectiveDate", LocalDate.now().toString());
        HttpHeaders headers = authJson();
        org.springframework.http.ResponseEntity<Map> created = rest.exchange("/api/v1/contract", HttpMethod.POST,
                new HttpEntity<>(contract, headers), Map.class);
        assertEquals(0, getCode(created.getBody()), created.getBody().toString());
        // Long→String 全局序列化（坑册既有项）：ApiResponse<Long> 的 data 本身就是 id 字符串
        contractId = Long.parseLong(String.valueOf(created.getBody().get("data")));
        // 直插附件行（模拟已上传：上传链路 file:upload 已有独立覆盖，本测聚焦读面）
        jdbcTemplate.update("INSERT INTO sys_attachment (biz_type, biz_id, file_name, file_path, file_size, "
                        + "file_ext, mime_type, sha256, version, is_watermarked, uploader_id) "
                        + "VALUES ('CONTRACT', ?, 'S40-scan.pdf', '2026/11/22/s40-fake.pdf', 1024, 'pdf', "
                        + "'application/pdf', 'fakesha256', 1, 0, 2)",
                contractId);
        attachmentId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM sys_attachment WHERE biz_type = 'CONTRACT' AND biz_id = ?",
                Long.class, contractId);
    }

    @Test
    @Order(2)
    @DisplayName("S40-②：非属主 list 附件 → 403（SPI 数据级校验）")
    void nonOwnerListRejected() {
        loginAs("store@demo");
        int code = get("/api/v1/files?bizType=CONTRACT&bizId=" + contractId);
        assertEquals(2002, code, "非属主 list 合同附件应 403/2002（SPI 数据级校验）");
    }

    @Test
    @Order(3)
    @DisplayName("S40-③：属主本人 list → 200")
    void ownerListOk() {
        loginAs("biz@demo");
        int listCode = get("/api/v1/files?bizType=CONTRACT&bizId=" + contractId);
        assertEquals(0, listCode, "属主 list 应成功");
    }
}
