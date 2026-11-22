package com.projlife.aigateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Hermes Agent 运行参数：sys_config 键 ai.agent.hermes（JSON）> application.yml 默认值。
 * 30s 内存缓存，AI 配置面板改库后热生效（无需重启网关）。
 * E3 整改（@ConfigurationProperties 收敛）：原 20 个 @Value 构造参数收敛为内嵌
 * {@link HermesProps} 配置类（prefix=projlife.ai.hermes），缺省值与对外行为零变化。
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
                               HermesProps props) {
        this.sysConfigMapper = sysConfigMapper;
        this.objectMapper = objectMapper;
        this.cacheTtlMs = props.getCacheTtlMs();
        this.defaults = new java.util.LinkedHashMap<>();
        defaults.put("enabled", props.isEnabled());
        defaults.put("wslDistro", props.getWslDistro());
        defaults.put("hermesBinary", props.getHermesBinary());
        defaults.put("model", props.getModel());
        defaults.put("reasoning", props.getReasoning());
        defaults.put("toolsets", props.getToolsets());
        defaults.put("maxTurns", props.getMaxTurns());
        defaults.put("runBudgetSeconds", props.getRunBudgetSeconds());
        defaults.put("timeoutMs", props.getTimeoutMs());
        defaults.put("safeMode", props.isSafeMode());
        defaults.put("outputRules", props.getOutputRules());
        defaults.put("sysConfigKey", props.getSysConfigKey());
        defaults.put("visionUrl", props.getVisionUrl());
        defaults.put("visionModel", props.getVisionModel());
        defaults.put("allowHands", props.isAllowHands());
        defaults.put("crossCheck", props.isCrossCheck());
        defaults.put("crossModel", props.getCrossModel());
        // P5 手（评审 D-1）：hands 档用户白名单（逗号分隔用户编码/operatorId，空=全部降级 assistant）
        defaults.put("handsOperators", props.getHandsOperators());
        // 每用户日内 AI 调用配额（评审 C-1，超限 429；<=0 不限制）
        defaults.put("dailyCallLimit", props.getDailyCallLimit());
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

    /**
     * projlife.ai.hermes.* 配置属性（E3 收敛）：字段名与 application.yml kebab 键经
     * relaxed binding 对齐；字段缺省值与原 @Value 默认值逐一相同。
     * 其中 run-budget-seconds / safe-mode 无 yml 键，仅靠代码缺省值生效（与原口径一致）。
     */
    @Component
    @ConfigurationProperties(prefix = "projlife.ai.hermes")
    public static class HermesProps {
        private boolean enabled = true;
        private String wslDistro = "Ubuntu";
        private String hermesBinary = "/home/sunzhihua/.hermes-web-ui/desktop-runtime/hermes/0.22.5/linux-x64/python/venv/bin/hermes";
        private String model = "z-ai/glm-5.3-flash";
        private String reasoning = "minimal";
        private String toolsets = "memory";
        private int maxTurns = 3;
        private int runBudgetSeconds = 150;
        private long timeoutMs = 180000L;
        private boolean safeMode = true;
        private String outputRules = "";
        private String sysConfigKey = "ai.agent.hermes";
        private long cacheTtlMs = 30000L;
        private String visionUrl = "http://localhost:1234/v1/chat/completions";
        private String visionModel = "google/gemma-4-e2b";
        private boolean allowHands = false;
        private boolean crossCheck = false;
        private String crossModel = "google/gemma-4-e4b";
        private String handsOperators = "";
        private int dailyCallLimit = 200;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getWslDistro() {
            return wslDistro;
        }

        public void setWslDistro(String wslDistro) {
            this.wslDistro = wslDistro;
        }

        public String getHermesBinary() {
            return hermesBinary;
        }

        public void setHermesBinary(String hermesBinary) {
            this.hermesBinary = hermesBinary;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getReasoning() {
            return reasoning;
        }

        public void setReasoning(String reasoning) {
            this.reasoning = reasoning;
        }

        public String getToolsets() {
            return toolsets;
        }

        public void setToolsets(String toolsets) {
            this.toolsets = toolsets;
        }

        public int getMaxTurns() {
            return maxTurns;
        }

        public void setMaxTurns(int maxTurns) {
            this.maxTurns = maxTurns;
        }

        public int getRunBudgetSeconds() {
            return runBudgetSeconds;
        }

        public void setRunBudgetSeconds(int runBudgetSeconds) {
            this.runBudgetSeconds = runBudgetSeconds;
        }

        public long getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(long timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public boolean isSafeMode() {
            return safeMode;
        }

        public void setSafeMode(boolean safeMode) {
            this.safeMode = safeMode;
        }

        public String getOutputRules() {
            return outputRules;
        }

        public void setOutputRules(String outputRules) {
            this.outputRules = outputRules;
        }

        public String getSysConfigKey() {
            return sysConfigKey;
        }

        public void setSysConfigKey(String sysConfigKey) {
            this.sysConfigKey = sysConfigKey;
        }

        public long getCacheTtlMs() {
            return cacheTtlMs;
        }

        public void setCacheTtlMs(long cacheTtlMs) {
            this.cacheTtlMs = cacheTtlMs;
        }

        public String getVisionUrl() {
            return visionUrl;
        }

        public void setVisionUrl(String visionUrl) {
            this.visionUrl = visionUrl;
        }

        public String getVisionModel() {
            return visionModel;
        }

        public void setVisionModel(String visionModel) {
            this.visionModel = visionModel;
        }

        public boolean isAllowHands() {
            return allowHands;
        }

        public void setAllowHands(boolean allowHands) {
            this.allowHands = allowHands;
        }

        public boolean isCrossCheck() {
            return crossCheck;
        }

        public void setCrossCheck(boolean crossCheck) {
            this.crossCheck = crossCheck;
        }

        public String getCrossModel() {
            return crossModel;
        }

        public void setCrossModel(String crossModel) {
            this.crossModel = crossModel;
        }

        public String getHandsOperators() {
            return handsOperators;
        }

        public void setHandsOperators(String handsOperators) {
            this.handsOperators = handsOperators;
        }

        public int getDailyCallLimit() {
            return dailyCallLimit;
        }

        public void setDailyCallLimit(int dailyCallLimit) {
            this.dailyCallLimit = dailyCallLimit;
        }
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
