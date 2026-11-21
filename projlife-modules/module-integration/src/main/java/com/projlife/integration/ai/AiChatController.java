package com.projlife.integration.ai;

import com.projlife.common.api.ApiResponse;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 对话工作台代理（V26 菜单 /ai/chat）：前端 → 主应用 → AI 网关（Hermes AI-CHAT 契约）。
 * 口径：登录即可问（Ask 级只读，无写操作）；近 6 轮历史随载荷透传给引擎作为上下文。
 */
@RestController
@RequestMapping("/api/v1/ai")
public class AiChatController {

    private final AiGatewayClient gatewayClient;

    public AiChatController(AiGatewayClient gatewayClient) {
        this.gatewayClient = gatewayClient;
    }

    @PostMapping("/chat")
    public ApiResponse<Map<String, Object>> chat(@RequestBody Map<String, Object> body) {
        String question = String.valueOf(body.getOrDefault("question", "")).trim();
        if (question.isEmpty()) {
            question = "（空消息）";
        }
        // L2-2 知识问答：knowledge=true → AI-KB 契约（业务规则知识注入）
        String aiCode = Boolean.TRUE.equals(body.get("knowledge")) ? "AI-KB" : "AI-CHAT";
        Object history = body.get("history");
        Map<String, Object> payload = new HashMap<>();
        payload.put("question", question);
        payload.put("history", history instanceof List ? history : List.of());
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
