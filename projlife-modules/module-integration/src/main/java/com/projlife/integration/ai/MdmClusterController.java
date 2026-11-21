package com.projlife.integration.ai;

import com.projlife.common.api.ApiResponse;
import com.projlife.security.auth.RequirePermission;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * AGT-03 主数据查重聚类接口（L2-1）：异步启动/进度/候选列表/人工确认。
 * 权限：mdm:material:edit（治理操作口径；候选生成不修改物料，人工合并走既有流程）。
 */
@RestController
@RequestMapping("/api/v1/mdm-ai/cluster")
public class MdmClusterController {

    private final MdmAiClusterService clusterService;

    public MdmClusterController(MdmAiClusterService clusterService) {
        this.clusterService = clusterService;
    }

    @PostMapping("/start")
    @RequirePermission("mdm:material:edit")
    public ApiResponse<Map<String, Object>> start() {
        return ApiResponse.ok(clusterService.start());
    }

    @GetMapping("/status")
    @RequirePermission("mdm:material:edit")
    public ApiResponse<Map<String, Object>> status() {
        return ApiResponse.ok(clusterService.status());
    }

    @GetMapping("/candidates")
    @RequirePermission("mdm:material:edit")
    public ApiResponse<List<Map<String, Object>>> candidates(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String batchNo) {
        return ApiResponse.ok(clusterService.candidates(status, batchNo));
    }

    @PostMapping("/candidates/{id}/decide")
    @RequirePermission("mdm:material:edit")
    public ApiResponse<Void> decide(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        clusterService.decide(id, Boolean.TRUE.equals(body.get("confirmed")), (String) body.get("remark"));
        return ApiResponse.ok();
    }
}
