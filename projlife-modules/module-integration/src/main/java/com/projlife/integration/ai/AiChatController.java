package com.projlife.integration.ai;

import com.projlife.common.api.ApiResponse;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AI 对话工作台代理（V26 菜单 /ai/chat）：前端 → 主应用 → AI 网关（Hermes AI-CHAT 契约）。
 * 口径：登录即可问（Ask 级只读，无写操作）；近 6 轮历史随载荷透传给引擎作为上下文。
 */
@RestController
@RequestMapping("/api/v1/ai")
public class AiChatController {

    private final AiGatewayClient gatewayClient;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    /** 评审 D-4：material-match 每 user 日频控上限 */
    private static final int MATERIAL_MATCH_DAILY_LIMIT = 20;
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    /** key=userId+":"+aiCode，按日整表重置（同 AiGatewayController.dailyCalls 口径） */
    private final ConcurrentHashMap<String, AtomicInteger> dailyCalls = new ConcurrentHashMap<>();
    private volatile String quotaDay = LocalDate.now().format(DAY_FMT);

    public AiChatController(AiGatewayClient gatewayClient, org.springframework.jdbc.core.JdbcTemplate jdbcTemplate) {
        this.gatewayClient = gatewayClient;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** AGT-13 日报润色：要点 → 规范施工日报正文（登录即可，Ask 级） */
    @PostMapping("/draft-daily")
    public ApiResponse<Map<String, Object>> draftDaily(@RequestBody Map<String, Object> body) {
        Map<String, Object> payload = new HashMap<>(body);
        return ApiResponse.ok(gatewayClient.call("AI-013", "eng_daily_log", null, payload));
    }

    /** AGT-15 会议纪要结构化解析（Ask 级，只读） */
    @PostMapping("/parse-minutes")
    public ApiResponse<Map<String, Object>> parseMinutes(@RequestBody Map<String, Object> body) {
        Map<String, Object> payload = new HashMap<>(body);
        return ApiResponse.ok(gatewayClient.call("AI-015", "kb_meeting", null, payload));
    }

    /** AGT-19 报表解读（Ask 级，只读；报表数据由前端从已加载报表传入） */
    @PostMapping("/explain-report")
    public ApiResponse<Map<String, Object>> explainReport(@RequestBody Map<String, Object> body) {
        Map<String, Object> payload = new HashMap<>(body);
        return ApiResponse.ok(gatewayClient.call("AI-019", "cost_report", null, payload));
    }

    /** AGT-10 盘点差异归因（Ask 级，只读；差异行由前端从已加载盘点数据传入） */
    @PostMapping("/count-attrib")
    public ApiResponse<Map<String, Object>> countAttrib(@RequestBody Map<String, Object> body) {
        Map<String, Object> payload = new HashMap<>(body);
        return ApiResponse.ok(gatewayClient.call("AI-010", "inv_count", null, payload));
    }

    /** AGT-06 物料模糊匹配（录入端前置查重；评审 D-4：样本降为 20 条仅 id/materialCode/materialName/spec 四列 + 每 user 日限 20 次） */
    @PostMapping("/material-match")
    public ApiResponse<Map<String, Object>> materialMatch(@RequestBody Map<String, Object> body) {
        acquireDailyQuota("AI-006", MATERIAL_MATCH_DAILY_LIMIT);
        Map<String, Object> payload = new HashMap<>(body);
        try {
            List<Map<String, Object>> sample = jdbcTemplate.queryForList(
                    "SELECT id, material_code AS materialCode, material_name AS materialName, spec "
                            + "FROM md_material WHERE deleted = 0 ORDER BY id DESC LIMIT 20");
            payload.put("sample", sample);
        } catch (Exception ignored) {
            payload.put("sample", List.of());
        }
        return ApiResponse.ok(gatewayClient.call("AI-006", "mdm_material", null, payload));
    }

    /** 评审 D-4：material-match 轻量频控，key=userId+aiCode，按日整表重置（同 AiGatewayController.dailyCalls 口径）；未登录归共享桶 "0" */
    private void acquireDailyQuota(String aiCode, int limit) {
        String today = LocalDate.now().format(DAY_FMT);
        if (!today.equals(quotaDay)) {
            dailyCalls.clear();
            quotaDay = today;
        }
        Long userId = UserContextHolder.currentUserId();
        String key = (userId == null ? "0" : String.valueOf(userId)) + ":" + aiCode;
        int used = dailyCalls.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
        if (used > limit) {
            throw BizException.of(ErrorCode.TOO_MANY,
                    "AI-006 物料匹配今日调用已达上限（" + limit + " 次/日）");
        }
    }

    @PostMapping("/chat")
    public ApiResponse<Map<String, Object>> chat(@RequestBody Map<String, Object> body) {
        String question = String.valueOf(body.getOrDefault("question", "")).trim();
        if (question.isEmpty()) {
            question = "（空消息）";
        }
        // 通道映射（L2-2/L2-5）：general→AI-CHAT / knowledge→AI-KB / data→AI-016 ChatBI
        String channel = String.valueOf(body.getOrDefault("channel", "general"));
        String aiCode;
        if ("knowledge".equals(channel)) {
            aiCode = "AI-KB";
        } else if ("data".equals(channel)) {
            aiCode = "AI-016";
        } else {
            aiCode = "AI-CHAT";
        }
        if (body.get("knowledge") != null && Boolean.TRUE.equals(body.get("knowledge"))) {
            aiCode = "AI-KB"; // 兼容旧字段
        }
        Object history = body.get("history");
        Map<String, Object> payload = new HashMap<>();
        payload.put("question", question);
        payload.put("history", history instanceof List ? history : List.of());
        // L2-5 ChatBI：指标目录注入（kb_metric_def 只读白名单口径，禁止编造数值）
        if ("AI-016".equals(aiCode)) {
            try {
                List<Map<String, Object>> catalog = jdbcTemplate.queryForList(
                        "SELECT metric_code, metric_name, formula, target FROM kb_metric_def WHERE deleted = 0 ORDER BY id");
                payload.put("catalog", catalog);
            } catch (Exception ignored) {
                payload.put("catalog", List.of());
            }
        }
        if (body.get("sessionId") != null && !String.valueOf(body.get("sessionId")).isEmpty()) {
            payload.put("sessionId", String.valueOf(body.get("sessionId")));
        }
        if (body.get("imageBase64") != null && !String.valueOf(body.get("imageBase64")).isEmpty()) {
            payload.put("imageBase64", String.valueOf(body.get("imageBase64")));
        }
        if (body.get("mode") != null && !String.valueOf(body.get("mode")).isEmpty()) {
            payload.put("mode", String.valueOf(body.get("mode")));
        }
        return ApiResponse.ok(gatewayClient.call(aiCode, "ai_chat", null, payload));
    }
}
