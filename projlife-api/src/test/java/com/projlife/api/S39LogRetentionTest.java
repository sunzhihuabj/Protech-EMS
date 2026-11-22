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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S39 日志保留清理回归（R32 专家评审 DBA C-1 落地）：
 * ①插 1 条 200 天前旧日志 + 1 条今天日志 → 调清理端点 → 旧删新留；
 * ②保留天数内数据不受影响。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class S39LogRetentionTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String accessToken;

    private void loginAs(String username) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        Map<String, Object> body = Map.of("username", username, "password", "12345678", "client", "web");
        Map<?, ?> resp = rest.postForEntity("/api/v1/auth/login", new HttpEntity<>(body, headers), Map.class).getBody();
        accessToken = (String) ((Map<?, ?>) resp.get("data")).get("accessToken");
    }

    private int postInternal(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Key", "dev-only-internal-key");
        Map<?, ?> resp = rest.exchange("/api/internal/jobs" + path, HttpMethod.POST,
                new HttpEntity<>(null, headers), Map.class).getBody();
        Object code = resp.get("code");
        return code instanceof Number ? ((Number) code).intValue() : 9001;
    }

    private long countOld() {
        java.sql.Timestamp cutoff = java.sql.Timestamp.valueOf(
                java.time.LocalDateTime.now().minusDays(180));
        Long n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_operation_log WHERE created_at < ?", Long.class, cutoff);
        return n == null ? 0 : n;
    }

    private long insertLog(LocalDateTime createdAt) {
        jdbcTemplate.update("INSERT INTO sys_operation_log (module, action, created_at) VALUES (?, ?, ?)",
                "S39", "retention-test", Timestamp.valueOf(createdAt));
        Long id = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM sys_operation_log WHERE module = 'S39'", Long.class);
        return id == null ? 0 : id;
    }

    @Test
    @Order(1)
    @DisplayName("S39-①：清理端点可达（internal-key 白名单）")
    void retentionEndpointReachable() {
        loginAs("admin@demo");
        int code = postInternal("/log-retention");
        assertEquals(0, code, "清理端点应可达");
    }

    @Test
    @Order(2)
    @DisplayName("S39-②：200 天前旧日志被清理、今日日志保留")
    void retentionDeletesOldKeepsRecent() {
        loginAs("admin@demo");
        long oldId = insertLog(LocalDateTime.now().minusDays(200));
        long newId = insertLog(LocalDateTime.now());
        long before = countOld();
        assertTrue(before >= 1, "测试前置：应至少有 1 条 180 天前旧日志（含本用例插入）");

        int code = postInternal("/log-retention");
        assertEquals(0, code, "清理端点应成功");

        Long gone = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_operation_log WHERE id = ?", Long.class, oldId);
        assertEquals(0L, gone == null ? 0 : gone, "200 天前旧日志应被清理");

        Long kept = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_operation_log WHERE id = ?", Long.class, newId);
        assertEquals(1L, kept == null ? 0 : kept, "今日日志应保留");
    }

    @Test
    @Order(3)
    @DisplayName("S39-③：多次调用幂等（无旧日志时清理返回成功不报错）")
    void retentionIdempotent() {
        loginAs("admin@demo");
        int code = postInternal("/log-retention");
        assertEquals(0, code, "幂等重跑应成功");
    }
}
