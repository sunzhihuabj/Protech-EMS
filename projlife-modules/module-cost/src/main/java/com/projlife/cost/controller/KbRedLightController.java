package com.projlife.cost.controller;

import com.projlife.common.api.ApiResponse;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.cost.entity.KbCardLog;
import com.projlife.cost.entity.KbCooperation;
import com.projlife.cost.service.KbCardService;
import com.projlife.cost.service.KbCooperationService;
import com.projlife.cost.service.KbRedLightService;
import com.projlife.cost.vo.KbRedLightVO;
import com.projlife.security.auth.RequirePermission;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 九板红灯预警接口（R45，docs/KB-REDLIGHT-ROLES.md §五 交互操作与权限）。
 * 全部端点 kb:card:manage（与既有卡片操作同权：驾驶舱可见角色即预警处理角色）。
 */
@RestController
@RequestMapping("/api/v1")
public class KbRedLightController {

    private final KbRedLightService redLightService;
    private final KbCardService cardService;
    private final KbCooperationService coopService;

    public KbRedLightController(KbRedLightService redLightService, KbCardService cardService,
                                KbCooperationService coopService) {
        this.redLightService = redLightService;
        this.cardService = cardService;
        this.coopService = coopService;
    }

    /** 红灯列表（scope 自动过滤；levels=CRITICAL,HIGH,MEDIUM；orderBy=severity|promise|stale|board） */
    @GetMapping("/kb/redlights")
    @RequirePermission("kb:card:manage")
    public ApiResponse<PageResp<KbRedLightVO>> redlights(PageReq pageReq,
                                                         @RequestParam(required = false) Long boardId,
                                                         @RequestParam(defaultValue = "false") boolean mineOnly,
                                                         @RequestParam(required = false) String levels,
                                                         @RequestParam(required = false) String orderBy) {
        return ApiResponse.ok(redLightService.list(pageReq, boardId, mineOnly, levels, orderBy));
    }

    /** 驾驶舱统计（总量/等级占比/板分布/闭环时效），与列表同 scope 口径 */
    @GetMapping("/kb/redlights/stats")
    @RequirePermission("kb:card:manage")
    public ApiResponse<Map<String, Object>> stats() {
        return ApiResponse.ok(redLightService.stats());
    }

    /** 更新进度说明（不改状态，追加流转日志） */
    @PostMapping("/kb/cards/{id}/progress")
    @RequirePermission("kb:card:manage")
    public ApiResponse<Void> progress(@PathVariable Long id, @RequestBody Map<String, String> body) {
        cardService.progress(id, body.get("note"));
        return ApiResponse.ok();
    }

    /** 调整预计闭环日（承诺日，CAS + 日志留痕） */
    @PostMapping("/kb/cards/{id}/replan")
    @RequirePermission("kb:card:manage")
    public ApiResponse<Void> replan(@PathVariable Long id, @RequestBody Map<String, String> body) {
        cardService.replan(id, body.get("promiseDate") == null ? null
                : LocalDate.parse(body.get("promiseDate")), body.get("note"));
        return ApiResponse.ok();
    }

    /** 关联业务单据（全链路字段，可后补） */
    @PostMapping("/kb/cards/{id}/link")
    @RequirePermission("kb:card:manage")
    public ApiResponse<Void> link(@PathVariable Long id, @RequestBody Map<String, String> body) {
        cardService.link(id, body.get("bizType"), body.get("bizNo"));
        return ApiResponse.ok();
    }

    /** 设置跟进提醒（到期由 job 一次性通知责任人） */
    @PostMapping("/kb/cards/{id}/followup")
    @RequirePermission("kb:card:manage")
    public ApiResponse<Void> followup(@PathVariable Long id, @RequestBody Map<String, String> body) {
        cardService.followup(id, body.get("nextFollowupAt") == null ? null
                : LocalDateTime.parse(body.get("nextFollowupAt"),
                        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")), body.get("note"));
        return ApiResponse.ok();
    }

    /** 处理进度时间线（全链路字段） */
    @GetMapping("/kb/cards/{id}/logs")
    @RequirePermission("kb:card:manage")
    public ApiResponse<List<KbCardLog>> logs(@PathVariable Long id) {
        return ApiResponse.ok(cardService.logsOf(id));
    }

    /** 发起跨部门协同申请（落库 + 卡片日志 + 目标部门通知） */
    @PostMapping("/kb/cards/{id}/cooperations")
    @RequirePermission("kb:card:manage")
    public ApiResponse<KbCooperation> cooperate(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Long toDeptId = body.get("toDeptId") == null ? null : Long.valueOf(String.valueOf(body.get("toDeptId")));
        return ApiResponse.ok(coopService.cooperate(id, toDeptId,
                (String) body.get("requestType"), (String) body.get("message")));
    }

    /** 卡片的协同申请列表 */
    @GetMapping("/kb/cards/{id}/cooperations")
    @RequirePermission("kb:card:manage")
    public ApiResponse<List<KbCooperation>> cooperations(@PathVariable Long id) {
        return ApiResponse.ok(coopService.listByCard(id));
    }

    /** 受理/婉拒协同申请（CAS 幂等，回执通知发起人） */
    @PostMapping("/kb/cooperations/{id}/respond")
    @RequirePermission("kb:card:manage")
    public ApiResponse<Void> respond(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        coopService.respond(id, Boolean.TRUE.equals(body.get("accept")),
                (String) body.get("respondMessage"));
        return ApiResponse.ok();
    }
}
