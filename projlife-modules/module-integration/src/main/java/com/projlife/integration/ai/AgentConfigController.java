package com.projlife.integration.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.projlife.common.api.ApiResponse;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import com.projlife.security.auth.RequirePermission;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Hermes Agent 配置面板接口（V25 迁移）：查看/保存/测试调用。
 * 配置持久化在 sys_config['ai.agent.hermes']；网关 30s 缓存热加载，保存即热生效（无需重启）。
 * 权限：ai:agent:config（R01/R03/R20，V25 授予）。
 */
@RestController
@RequestMapping("/api/v1/ai/agent")
public class AgentConfigController {

    private static final Logger log = LoggerFactory.getLogger(AgentConfigController.class);
    private static final String CONFIG_KEY = "ai.agent.hermes";

    /** 可调参数白名单与边界（面板校验口径，超出即 422） */
    private static final Map<String, String[]> SPEC = new LinkedHashMap<>();
    static {
        SPEC.put("enabled", new String[]{"bool", null, null});
        SPEC.put("allowHands", new String[]{"bool", null, null});
        SPEC.put("handsOperators", new String[]{"string", "0", "500"});
        SPEC.put("dailyCallLimit", new String[]{"int", "0", "10000"});
        SPEC.put("crossCheck", new String[]{"bool", null, null});
        SPEC.put("crossModel", new String[]{"string", "1", "100"});
        SPEC.put("model", new String[]{"string", "1", "100"});
        SPEC.put("reasoning", new String[]{"enum:none|minimal|low|medium|high", null, null});
        SPEC.put("toolsets", new String[]{"string", "0", "200"});
        SPEC.put("maxTurns", new String[]{"int", "1", "20"});
        SPEC.put("timeoutMs", new String[]{"int", "30000", "600000"});
        SPEC.put("outputRules", new String[]{"string", "0", "500"});
        SPEC.put("wslDistro", new String[]{"string", "1", "50"});
        SPEC.put("hermesBinary", new String[]{"string", "1", "300"});
    }

    private final AiAgentConfigMapper configMapper;
    private final AiGatewayClient gatewayClient;
    private final ObjectMapper objectMapper;
    private final String defaultModel;

    public AgentConfigController(AiAgentConfigMapper configMapper,
                                 AiGatewayClient gatewayClient, ObjectMapper objectMapper,
                                 @Value("${projlife.ai.hermes-default-model:z-ai/glm-5.3-flash}") String defaultModel) {
        this.configMapper = configMapper;
        this.gatewayClient = gatewayClient;
        this.objectMapper = objectMapper;
        this.defaultModel = defaultModel;
    }

    /** 查看当前生效配置（缺失项用默认值补齐） */
    @GetMapping("/config")
    @RequirePermission("ai:agent:config")
    public ApiResponse<Map<String, Object>> get() {
        return ApiResponse.ok(readConfig());
    }

    /** 保存配置（白名单字段逐项校验，非法即 422 PARAM_INVALID） */
    @PutMapping("/config")
    @RequirePermission("ai:agent:config")
    public ApiResponse<Map<String, Object>> save(@RequestBody Map<String, Object> body) {
        Map<String, Object> current = readConfig();
        List<String> errors = new ArrayList<>();
        Map<String, Object> merged = new LinkedHashMap<>(current);
        for (Map.Entry<String, Object> entry : body.entrySet()) {
            String key = entry.getKey();
            String[] rule = SPEC.get(key);
            if (rule == null) {
                continue; // 未知键忽略（防越权写入）
            }
            String value = String.valueOf(entry.getValue() == null ? "" : entry.getValue()).trim();
            String err = validate(key, rule, value);
            if (err != null) {
                errors.add(err);
                continue;
            }
            merged.put(key, coerce(key, rule[0], value));
        }
        if (!errors.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "配置校验失败：" + String.join("; ", errors));
        }
        try {
            String json = objectMapper.writeValueAsString(merged);
            if (configMapper.updateValue(CONFIG_KEY, json) == 0) {
                configMapper.insertValue(CONFIG_KEY, json);
            }
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Agent 配置保存失败", ex);
            throw BizException.of(ErrorCode.PARAM_INVALID, "配置序列化失败");
        }
        return ApiResponse.ok(readConfig());
    }

    /** 测试调用：走完整链路（主应用 → 网关 → WSL Hermes oneshot），返回耗时与结果 */
    @PostMapping("/test")
    @RequirePermission("ai:agent:config")
    public ApiResponse<Map<String, Object>> test() {
        long start = System.currentTimeMillis();
        Map<String, Object> response = gatewayClient.call("AI-PING", "ADMIN-TEST", null,
                Map.of("text", "只输出两个字：正常"));
        response.put("wallMs", System.currentTimeMillis() - start);
        return ApiResponse.ok(response);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readConfig() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("enabled", true);
        config.put("allowHands", false);
        config.put("handsOperators", "");
        config.put("dailyCallLimit", 200);
        config.put("crossCheck", false);
        config.put("crossModel", "google/gemma-4-e4b");
        config.put("model", defaultModel);
        config.put("reasoning", "minimal");
        config.put("toolsets", "memory");
        config.put("maxTurns", 3);
        config.put("timeoutMs", 180000);
        config.put("outputRules", "");
        config.put("wslDistro", "Ubuntu");
        config.put("hermesBinary",
                "/home/sunzhihua/.hermes-web-ui/desktop-runtime/hermes/0.22.5/linux-x64/python/venv/bin/hermes");
        String json = configMapper.selectValueByKey(CONFIG_KEY);
        if (json != null && !json.trim().isEmpty()) {
            try {
                Map<String, Object> stored = objectMapper.readValue(json, Map.class);
                // 库值覆盖默认值（面板保存即生效口径；非空才覆盖）
                stored.forEach((k, v) -> {
                    if (v != null && !"".equals(String.valueOf(v))) {
                        config.put(k, v);
                    }
                });
            } catch (Exception ignored) {
                // 库值损坏时回退默认值，面板重新保存即修复
            }
        }
        return config;
    }

    private String validate(String key, String[] rule, String value) {
        String type = rule[0];
        if (type.startsWith("enum:")) {
            String[] options = type.substring(5).split("\\|");
            for (String option : options) {
                if (option.equals(value)) {
                    return null;
                }
            }
            return key + " 必须是 " + type.substring(5) + " 之一";
        }
        if ("bool".equals(type)) {
            if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)
                    || "1".equals(value) || "0".equals(value)) {
                return null;
            }
            return key + " 必须为 true/false";
        }
        int min = Integer.parseInt(rule[1]);
        int max = Integer.parseInt(rule[2]);
        if ("int".equals(type)) {
            try {
                int n = Integer.parseInt(value);
                if (n < min || n > max) {
                    return key + " 超出范围 [" + min + ", " + max + "]";
                }
                return null;
            } catch (NumberFormatException ex) {
                return key + " 必须为整数";
            }
        }
        if (value.length() < min || value.length() > max) {
            return key + " 长度须在 [" + min + ", " + max + "]";
        }
        return null;
    }

    private Object coerce(String key, String type, String value) {
        if ("bool".equals(type)) {
            return "true".equalsIgnoreCase(value) || "1".equals(value);
        }
        if ("int".equals(type)) {
            return Integer.valueOf(value);
        }
        return value;
    }
}
