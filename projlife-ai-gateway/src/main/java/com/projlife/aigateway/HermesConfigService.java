package com.projlife.aigateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Hermes Agent 运行参数：sys_config 键 ai.agent.hermes（JSON）> application.yml 默认值。
 * 30s 内存缓存，AI 配置面板改库后热生效（无需重启网关）。
 */
@Component
public class HermesConfigService {

    private static final Logger log = LoggerFactory.getLogger(HermesConfigService.class);

    private final HermesSysConfigMapper sysConfigMapper;
    private final ObjectMapper objectMapper;
    private final long cacheTtlMs;
    private final Map<String, Object> defaults;
    private final AtomicReference<Cached> cache = new AtomicReference<>();

    public HermesConfigService(HermesSysConfigMapper sysConfigMapper, ObjectMapper objectMapper,
                               @Value("${projlife.ai.hermes.enabled:true}") boolean enabled,
                               @Value("${projlife.ai.hermes.wsl-distro:Ubuntu}") String wslDistro,
                               @Value("${projlife.ai.hermes.hermes-binary:/home/sunzhihua/.hermes-web-ui/desktop-runtime/hermes/0.22.5/linux-x64/python/venv/bin/hermes}") String hermesBinary,
                               @Value("${projlife.ai.hermes.model:z-ai/glm-5.3-flash}") String model,
                               @Value("${projlife.ai.hermes.reasoning:minimal}") String reasoning,
                               @Value("${projlife.ai.hermes.toolsets:memory}") String toolsets,
                               @Value("${projlife.ai.hermes.max-turns:3}") int maxTurns,
                               @Value("${projlife.ai.hermes.run-budget-seconds:150}") int runBudgetSeconds,
                               @Value("${projlife.ai.hermes.timeout-ms:180000}") long timeoutMs,
                               @Value("${projlife.ai.hermes.safe-mode:true}") boolean safeMode,
                               @Value("${projlife.ai.hermes.output-rules:}") String outputRules,
                               @Value("${projlife.ai.hermes.sys-config-key:ai.agent.hermes}") String sysConfigKey,
                               @Value("${projlife.ai.hermes.cache-ttl-ms:30000}") long cacheTtlMs,
                               @Value("${projlife.ai.hermes.vision-url:http://localhost:1234/v1/chat/completions}") String visionUrl,
                               @Value("${projlife.ai.hermes.vision-model:google/gemma-4-e2b}") String visionModel,
                               @Value("${projlife.ai.hermes.allow-hands:false}") boolean allowHands,
                               @Value("${projlife.ai.hermes.cross-check:false}") boolean crossCheck,
                               @Value("${projlife.ai.hermes.cross-model:google/gemma-4-e4b}") String crossModel,
                               @Value("${projlife.ai.hermes.hands-operators:}") String handsOperators,
                               @Value("${projlife.ai.hermes.daily-call-limit:200}") int dailyCallLimit) {
        this.sysConfigMapper = sysConfigMapper;
        this.objectMapper = objectMapper;
        this.cacheTtlMs = cacheTtlMs;
        this.defaults = new java.util.LinkedHashMap<>();
        defaults.put("enabled", enabled);
        defaults.put("wslDistro", wslDistro);
        defaults.put("hermesBinary", hermesBinary);
        defaults.put("model", model);
        defaults.put("reasoning", reasoning);
        defaults.put("toolsets", toolsets);
        defaults.put("maxTurns", maxTurns);
        defaults.put("runBudgetSeconds", runBudgetSeconds);
        defaults.put("timeoutMs", timeoutMs);
        defaults.put("safeMode", safeMode);
        defaults.put("outputRules", outputRules);
        defaults.put("sysConfigKey", sysConfigKey);
        defaults.put("visionUrl", visionUrl);
        defaults.put("visionModel", visionModel);
        defaults.put("allowHands", allowHands);
        defaults.put("crossCheck", crossCheck);
        defaults.put("crossModel", crossModel);
        // P5 手（评审 D-1）：hands 档用户白名单（逗号分隔用户编码/operatorId，空=全部降级 assistant）
        defaults.put("handsOperators", handsOperators);
        // 每用户日内 AI 调用配额（评审 C-1，超限 429；<=0 不限制）
        defaults.put("dailyCallLimit", dailyCallLimit);
    }

    /** 当前生效配置（缓存 30s）；库读失败回退默认值，绝不因配置读取阻塞业务 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> current() {
        Cached c = cache.get();
        long now = System.currentTimeMillis();
        if (c != null && now - c.loadedAt < cacheTtlMs) {
            return c.config;
        }
        Map<String, Object> merged = new java.util.LinkedHashMap<>(defaults);
        try {
            String key = String.valueOf(defaults.get("sysConfigKey"));
            String json = sysConfigMapper.selectValueByKey(key);
            if (json != null && !json.trim().isEmpty()) {
                Map<String, Object> overrides = objectMapper.readValue(json, Map.class);
                overrides.forEach((k, v) -> {
                    if (v != null && !"".equals(String.valueOf(v))) {
                        merged.put(k, v);
                    }
                });
            }
        } catch (Exception ex) {
            log.warn("Hermes 配置读取失败，使用默认值: {}", ex.getMessage());
        }
        cache.set(new Cached(merged, now));
        return merged;
    }

    /** 面板保存后立即失效缓存 */
    public void evict() {
        cache.set(null);
    }

    public String getString(Map<String, Object> config, String key) {
        return String.valueOf(config.get(key));
    }

    public int getInt(Map<String, Object> config, String key, int dft) {
        try {
            return (int) Double.parseDouble(String.valueOf(config.get(key)));
        } catch (Exception ex) {
            return dft;
        }
    }

    public long getLong(Map<String, Object> config, String key, long dft) {
        try {
            return (long) Double.parseDouble(String.valueOf(config.get(key)));
        } catch (Exception ex) {
            return dft;
        }
    }

    public boolean getBool(Map<String, Object> config, String key, boolean dft) {
        Object v = config.get(key);
        if (v == null) {
            return dft;
        }
        return Boolean.parseBoolean(String.valueOf(v)) || "1".equals(String.valueOf(v));
    }

    private static class Cached {
        final Map<String, Object> config;
        final long loadedAt;

        Cached(Map<String, Object> config, long loadedAt) {
            this.config = config;
            this.loadedAt = loadedAt;
        }
    }
}
