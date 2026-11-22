package com.projlife.aigateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.projlife.aigateway.entity.AiCallLog;
import com.projlife.aigateway.mapper.AiCallLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AI 统一入口（13 册）：/ai/v1/call 与 /ai/v1/health。
 * Hermes Agent 迁移后为单引擎路由：全部 AI 编号（AI-001~016）经 PromptRegistry 契约提示词
 * 直调本机 WSL Hermes Agent 原生一次性能力（hermes chat --oneshot），无 mock、无备用模型。
 * P1 会话记忆：AI-CHAT 可携 sessionId → --resume 真记忆续聊。
 * P2 眼睛：AI-CHAT + imageBase64 → 视觉通道（VisionEngine，LM Studio 多模态直连，
 *   因 hermes CLI one-shot 拒绝 --image），与文本通道并存。
 * 任何异常统一 DEGRADED：无降级数据（data=null）+ reason 说明，业务不阻塞（00 册 C-12 降级链）。
 * 评审 2026-11-22 整改（批次 A1）：/ai/v1/call 每用户日内配额（超限 429，C-1）；
 *   hands 档叠加 handsOperators 用户白名单，未授权降级 assistant 并在响应 note 说明（D-1）；
 *   进程入口经 X-Internal-Key 共享密钥门（B-4，security/InternalKeyFilter）。
 */
@RestController
@RequestMapping("/ai/v1")
public class AiGatewayController {

    private static final Logger log = LoggerFactory.getLogger(AiGatewayController.class);
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd");
    /** 图片 base64 上限（≈4MB 原图） */
    private static final int MAX_IMAGE_BASE64 = 5_600_000;

    private final HermesAgentEngine engine;
    private final VisionEngine visionEngine;
    private final HermesConfigService hermesConfig;
    private final PromptRegistry promptRegistry;
    private final AiCallLogMapper callLogMapper;
    private final ObjectMapper objectMapper;

    /** 每用户日内调用计数（评审 C-1：/ai/v1/call 无配额防 DoS；key=operatorId，null 归共享桶 "0"） */
    private final ConcurrentHashMap<String, AtomicInteger> dailyCalls = new ConcurrentHashMap<>();
    /** 配额归属日（yyyyMMdd），跨日整表清零重置 */
    private volatile String quotaDay = LocalDate.now().format(TS);

    @Value("${projlife.ai.hermes.model:z-ai/glm-5.3-flash}")
    private String defaultModel;

    public AiGatewayController(HermesAgentEngine engine, VisionEngine visionEngine,
                               HermesConfigService hermesConfig, PromptRegistry promptRegistry,
                               AiCallLogMapper callLogMapper, ObjectMapper objectMapper) {
        this.engine = engine;
        this.visionEngine = visionEngine;
        this.hermesConfig = hermesConfig;
        this.promptRegistry = promptRegistry;
        this.callLogMapper = callLogMapper;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/call")
    public ResponseEntity<Map<String, Object>> call(@RequestBody Map<String, Object> request) {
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

        Map<String, Object> config = hermesConfig.current();

        // 评审 C-1：每用户日内调用配额，超限 429（审计仍落库 status=QUOTA_EXCEEDED）
        boolean quotaExceeded = !acquireQuota(config, operatorId);
        if (quotaExceeded) {
            int limit = hermesConfig.getInt(config, "dailyCallLimit", 200);
            response.put("status", "FAILED");
            response.put("code", 6001); // 与主应用 ErrorCode.TOO_MANY 同口径（HTTP 429）
            response.put("message", "今日 AI 调用配额已用尽（上限 " + limit
                    + " 次/日），请明日再试或联系管理员调整 dailyCallLimit");
            response.put("data", null);
            callLog.setStatus("QUOTA_EXCEEDED");
            callLog.setIsMock(0);
            callLog.setModelVersion("hermes:" + hermesConfig.getString(config, "model"));
        } else {
            try {
                String modelVersion;
            String engineName;
            String sessionId = null;
            Map<String, Object> data;
            int usageTokens = 0;
            long agentDurationMs = 0;
            String resultSessionId = "";

            // P2 眼睛：AI-CHAT + imageBase64 → 视觉通道（VisionEngine，LM Studio 多模态直连）
            String imageBase64 = "AI-CHAT".equals(aiCode) && payload instanceof Map
                    ? String.valueOf(((Map<?, ?>) payload).get("imageBase64")) : null;
            if (imageBase64 != null && !imageBase64.isEmpty() && !"null".equals(imageBase64)) {
                if (imageBase64.length() > MAX_IMAGE_BASE64) {
                    throw new IllegalStateException("图片过大（base64 超 4MB），请压缩后重试");
                }
                String question = String.valueOf(((Map<?, ?>) payload).get("question"));
                String visionPrompt = promptRegistry.defined("AI-VISION")
                        ? promptRegistry.systemPrompt("AI-VISION") : promptRegistry.genericPrompt(aiCode);
                VisionEngine.VisionResult vr = visionEngine.understand(imageBase64,
                        visionPrompt + "\n\n用户问题：" + question);
                data = new LinkedHashMap<>();
                data.put("text", vr.text);
                modelVersion = "hermes-vision:" + vr.model;
                engineName = "hermes-vision";
                usageTokens = vr.totalTokens;
                sessionId = "";
                callLog.setPromptVersion("p-ai-vision-1.0");
            } else {
                // 文本通道：契约提示词（未定义编号走通用提示词）+ 面板输出规则追加
                String systemPrompt = promptRegistry.defined(aiCode)
                        ? promptRegistry.systemPrompt(aiCode)
                        : promptRegistry.genericPrompt(aiCode);
                String outputRules = hermesConfig.getString(config, "outputRules");
                if (outputRules != null && !outputRules.trim().isEmpty() && !"null".equals(outputRules)) {
                    systemPrompt = systemPrompt + "\n【输出规则（管理员配置，最高优先）】\n" + outputRules.trim();
                }
                // P1 会话记忆：对话码可携带 sessionId 续聊（非对话码忽略）
                sessionId = "AI-CHAT".equals(aiCode) && request.get("sessionId") != null
                        ? String.valueOf(request.get("sessionId")) : null;
                // 续聊轮只发问题本身——会话已携带首轮上下文，重发系统提示词会被模型当成新指令
                String userContent;
                if ("AI-CHAT".equals(aiCode) && sessionId != null && payload instanceof Map) {
                    userContent = String.valueOf(((Map<?, ?>) payload).get("question"));
                } else {
                    userContent = "bizType=" + bizType + "\n业务数据："
                            + objectMapper.writeValueAsString(payload);
                }
                // P5 手：AI-CHAT 分级授权（readonly=面板默认 / assistant=+skills,todo /
                // hands=+file,terminal,code_execution 需面板 allowHands 且 operator 在 handsOperators 白名单）
                String toolsetsOverride = null;
                if ("AI-CHAT".equals(aiCode) && payload instanceof Map) {
                    toolsetsOverride = resolveToolsets(String.valueOf(
                            ((Map<?, ?>) payload).get("mode")), config, operatorId,
                            request.get("operatorCode"), response);
                }
                HermesAgentEngine.EngineResult result =
                        engine.invoke(aiCode, systemPrompt, userContent, sessionId, toolsetsOverride, null);
                data = extractJson(result.text);
                usageTokens = result.totalTokens;
                agentDurationMs = result.durationMs;
                resultSessionId = result.sessionId;
                modelVersion = "hermes:" + hermesConfig.getString(config, "model");
                engineName = "hermes";
                callLog.setPromptVersion("p-" + aiCode.toLowerCase() + "-1.0");
                // L3 MOA：AI-001 合同风险交叉验证——第二模型（e4b）独立复核，双模型结论并陈
                log.info("[cross-diag] aiCode={} crossCheck={} crossModel={}", aiCode,
                        config.get("crossCheck"), hermesConfig.getString(config, "crossModel"));
                if ("AI-001".equals(aiCode) && hermesConfig.getBool(config, "crossCheck", false)) {
                    try {
                        String crossModel = hermesConfig.getString(config, "crossModel");
                        String crossPrompt = promptRegistry.defined(aiCode)
                                ? promptRegistry.systemPrompt(aiCode) : promptRegistry.genericPrompt(aiCode);
                        HermesAgentEngine.EngineResult cross =
                                engine.invoke(aiCode, crossPrompt, userContent, null, toolsetsOverride, crossModel);
                        Map<String, Object> crossData = extractJson(cross.text);
                        Map<String, Object> crossCheck = new LinkedHashMap<>();
                        crossCheck.put("model", crossModel);
                        crossCheck.put("risks", crossData.get("risks"));
                        crossCheck.put("summary", crossData.get("summary"));
                        crossCheck.put("tokens", cross.totalTokens);
                        // 一致性：双方 RED 判定交集
                        response.put("crossCheck", crossCheck);
                        usageTokens += cross.totalTokens;
                        agentDurationMs += cross.durationMs;
                        modelVersion = modelVersion + "+" + crossModel;
                    } catch (Exception crossEx) {
                        log.warn("交叉验证失败（不影响主结论） aiCode={} err={}", aiCode, crossEx.getMessage());
                        response.put("crossCheckError", "交叉验证失败：" + crossEx.getMessage());
                    }
                }
            }

            double confidence = readConfidence(data);
            response.put("status", "SUCCESS");
            response.put("isMock", false);
            response.put("engine", engineName);
            response.put("data", data);
            response.put("confidence", confidence);
            response.put("modelVersion", modelVersion);
            response.put("usageTokens", usageTokens);
            response.put("agentDurationMs", agentDurationMs);
            // P1：首轮回传引擎新建的 session id（前端锁存后续 --resume 续聊）
            response.put("sessionId", sessionId != null ? sessionId : resultSessionId);
            callLog.setStatus("SUCCESS");
            callLog.setIsMock(0);
            callLog.setConfidence(BigDecimal.valueOf(confidence));
            callLog.setModelVersion(modelVersion);
            if (callLog.getPromptVersion() == null) {
                callLog.setPromptVersion("p-" + aiCode.toLowerCase() + "-1.0");
            }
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
        return quotaExceeded
                ? ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(response)
                : ResponseEntity.ok(response);
    }

    /**
     * 健康检查：探测 WSL Hermes 二进制可达性（面板停用返回 DISABLED，不抛错）。
     */
    @GetMapping("/health")
    public Map<String, Object> health() {
        return engine.probe();
    }

    /**
     * P5 手：能力模式 → 工具集覆写；hands 档须面板 allowHands=true 且 operatorId/operatorCode
     * 在 handsOperators 白名单（评审 D-1：全局开关补用户级门禁）。
     * 白名单不命中时不再放行，而是降级 assistant 并在响应 note 说明；全局开关关闭仍走 DEGRADED。
     */
    private String resolveToolsets(String mode, Map<String, Object> config, Long operatorId,
                                   Object operatorCode, Map<String, Object> response) {
        if (mode == null || mode.isEmpty() || "null".equals(mode) || "readonly".equals(mode)) {
            return null; // 默认=面板工具集
        }
        if ("assistant".equals(mode)) {
            return "memory,session_search,skills,todo";
        }
        if ("hands".equals(mode)) {
            if (!hermesConfig.getBool(config, "allowHands", false)) {
                throw new IllegalStateException("动手模式未被管理员启用（面板 allowHands=false）");
            }
            if (!handsOperatorAllowed(config, operatorId, operatorCode)) {
                response.put("note", "动手模式需要管理员白名单授权（sys_config ai.agent.hermes 的 handsOperators），"
                        + "当前用户未在名单内，已降级为助手模式");
                log.warn("hands 档白名单拦截 operatorId={} operatorCode={}，降级 assistant", operatorId, operatorCode);
                return "memory,session_search,skills,todo";
            }
            return "memory,session_search,skills,todo,file,code_execution,terminal";
        }
        throw new IllegalStateException("未知能力模式：" + mode + "（readonly/assistant/hands）");
    }

    /** hands 白名单匹配：handsOperators 逗号分隔（用户编码或 operatorId），operatorId/operatorCode 任一命中即放行；名单为空=全部拒绝 */
    private boolean handsOperatorAllowed(Map<String, Object> config, Long operatorId, Object operatorCode) {
        String raw = hermesConfig.getString(config, "handsOperators");
        if (raw == null || raw.trim().isEmpty() || "null".equals(raw)) {
            return false;
        }
        for (String token : raw.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) {
                continue;
            }
            if (operatorId != null && t.equals(String.valueOf(operatorId))) {
                return true;
            }
            if (operatorCode != null && t.equals(String.valueOf(operatorCode))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 评审 C-1：配额获取。operatorId 日内计数（ConcurrentHashMap 按日整表重置，默认 dailyCallLimit=200 次/日，
     * sys_config ai.agent.hermes 可覆盖；limit<=0 不限制）。null operatorId 归共享桶 "0"
     * （与 call_log.operatorId 缺省口径一致）。返回 true=未超限。
     */
    private boolean acquireQuota(Map<String, Object> config, Long operatorId) {
        int limit = hermesConfig.getInt(config, "dailyCallLimit", 200);
        if (limit <= 0) {
            return true;
        }
        String today = LocalDate.now().format(TS);
        if (!today.equals(quotaDay)) {
            dailyCalls.clear();
            quotaDay = today;
        }
        String operatorKey = operatorId == null ? "0" : String.valueOf(operatorId);
        int used = dailyCalls.computeIfAbsent(operatorKey, k -> new AtomicInteger()).incrementAndGet();
        if (used > limit) {
            log.warn("AI 调用超配额 operatorId={} used={} limit={}", operatorKey, used, limit);
            return false;
        }
        return true;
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
