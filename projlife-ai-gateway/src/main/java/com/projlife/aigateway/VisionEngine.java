package com.projlife.aigateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 视觉引擎（P2 眼睛）：hermes CLI one-shot 不支持 --image（0.22.5 限制）→
 * 多模态走 LM Studio chat/completions 协议直连（image_url base64，实测 gemma-4-e2b 可读图）。
 * 与 hermes 文本通道并存；任何失败抛 VisionException → 控制器统一 DEGRADED。
 */
@Component
public class VisionEngine {

    private static final Logger log = LoggerFactory.getLogger(VisionEngine.class);

    private final RestTemplate restTemplate;
    private final HermesConfigService configService;
    private final ObjectMapper objectMapper;

    public VisionEngine(RestTemplateBuilder builder, HermesConfigService configService, ObjectMapper objectMapper) {
        // 视觉推理含本地图模型加载，读超时给足（独立于 hermes 文本通道）
        this.restTemplate = builder
                .setConnectTimeout(Duration.ofSeconds(5))
                .setReadTimeout(Duration.ofSeconds(150))
                .build();
        this.configService = configService;
        this.objectMapper = objectMapper;
    }

    public static class VisionException extends RuntimeException {
        public VisionException(String message) {
            super(message);
        }
    }

    public static class VisionResult {
        public String text;
        public String model;
        public int totalTokens;
    }

    /**
     * 图片理解：dataUri 形如 data:image/png;base64,xxx；question 为用户提问。
     */
    public VisionResult understand(String dataUri, String question) {
        Map<String, Object> config = configService.current();
        String url = configService.getString(config, "visionUrl");
        String model = configService.getString(config, "visionModel");
        if (url == null || url.isEmpty() || "null".equals(url)) {
            // yml 默认兜底
            url = "http://localhost:1234/v1/chat/completions";
        }
        if (model == null || model.isEmpty() || "null".equals(model)) {
            model = "google/gemma-4-e2b";
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> textPart = new HashMap<>();
        textPart.put("type", "text");
        textPart.put("text", question);
        Map<String, Object> imgPart = new HashMap<>();
        imgPart.put("type", "image_url");
        Map<String, Object> imgUrl = new HashMap<>();
        imgUrl.put("url", dataUri);
        imgPart.put("image_url", imgUrl);
        List<Map<String, Object>> content = new ArrayList<>();
        content.add(textPart);
        content.add(imgPart);
        Map<String, Object> userMsg = new LinkedHashMap<>();
        userMsg.put("role", "user");
        userMsg.put("content", content);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(userMsg);
        body.put("messages", messages);
        body.put("temperature", 0.2);
        body.put("max_tokens", 2048);

        JsonNode resp;
        try {
            resp = restTemplate.postForObject(url, new HttpEntity<>(body, headers), JsonNode.class);
        } catch (Exception ex) {
            throw new VisionException("视觉端点不可达：" + ex.getMessage());
        }
        if (resp == null || !resp.hasNonNull("choices") || resp.path("choices").isEmpty()) {
            throw new VisionException("视觉端点返回空响应");
        }
        String text = resp.path("choices").get(0).path("message").path("content").asText("");
        if (text.isEmpty()) {
            throw new VisionException("视觉模型 content 为空（可能 token 预算被思维链耗尽，可换 e4b 或调大 max_tokens）");
        }
        VisionResult result = new VisionResult();
        result.text = text;
        result.model = resp.path("model").asText(model);
        result.totalTokens = resp.path("usage").path("total_tokens").asInt(0);
        log.info("视觉调用完成 model={} tokens={}", result.model, result.totalTokens);
        return result;
    }
}
