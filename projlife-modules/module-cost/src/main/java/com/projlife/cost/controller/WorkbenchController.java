package com.projlife.cost.controller;

import com.projlife.common.api.ApiResponse;
import com.projlife.cost.service.WorkbenchSummaryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作台聚合接口（UI 开发包 03 规格阶段二）：GET /api/v1/workbench/summary。
 *
 * <p>全部登录用户可用（03 规格），故不加 @RequirePermission；
 * 只读聚合且前端高频轮询，写审计 @Audited（03 册 §七 仅写操作）不适用，避免审计洪水。</p>
 */
@RestController
@RequestMapping("/api/v1/workbench")
public class WorkbenchController {

    private final WorkbenchSummaryService summaryService;

    public WorkbenchController(WorkbenchSummaryService summaryService) {
        this.summaryService = summaryService;
    }

    /** 工作台聚合：greeting/today + 4 项指标 + 红灯卡 + 我的待办（段间降级隔离，见 Service） */
    @GetMapping("/summary")
    public ApiResponse<WorkbenchSummaryService.WorkbenchSummary> summary() {
        return ApiResponse.ok(summaryService.summary());
    }
}
