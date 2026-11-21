package com.projlife.aigateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Hermes Agent 原生引擎（唯一 AI 引擎）：
 * Windows 网关经 wsl.exe 调用本机 WSL 内 hermes CLI 的原生一次性能力——
 * <pre>hermes chat --oneshot --cli --format stream-json [-m M][--reasoning R][-t T]
 *      [--max-turns N][--run-budget S][--safe-mode] --query-file F</pre>
 * 载荷经 base64 注入 WSL /tmp（多行/中文安全，规避 shell 转义），输出解析 stream-json 的
 * result 事件（text/exit_code/tokens/duration_ms）。
 * 任何失败抛 HermesInvocationException → 控制器统一 DEGRADED（业务不阻塞，FR-AI 铁律）。
 */
@Component
public class HermesAgentEngine {

    private static final Logger log = LoggerFactory.getLogger(HermesAgentEngine.class);

    private final HermesConfigService configService;
    private final ObjectMapper objectMapper;
    private final HermesRunner runner;

    public HermesAgentEngine(HermesConfigService configService, ObjectMapper objectMapper, HermesRunner runner) {
        this.configService = configService;
        this.objectMapper = objectMapper;
        this.runner = runner;
    }

    /** 一次 Hermes 调用的产出 */
    public static class EngineResult {
        public String text;
        public int exitCode;
        public int totalTokens;
        public long durationMs;
        public String sessionId;
    }

    /** 调用失败（非零退出/超时/无结果事件/进程异常） */
    public static class HermesInvocationException extends RuntimeException {
        public HermesInvocationException(String message) {
            super(message);
        }
    }

    /**
     * 执行一次 agent 一次性任务。
     * @param aiCode      业务 AI 编号（进载荷与日志）
     * @param systemPrompt 契约提示词（PromptRegistry）
     * @param userContent  业务载荷文本
     */
    public EngineResult invoke(String aiCode, String systemPrompt, String userContent) {
        return invoke(aiCode, systemPrompt, userContent, null, null, null);
    }

    /**
     * 带会话续聊的重载（P1 会话记忆）：sessionId 非空 → --resume 真记忆续聊。
     */
    public EngineResult invoke(String aiCode, String systemPrompt, String userContent, String sessionId) {
        return invoke(aiCode, systemPrompt, userContent, sessionId, null, null);
    }

    /**
     * 全参重载（P5 手 + MOA 交叉验证）：toolsetsOverride 覆写工具集（分级授权三档）；
     * modelOverride 非空 → -m 换模型（交叉验证用第二模型独立复核）。
     */
    public EngineResult invoke(String aiCode, String systemPrompt, String userContent,
                               String sessionId, String toolsetsOverride, String modelOverride) {
        Map<String, Object> config = configService.current();
        if (!configService.getBool(config, "enabled", true)) {
            throw new HermesInvocationException("Hermes 引擎已被面板停用（enabled=false）");
        }
        String binary = configService.getString(config, "hermesBinary");
        String distro = configService.getString(config, "wslDistro");
        long timeoutMs = configService.getLong(config, "timeoutMs", 180000L);

        // P1 会话记忆：续聊轮（sessionId 非空）不再拼系统提示词——会话已携带首轮上下文，
        // 重发会被模型当成新的设定消息（实测致"请提出您的问题"误答）。
        // 任务编号不拼入查询（ai_call_log 已记录；实测会泄露进自由文本回答）
        String query = (sessionId != null && !sessionId.trim().isEmpty())
                ? userContent
                : systemPrompt + "\n\n【业务数据】\n" + userContent;
        String b64 = Base64.getEncoder().encodeToString(query.getBytes(StandardCharsets.UTF_8));
        String queryFile = "/tmp/pl-ai-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12) + ".txt";

        List<String> command = new ArrayList<>();
        command.add("wsl.exe");
        command.add("-d");
        command.add(distro);
        command.add("-e");
        command.add("bash");
        command.add("-lc");
        command.add(buildShell(binary, config, b64, queryFile, sessionId, toolsetsOverride, modelOverride));

        RunOutput out;
        try {
            out = runner.run(command, timeoutMs);
        } catch (HermesInvocationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new HermesInvocationException("WSL 调用失败：" + rootMessage(ex));
        }

        if (out.exitCode != 0 && (out.stdout == null || !out.stdout.contains("\"type\": \"result\""))) {
            throw new HermesInvocationException("Hermes 退出码 " + out.exitCode
                    + (out.stderr == null || out.stderr.isEmpty() ? "" : "：" + lastLine(out.stderr)));
        }
        EngineResult result = parseResult(out.stdout);
        if (result == null) {
            throw new HermesInvocationException("Hermes 无 result 事件（输出 "
                    + (out.stdout == null ? 0 : out.stdout.length()) + " 字符）");
        }
        if (result.exitCode != 0) {
            throw new HermesInvocationException("Hermes 任务失败 exit_code=" + result.exitCode
                    + (result.text == null || result.text.isEmpty() ? "" : "：" + result.text));
        }
        if (result.text == null || result.text.trim().isEmpty()) {
            throw new HermesInvocationException("Hermes 返回空文本");
        }
        log.info("Hermes 调用完成 aiCode={} session={} tokens={} duration={}ms",
                aiCode, result.sessionId, result.totalTokens, result.durationMs);
        return result;
    }

    /** 组装 WSL 内 shell 片段：写载荷 → 跑 agent → 清理。
     * 注：--run-budget（gateway CLI 不支持，改用 hermes config.yaml 原生 agent.run_budget_seconds）与
     * --safe-mode（强制走 OpenRouter 白名单，与 custom: provider 冲突）均不进命令行。
     * P1 会话记忆：sessionId 非空 → --resume 续聊（调用方须先校验字符集防注入）。 */
    String buildShell(String binary, Map<String, Object> config, String b64, String queryFile,
                      String sessionId, String toolsetsOverride, String modelOverride) {
        StringBuilder shell = new StringBuilder();
        shell.append("export HERMES_DISABLE_LAZY_INSTALLS=1; ");
        shell.append("printf %s ").append(quote(b64)).append(" | base64 -d > ").append(queryFile).append("; ");
        shell.append(quote(binary)).append(" chat --oneshot --cli --format stream-json");
        // MOA 交叉验证：调用级模型覆写（第二模型独立复核）优先于面板模型
        String model = notBlank(modelOverride) ? modelOverride : configService.getString(config, "model");
        if (notBlank(model)) {
            shell.append(" -m ").append(quote(model));
        }
        String reasoning = configService.getString(config, "reasoning");
        if (notBlank(reasoning)) {
            shell.append(" --reasoning ").append(quote(reasoning));
        }
        // P5 手：调用级工具集覆写（分级授权）优先于面板配置
        String toolsets = toolsetsOverride != null && !toolsetsOverride.trim().isEmpty()
                ? toolsetsOverride : configService.getString(config, "toolsets");
        if (notBlank(toolsets)) {
            shell.append(" -t ").append(quote(toolsets));
        }
        int maxTurns = configService.getInt(config, "maxTurns", 3);
        if (maxTurns > 0) {
            shell.append(" --max-turns ").append(maxTurns);
        }
        if (sessionId != null && !sessionId.trim().isEmpty() && sessionId.matches("[A-Za-z0-9_-]+")) {
            shell.append(" --resume ").append(quote(sessionId.trim()));
        }
        shell.append(" --query-file ").append(queryFile).append("; ");
        shell.append("rm -f ").append(queryFile);
        return shell.toString();
    }

    /** 解析 stream-json：取最后一个 result 事件 */
    EngineResult parseResult(String stdout) {
        if (stdout == null || stdout.isEmpty()) {
            return null;
        }
        EngineResult last = null;
        for (String line : stdout.split("\r?\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("{")) {
                continue;
            }
            try {
                JsonNode node = objectMapper.readTree(trimmed);
                if ("result".equals(node.path("type").asText())) {
                    last = new EngineResult();
                    last.text = node.path("text").asText("");
                    last.exitCode = node.path("exit_code").asInt(0);
                    last.totalTokens = node.path("tokens").path("total").asInt(0);
                    last.durationMs = node.path("duration_ms").asLong(0);
                    last.sessionId = node.path("session_id").asText("");
                }
            } catch (Exception ignored) {
                // 非 JSON 行（如 Session: 提示行）跳过
            }
        }
        return last;
    }

    /** 健康探测：二进制可达且可执行 */
    public Map<String, Object> probe() {
        Map<String, Object> config = configService.current();
        Map<String, Object> health = new java.util.LinkedHashMap<>();
        health.put("mode", "HERMES");
        if (!configService.getBool(config, "enabled", true)) {
            health.put("status", "DISABLED");
            health.put("message", "Hermes 引擎已被面板停用");
            return health;
        }
        String binary = configService.getString(config, "hermesBinary");
        String distro = configService.getString(config, "wslDistro");
        List<String> command = new ArrayList<>();
        command.add("wsl.exe");
        command.add("-d");
        command.add(distro);
        command.add("-e");
        command.add("bash");
        command.add("-lc");
        command.add("test -x " + quote(binary) + " && echo PROBE_OK");
        try {
            RunOutput out = runner.run(command, 10000);
            if (out.stdout != null && out.stdout.contains("PROBE_OK")) {
                health.put("status", "UP");
                health.put("model", configService.getString(config, "model"));
                health.put("hermesBinary", binary);
            } else {
                health.put("status", "DEGRADED");
                health.put("message", "hermes 二进制不可执行：" + binary);
            }
        } catch (Exception ex) {
            health.put("status", "DEGRADED");
            health.put("message", "WSL 探测失败：" + rootMessage(ex));
        }
        return health;
    }

    private String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private boolean notBlank(String value) {
        return value != null && !value.trim().isEmpty() && !"null".equals(value);
    }

    private String lastLine(String text) {
        String[] lines = text.trim().split("\r?\n");
        return lines[lines.length - 1];
    }

    private String rootMessage(Exception ex) {
        Throwable t = ex;
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage() == null ? ex.getMessage() : t.getMessage();
    }

    /** 进程执行产物 */
    public static class RunOutput {
        public final String stdout;
        public final String stderr;
        public final int exitCode;

        public RunOutput(String stdout, String stderr, int exitCode) {
            this.stdout = stdout;
            this.stderr = stderr;
            this.exitCode = exitCode;
        }
    }

    /** 执行器抽象：生产=WSL 进程；测试=桩 */
    public interface HermesRunner {
        RunOutput run(List<String> command, long timeoutMs) throws Exception;
    }

    /** 默认执行器：wsl.exe 进程 + 超时强杀 */
    @Component
    public static class ProcessHermesRunner implements HermesRunner {

        @Override
        public RunOutput run(List<String> command, long timeoutMs) throws Exception {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(false);
            Process process = pb.start();
            StringBuilder stdout = new StringBuilder();
            StringBuilder stderr = new StringBuilder();
            Thread outReader = drain(process.getInputStream(), stdout);
            Thread errReader = drain(process.getErrorStream(), stderr);
            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                outReader.join(2000);
                errReader.join(2000);
                throw new HermesInvocationException("Hermes 调用超时（>" + timeoutMs + "ms，面板可调 timeoutMs/runBudgetSeconds）");
            }
            outReader.join(2000);
            errReader.join(2000);
            return new RunOutput(stdout.toString(), stderr.toString(), process.exitValue());
        }

        private Thread drain(java.io.InputStream stream, StringBuilder target) {
            Thread thread = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        target.append(line).append('\n');
                    }
                } catch (Exception ignored) {
                    // 进程被强杀时流关闭，静默
                }
            });
            thread.setDaemon(true);
            thread.start();
            return thread;
        }
    }
}
