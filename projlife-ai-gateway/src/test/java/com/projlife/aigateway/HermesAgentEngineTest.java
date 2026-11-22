package com.projlife.aigateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HermesAgentEngine 单测：命令拼装（面板参数全量映射）/ stream-json 解析 / 失败路径。
 * 不依赖 WSL——HermesRunner 用匿名桩。
 */
class HermesAgentEngineTest {

    private final ObjectMapper om = new ObjectMapper();

    private HermesAgentEngine engine(HermesAgentEngine.HermesRunner runner) {
        HermesConfigService cfg = new HermesConfigService(key -> null, om,
                props("z-ai/glm-5.3-flash", 180000L));
        return new HermesAgentEngine(cfg, om, runner);
    }

    /** E3 收敛：HermesProps 构造。差异化字段显式覆盖，其余沿用代码缺省值（与原 @Value 逐参一致） */
    private HermesConfigService.HermesProps props(String model, long timeoutMs) {
        HermesConfigService.HermesProps p = new HermesConfigService.HermesProps();
        p.setHermesBinary("/home/t/hermes");
        p.setModel(model);
        p.setTimeoutMs(timeoutMs);
        p.setCacheTtlMs(0);
        p.setVisionUrl("http://lm:1234/v1/chat/completions");
        p.setVisionModel("stub/vision-1");
        p.setCrossModel("stub/vision-e4b");
        return p;
    }

    private Map<String, Object> config() {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("enabled", true);
        c.put("wslDistro", "Ubuntu");
        c.put("hermesBinary", "/home/t/hermes");
        c.put("model", "stub/model-1");
        c.put("reasoning", "low");
        c.put("toolsets", "memory,skills");
        c.put("maxTurns", 5);
        c.put("timeoutMs", 60000L);
        c.put("outputRules", "");
        return c;
    }

    @Test
    @DisplayName("命令拼装：面板参数全量映射到 hermes CLI 旗标")
    void buildShellMapsAllParams() {
        HermesAgentEngine eng = engine((cmd, t) -> null);
        String shell = eng.buildShell("/home/t/hermes", config(), "QkE2NA==", "/tmp/pl.txt", null, null, null);
        assertTrue(shell.contains("HERMES_DISABLE_LAZY_INSTALLS=1"), "禁用懒安装");
        assertTrue(shell.contains("printf %s 'QkE2NA==' | base64 -d > /tmp/pl.txt"), "载荷注入");
        assertTrue(shell.contains("-m 'stub/model-1'"), "模型");
        assertTrue(shell.contains("--reasoning 'low'"), "推理档位");
        assertTrue(shell.contains("-t 'memory,skills'"), "工具集");
        assertTrue(shell.contains("--max-turns 5"), "轮数上限");
        assertTrue(shell.contains("--query-file /tmp/pl.txt"), "载荷文件");
        assertTrue(shell.contains("rm -f /tmp/pl.txt"), "清理");
        assertTrue(shell.contains("/home/t/hermes"), "二进制路径");
    }

    @Test
    @DisplayName("stream-json 解析：混合输出中取最后一个 result 事件")
    void parseResultFromMixedOutput() {
        HermesAgentEngine eng = engine((cmd, t) -> null);
        String stdout = "{\"type\": \"system\", \"subtype\": \"init\"}\n"
                + "Session: local-abc\n"
                + "{\"type\": \"text\", \"text\": \"中间\", \"timestamp\": 1}\n"
                + "{\"type\": \"result\", \"session_id\": \"local-abc\", \"exit_code\": 0, "
                + "\"text\": \"{\\\"summary\\\":\\\"最终\\\"}\", "
                + "\"tokens\": {\"input\": 10, \"output\": 5, \"total\": 15}, \"duration_ms\": 900}\n";
        HermesAgentEngine.EngineResult r = eng.parseResult(stdout);
        assertNotNull(r);
        assertEquals(0, r.exitCode);
        assertEquals(15, r.totalTokens);
        assertEquals(900, r.durationMs);
        assertEquals("local-abc", r.sessionId);
        assertEquals("{\"summary\":\"最终\"}", r.text);
    }

    @Test
    @DisplayName("invoke 成功路径：桩返回 result → EngineResult")
    void invokeSuccess() {
        String resultLine = "{\"type\": \"result\", \"session_id\": \"s1\", \"exit_code\": 0, "
                + "\"text\": \"正常\", \"tokens\": {\"total\": 7}, \"duration_ms\": 50}";
        HermesAgentEngine eng = engine((cmd, t) -> {
            assertEquals("wsl.exe", cmd.get(0));
            assertEquals("-d", cmd.get(1));
            assertEquals("Ubuntu", cmd.get(2));
            return new HermesAgentEngine.RunOutput(resultLine, "", 0);
        });
        HermesAgentEngine.EngineResult r = eng.invoke("AI-001", "系统提示词", "业务数据");
        assertEquals("正常", r.text);
        assertEquals(7, r.totalTokens);
    }

    @Test
    @DisplayName("invoke 失败路径：非零退出码 → HermesInvocationException")
    void invokeNonZeroExit() {
        HermesAgentEngine eng = engine((cmd, t) ->
                new HermesAgentEngine.RunOutput("", "model connection failed", 1));
        HermesAgentEngine.HermesInvocationException ex = assertThrows(
                HermesAgentEngine.HermesInvocationException.class,
                () -> eng.invoke("AI-001", "p", "u"));
        assertTrue(ex.getMessage().contains("退出码 1"));
    }

    @Test
    @DisplayName("invoke 失败路径：无 result 事件 → 异常")
    void invokeNoResultEvent() {
        HermesAgentEngine eng = engine((cmd, t) ->
                new HermesAgentEngine.RunOutput("{\"type\": \"system\"}\n", "", 0));
        HermesAgentEngine.HermesInvocationException ex = assertThrows(
                HermesAgentEngine.HermesInvocationException.class,
                () -> eng.invoke("AI-001", "p", "u"));
        assertTrue(ex.getMessage().contains("无 result 事件"));
    }

    @Test
    @DisplayName("invoke 失败路径：enabled=false → 面板停用异常")
    void invokeDisabled() {
        // 通过 sys_config 桩注入 enabled=false（面板停用口径）
        HermesConfigService cfg = new HermesConfigService(key -> "{\"enabled\":false}", om,
                props("m", 1000L));
        HermesAgentEngine eng = new HermesAgentEngine(cfg, om, (cmd, t) -> null);
        HermesAgentEngine.HermesInvocationException ex = assertThrows(
                HermesAgentEngine.HermesInvocationException.class,
                () -> eng.invoke("AI-001", "p", "u"));
        assertTrue(ex.getMessage().contains("面板停用"));
    }
}
