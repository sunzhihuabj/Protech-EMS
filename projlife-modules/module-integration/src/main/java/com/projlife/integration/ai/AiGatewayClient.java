package com.projlife.integration.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * AI 网关客户端（S0-13，Hermes 迁移后）。
 * 铁律：业务代码不得直连模型，更不得出现任何公网 AI 服务的 SDK/URL（BR-AI-01/02）。
 * 降级链：网关不可达 → 返回 DEGRADED 结果由调用方决策；本客户端始终不抛出网络异常，
 * 以"降级响应"返回，保证业务流程不阻塞（00 册 C-12）。
 * 超时：Hermes agent 全管线单次 60~180s（面板 timeoutMs 上限 600s），共享 RestTemplate 的 30s
 * 读超时会先于网关完成而切断 → 本客户端自建长读超时通道（projlife.ai-gateway.read-timeout-ms，默认 200s）。
 */
@Component
public class AiGatewayClient {

    private static final Logger log = LoggerFactory.getLogger(AiGatewayClient.class);

    private final RestTemplate restTemplate;
    private final String baseUrl;
    private final String internalKey;

    public AiGatewayClient(RestTemplateBuilder builder,
                           @Value("${projlife.ai-gateway.base-url:http://localhost:8090}") String baseUrl,
                           @Value("${projlife.ai-gateway.read-timeout-ms:200000}") long readTimeoutMs,
                           @Value("${projlife.security.internal-key:dev-only-internal-key}") String internalKey) {
        this.internalKey = internalKey;
        // 专用长读超时：不共享全局 RestTemplate（其 30s 读超时专为普通内网调用设计）
        this.restTemplate = builder
                .setConnectTimeout(Duration.ofSeconds(3))
                .setReadTimeout(Duration.ofMillis(readTimeoutMs))
                .build();
        this.baseUrl = baseUrl;
    }

    /**
     * 统一调用入口。返回体含 status（SUCCESS/DEGRADED/FAILED）、isMock、data。
     * 网关侧 Hermes 单引擎；引擎不可用时网关自身降级（DEGRADED data=null），这里兜底处理连接失败。
     */
    public Map<String, Object> call(String aiCode, String bizType, Long bizId, Object payload) {
        Map<String, Object> request = new HashMap<>();
        request.put("aiCode", aiCode);
        request.put("bizType", bizType);
        request.put("bizId", bizId == null ? null : String.valueOf(bizId));
        request.put("payload", payload);
        // R32 A1 配合：旁路进程密钥门 + 配额/hands 白名单依赖调用方身份
        com.projlife.common.context.LoginUser lu = com.projlife.common.context.UserContextHolder.get();
        if (lu != null) {
            request.put("operatorId", lu.getUserId() == null ? null : String.valueOf(lu.getUserId()));
            request.put("operatorCode", lu.getUserCode());
        }
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Internal-Key", internalKey);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(request, headers);
            Map<String, Object> response = restTemplate.postForObject(baseUrl + "/ai/v1/call", entity, Map.class);
            if (response == null) {
                return degraded("网关无响应");
            }
            return response;
        } catch (Exception ex) {
            log.warn("AI 网关不可达，业务降级 aiCode={} error={}", aiCode, ex.getMessage());
            return degraded("AI 网关不可达：" + ex.getMessage());
        }
    }

    private Map<String, Object> degraded(String reason) {
        Map<String, Object> response = new HashMap<>();
        response.put("status", "DEGRADED");
        response.put("isMock", false);
        response.put("engine", "hermes");
        response.put("reason", reason);
        response.put("data", null);
        return response;
    }
}
