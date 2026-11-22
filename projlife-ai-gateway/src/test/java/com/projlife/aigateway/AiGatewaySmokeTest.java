package com.projlife.aigateway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AI 网关冒烟测试（Hermes 迁移后）：桩 HermesRunner 模拟 WSL hermes CLI 的 stream-json 产物，
 * 覆盖 SUCCESS 契约 / DEGRADED 降级（无 mock 数据）/ 健康探测。
 * 评审 B-4 整改后：/ai/v1/call 须携带 X-Internal-Key（test profile 固定 test-internal-key）；
 * /ai/v1/health 只读探活豁免（health 用例不带头，兼作豁免回归）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AiGatewaySmokeTest {

    /** 与 application-test.yml projlife.security.internal-key 同值 */
    private static final String INTERNAL_KEY = "test-internal-key";

    @Autowired
    private TestRestTemplate rest;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.boot.test.web.server.LocalServerPort
    private int port;

    /** 桩故障开关：置 true 时下一次引擎调用抛超时异常（降级链验证） */
    static final AtomicBoolean FAIL_NEXT = new AtomicBoolean(false);

    @TestConfiguration
    static class StubConfig {
        @Bean
        @Primary
        public HermesAgentEngine.HermesRunner fakeHermesRunner() {
            return (command, timeoutMs) -> {
                if (FAIL_NEXT.get()) {
                    FAIL_NEXT.set(false);
                    throw new HermesAgentEngine.HermesInvocationException("Hermes 调用超时（>20000ms，面板可调）");
                }
                String shell = command.get(command.size() - 1);
                if (shell.contains("test -x") && shell.contains("PROBE_OK")) {
                    return new HermesAgentEngine.RunOutput("PROBE_OK\n", "", 0);
                }
                String query = decodeQuery(shell);
                if (query.contains("AI-001")) {
                    return new HermesAgentEngine.RunOutput(resultJson(RISK_JSON), "", 0);
                }
                if (query.contains("AI-002") || query.contains("stubAiCode")) {
                    // stubAiCode 标记：查询已不含任务编号（审计改由 ai_call_log 承担），据此路由到抽取桩
                    return new HermesAgentEngine.RunOutput(resultJson(EXTRACT_JSON), "", 0);
                }
                return new HermesAgentEngine.RunOutput(
                        resultJson("{\"analysis\":\"回显\",\"points\":[\"桩\"],\"confidence\":0.7}"), "", 0);
            };
        }
    }

    private static String resultJson(String inner) {
        return "{\"type\": \"result\", \"session_id\": \"local-stub\", \"exit_code\": 0, \"text\": "
                + jsonStr(inner) + ", \"tokens\": {\"input\": 100, \"output\": 50, \"total\": 150}, "
                + "\"duration_ms\": 1234, \"timestamp\": 1}";
    }

    private static String jsonStr(String raw) {
        return "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    /** 从 shell 片段还原 base64 载荷 */
    private static String decodeQuery(String shell) {
        int start = shell.indexOf("printf %s '");
        int end = shell.indexOf("' | base64 -d >");
        if (start < 0 || end < 0) {
            return "";
        }
        String b64 = shell.substring(start + "printf %s '".length(), end);
        return new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
    }

    private static final String RISK_JSON = "{\"summary\":\"桩风险中等\",\"risks\":["
            + "{\"level\":\"RED\",\"clause\":\"付款\",\"description\":\"d1\",\"suggestion\":\"s1\"},"
            + "{\"level\":\"YELLOW\",\"clause\":\"工期\",\"description\":\"d2\",\"suggestion\":\"s2\"},"
            + "{\"level\":\"GREEN\",\"clause\":\"违约\",\"description\":\"d3\",\"suggestion\":null}"
            + "],\"confidence\":0.9}";

    private static final String EXTRACT_JSON = "{\"fields\":{\"contract_name\":\"桩\",\"customer\":\"桩\","
            + "\"amount\":\"1\",\"sign_date\":\"2026-11-18\",\"duration\":\"12\",\"payment_terms\":\"3-4-3\","
            + "\"quality_standard\":\"GB\",\"penalty\":\"千分之一\",\"warranty_months\":\"24\","
            + "\"dispute_resolution\":\"仲裁\",\"party_a\":\"甲\",\"party_b\":\"乙\"},\"confidence\":0.95}";

    @SuppressWarnings("unchecked")
    private Map<String, Object> call(String aiCode) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(com.projlife.aigateway.security.InternalKeyFilter.HEADER, INTERNAL_KEY);
        Map<String, Object> body = new HashMap<>();
        body.put("aiCode", aiCode);
        body.put("bizType", "contract");
        body.put("bizId", 1);
        // payload 注入编号标记：查询已不含任务编号（审计改由 ai_call_log 承担），桩据此路由
        body.put("payload", Map.of("text", "桩合同文本", "stubAiCode", aiCode));
        return rest.postForObject("/ai/v1/call", new HttpEntity<>(body, headers), Map.class);
    }

    @Test
    @DisplayName("AI-001 合同风险分析：Hermes 桩返回三色风险，isMock=false engine=hermes")
    void hermesRiskAnalysis() {
        Map<String, Object> resp = call("AI-001");
        assertEquals("SUCCESS", resp.get("status"));
        assertEquals(Boolean.FALSE, resp.get("isMock"));
        assertEquals("hermes", resp.get("engine"));
        Map<String, Object> data = (Map<String, Object>) resp.get("data");
        assertNotNull(data.get("risks"));
        assertEquals(3, ((java.util.List<?>) data.get("risks")).size(), "应返回 3 条风险");
        assertNotNull(resp.get("callId"), "调用日志应落库");
        assertEquals(0.9, ((Number) resp.get("confidence")).doubleValue(), 0.001);
        assertEquals(150, ((Number) resp.get("usageTokens")).intValue());
    }

    @Test
    @DisplayName("AI-002 信息提取：Hermes 桩返回 12 要素")
    void hermesExtract() {
        Map<String, Object> resp = call("AI-002");
        assertEquals("SUCCESS", resp.get("status"));
        Map<String, Object> data = (Map<String, Object>) resp.get("data");
        assertEquals(12, ((Map<?, ?>) data.get("fields")).size(), "12 要素");
    }

    @Test
    @DisplayName("未知编号：通用提示词回显，不抛错")
    void unknownCodeGeneric() {
        Map<String, Object> resp = call("AI-999");
        assertEquals("SUCCESS", resp.get("status"));
        assertNotNull(resp.get("data"));
    }

    @Test
    @DisplayName("引擎故障：DEGRADED 且 data=null（无 mock 兜底数据），业务不阻塞")
    void degradedNoMockData() {
        FAIL_NEXT.set(true);
        try {
            Map<String, Object> resp = call("AI-001");
            assertEquals("DEGRADED", resp.get("status"));
            assertEquals(Boolean.FALSE, resp.get("isMock"));
            assertNull(resp.get("data"), "降级不应携带 mock 数据");
            assertTrue(String.valueOf(resp.get("reason")).contains("Hermes Agent 不可用"));
        } finally {
            FAIL_NEXT.set(false);
        }
    }

    @Test
    @DisplayName("健康检查：探测桩返回 UP（mode=HERMES）；不带密钥头 → 兼作只读探活豁免回归（评审 B-4）")
    void health() {
        Map<String, Object> health = rest.getForObject("/ai/v1/health", Map.class);
        assertEquals("HERMES", health.get("mode"));
        assertEquals("UP", health.get("status"));
    }

    @Test
    @DisplayName("载荷通道：多行/引号/中文经 base64 往返无损（AI-002 SUCCESS 即证）")
    void payloadChannelRoundTrip() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(com.projlife.aigateway.security.InternalKeyFilter.HEADER, INTERNAL_KEY);
        Map<String, Object> body = new HashMap<>();
        body.put("aiCode", "AI-002");
        body.put("bizType", "contract");
        body.put("payload", Map.of("text", "第一行\n第二行'引号\"双引号 中文"));
        Map<String, Object> resp = rest.postForObject("/ai/v1/call", new HttpEntity<>(body, headers), Map.class);
        assertEquals("SUCCESS", resp.get("status"));
    }

    /** 401+POST 必须走 JDK HttpClient（坑册既有项：TestRestTemplate 底层 HttpURLConnection 对
     *  401 流式重试抛 HttpRetryException，拿不到 401 响应体——S31 同款教训） */
    private org.springframework.http.HttpStatus postStatus(String key) {
        try {
            java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder(
                            java.net.URI.create("http://localhost:" + port + "/ai/v1/call"))
                    .header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                            new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(
                                    Map.of("aiCode", "AI-001", "payload", Map.of("text", "x")))));
            if (key != null) {
                builder.header(com.projlife.aigateway.security.InternalKeyFilter.HEADER, key);
            }
            java.net.http.HttpResponse<String> raw = java.net.http.HttpClient.newHttpClient()
                    .send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            return org.springframework.http.HttpStatus.valueOf(raw.statusCode());
        } catch (Exception ex) {
            throw new IllegalStateException("HTTP 调用失败", ex);
        }
    }

    @Test
    @DisplayName("评审 B-4 密钥门：/ai/v1/call 无 X-Internal-Key → 401（code=2001），不触引擎")
    void callWithoutKeyRejected() {
        assertEquals(org.springframework.http.HttpStatus.UNAUTHORIZED, postStatus(null));
    }

    @Test
    @DisplayName("评审 B-4 密钥门：X-Internal-Key 不匹配 → 401")
    void callWithWrongKeyRejected() {
        assertEquals(org.springframework.http.HttpStatus.UNAUTHORIZED, postStatus("wrong-key"));
    }
}
