package com.projlife.aigateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.projlife.aigateway.entity.AiCallLog;
import com.projlife.aigateway.mapper.AiCallLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * AI 统一入口（13 册）：/ai/v1/call 与 /ai/v1/health。
 * Hermes Agent 迁移后为单引擎路由：全部 AI 编号（AI-001~016）经 PromptRegistry 契约提示词
 * 直调本机 WSL Hermes Agent 原生一次性能力（hermes chat --oneshot），无 mock、无备用模型。
 * 任何异常统一 DEGRADED：无降级数据（data=null）+ reason 说明，业务不阻塞（00 册 C-12 降级链）。
 */
@RestController
@RequestMapping("/ai/v1")
public class AiGatewayController {

    private static final Logger log = LoggerFactory.getLogger(AiGatewayController.class);
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final HermesAgentEngine engine;
    private final HermesConfigService hermesConfig;
    private final PromptRegistry promptRegistry;
    private final AiCallLogMapper callLogMapper;
    private final ObjectMapper objectMapper;

    @Value("${projlife.ai.hermes.model:z-ai/glm-5.3-flash}")
    private String defaultModel;

    public AiGatewayController(HermesAgentEngine engine, HermesConfigService hermesConfig,
                               PromptRegistry promptRegistry,
                               AiCallLogMapper callLogMapper, ObjectMapper objectMapper) {
        this.engine = engine;
        this.hermesConfig = hermesConfig;
        this.promptRegistry = promptRegistry;
        this.callLogMapper = callLogMapper;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/call")
    public Map<String, Object> call(@RequestBody Map<String, Object> request) {
        long start = System.currentTimeMillis();
        String aiCode = String.valueOf(request.get("aiCode"));
        String bizType = String.valueOf(request.getOrDefault("bizType", "COMMON"));
        Object bizIdRaw = request.get("bizId");
        Long bizId = bizIdRaw == null ? null : Long.valueOf(String.valueOf(bizIdRaw));
        Object payload = request.get("payload");
        Object operatorRaw = request.get("operatorId");
        Long operatorId = operatorRaw == null ? null : Long.valueOf(String.valueOf(operatorRaw));

        Map<String, Object> response = new HashMap<>();
        AiCallLog callLog = new AiCallLog();
        callLog.setCallNo("AI-" + LocalDate.now().format(TS) + "-"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 6));
        callLog.setAiCode(aiCode);
        callLog.setModelType("AGENT");
        callLog.setBizType(bizType);
        callLog.setBizId(bizId);
        callLog.setOperatorId(operatorId == null ? 0L : operatorId);
        callLog.setCreatedAt(LocalDateTime.now());
        callLog.setCreatedBy("ai-gateway");

        try {
            callLog.setRequestJson(objectMapper.writeValueAsString(request));
        } catch (Exception ex) {
            callLog.setRequestJson(null);
        }

        try {
            // 契约提示词（未定义编号走通用提示词，保持回显语义）
            String systemPrompt = promptRegistry.defined(aiCode)
                    ? promptRegistry.systemPrompt(aiCode)
                    : promptRegistry.genericPrompt(aiCode);
            // 面板输出规则追加（管理员配置，最高优先）
            Map<String, Object> config = hermesConfig.current();
            String outputRules = hermesConfig.getString(config, "outputRules");
            if (outputRules != null && !outputRules.trim().isEmpty() && !"null".equals(outputRules)) {
                systemPrompt = systemPrompt + "\n【输出规则（管理员配置，最高优先）】\n" + outputRules.trim();
            }
            String userContent = "bizType=" + bizType + "\n业务数据："
                    + objectMapper.writeValueAsString(payload);

            HermesAgentEngine.EngineResult result =
                    engine.invoke(aiCode, systemPrompt, userContent);
            Map<String, Object> data = extractJson(result.text);
            double confidence = readConfidence(data);
            String modelVersion = "hermes:" + hermesConfig.getString(config, "model");

            response.put("status", "SUCCESS");
            response.put("isMock", false);
            response.put("engine", "hermes");
            response.put("data", data);
            response.put("confidence", confidence);
            response.put("modelVersion", modelVersion);
            response.put("promptVersion", "p-" + aiCode.toLowerCase() + "-1.0");
            response.put("usageTokens", result.totalTokens);
            response.put("agentDurationMs", result.durationMs);
            response.put("sessionId", result.sessionId);
            callLog.setStatus("SUCCESS");
            callLog.setIsMock(0);
            callLog.setConfidence(BigDecimal.valueOf(confidence));
            callLog.setModelVersion(modelVersion);
            callLog.setPromptVersion("p-" + aiCode.toLowerCase() + "-1.0");
        } catch (Exception ex) {
            log.warn("AI 调用降级 aiCode={} reason={}", aiCode, ex.getMessage());
            response.put("status", "DEGRADED");
            response.put("isMock", false);
            response.put("engine", "hermes");
            response.put("reason", "Hermes Agent 不可用：" + ex.getMessage());
            response.put("data", null);
            callLog.setStatus("DEGRADED");
            callLog.setIsMock(0);
            callLog.setModelVersion("hermes:" + defaultModel);
        }

        callLog.setElapsedMs((int) (System.currentTimeMillis() - start));
        try {
            callLog.setResponseJson(objectMapper.writeValueAsString(response));
        } catch (Exception ignored) {
            // 日志序列化失败不影响响应
        }
        try {
            callLogMapper.insert(callLog);
            response.put("callId", callLog.getId());
        } catch (Exception ex) {
            log.warn("AI 调用日志写入失败（不影响业务）", ex);
        }
        return response;
    }

    /**
     * 健康检查：探测 WSL Hermes 二进制可达性（面板停用返回 DISABLED，不抛错）。
     */
    @GetMapping("/health")
    public Map<String, Object> health() {
        return engine.probe();
    }

    /** 从模型输出提取 JSON（容忍 markdown 围栏与前后杂讯），失败降级文本包装 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> extractJson(String content) {
        String text = content.trim();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            text = text.substring(start, end + 1);
        }
        try {
            return objectMapper.readValue(text, Map.class);
        } catch (Exception ex) {
            Map<String, Object> wrapped = new LinkedHashMap<>();
            wrapped.put("text", content);
            return wrapped;
        }
    }

    private double readConfidence(Map<String, Object> data) {
        if (data.containsKey("confidence")) {
            try {
                double c = Double.parseDouble(String.valueOf(data.get("confidence")));
                if (c >= 0 && c <= 1) {
                    return c;
                }
            } catch (NumberFormatException ignored) {
                // 模型给的 confidence 不合法则用默认值
            }
        }
        return 0.85;
    }
}
