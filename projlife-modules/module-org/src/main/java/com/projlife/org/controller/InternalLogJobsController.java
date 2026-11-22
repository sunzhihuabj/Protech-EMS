package com.projlife.org.controller;

import com.projlife.common.api.ApiResponse;
import com.projlife.org.service.LogRetentionService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内部日志治理入口（R32 专家评审 DBA C-1 落地）：供 job 进程调用的日志保留清理端点。
 * 前缀 /api/internal/** 走安全白名单（InternalKeyFilter，与其他内部端点同口径）。
 */
@RestController
@RequestMapping("/api/internal/jobs")
public class InternalLogJobsController {

    private final LogRetentionService logRetentionService;

    public InternalLogJobsController(LogRetentionService logRetentionService) {
        this.logRetentionService = logRetentionService;
    }

    /** 日志滚动清理：sys_operation_log / ai_call_log 超保留天数分批删除 */
    @PostMapping("/log-retention")
    public ApiResponse<Map<String, Object>> logRetention() {
        int[] r = logRetentionService.retain();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("operationLogDeleted", r[0]);
        result.put("aiCallLogDeleted", r[1]);
        return ApiResponse.ok(result);
    }
}
