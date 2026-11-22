package com.projlife.bid.service;

import com.projlife.bid.entity.BidFeedback;
import com.projlife.bid.entity.BidMatch;
import com.projlife.bid.entity.BidNotice;
import com.projlife.bid.entity.BidSource;
import com.projlife.bid.entity.BidSubscribe;
import com.projlife.bid.service.bid.BidCollectService;
import com.projlife.bid.service.bid.BidPushService;
import com.projlife.bid.service.bid.BidScoreService;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.security.auth.RequirePermission;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 招标情报外观服务（C3 拆分）：对外契约零变化，内部委托三个子域（com.projlife.bid.service.bid 包）。
 * <ul>
 *   <li>{@link BidScoreService} 打分分级域：FR-BID-09 100 分制打分与分级/BidMatch 持久化（SEC-R27）/公告与打分结果
 *       读取（基础层：仅依赖 mapper，最独立只读计算域优先抽出）</li>
 *   <li>{@link BidCollectService} 采集登记域：FR-BID-01 数据源管理/FR-BID-06 抓取入库四层去重（SEC-R27 幂等短路）/查询</li>
 *   <li>{@link BidPushService} 分发转化域：FR-BID-12 一键转商机（SEC-R26 CAS）/FR-BID-10/11 订阅推送/FR-BID-13/14 反馈回训</li>
 * </ul>
 * 依赖分层无环：Score（基础层）← Collect ← Push（采集入库即打分、反馈回训读打分结果、推送按公告匹配，
 * 均向下依赖，无上溯边）。
 * @RequirePermission 统一保留在本外观层（权限切面 PermissionAspect 基于 Spring 代理 @Before）：
 * 仅 Controller/Agent 外部调用触发一次校验；子域之间互调（如 ingest→scoreWithActiveRule、feedback→scoreOf）
 * 不产生重复权限校验，与拆分前"类内自调用绕过代理"的行为逐一对齐，权限校验行为零变化。
 * @Transactional 外观与子域双层 REQUIRED join，单一物理事务。
 * FR-BID-01 数据源四类 A_OWNER/B_OEM/C_PORTAL/D_MANUAL；FR-BID-06 四层去重；
 * FR-BID-09 100 分制（25/25/15/15/10/10）；FR-BID-12 转商机 source_type=BID 写回。
 */
@Service
public class BidService {

    private final BidCollectService collectService;
    private final BidScoreService scoreService;
    private final BidPushService pushService;

    public BidService(BidCollectService collectService, BidScoreService scoreService, BidPushService pushService) {
        this.collectService = collectService;
        this.scoreService = scoreService;
        this.pushService = pushService;
    }

    // ---------- 数据源（FR-BID-01） ----------

    @RequirePermission("bid:source:manage")
    @Transactional
    public BidSource createSource(BidSource source) {
        return collectService.createSource(source);
    }

    /** 启用前必须 robots 检查留痕（FR-BID-02 合规）；禁抓站点不得启用 */
    @RequirePermission("bid:source:manage")
    @Transactional
    public BidSource reviewSource(Long id, String status, Long robotsStatusCode) {
        return collectService.reviewSource(id, status, robotsStatusCode);
    }

    // ---------- 抓取入库 + 四层去重（FR-BID-06） ----------

    /**
     * 入库：写原文 + 归一 URL + content_hash 去重 + 跨源合并/变更关联，返回公告与去重结果。
     * 层1 URL 归一去重；层2 content_hash UK；层3 跨源同业主同项目合并（EXACT_MERGED）；
     * 层4 变更/补遗 parent_id 关联（SUPERSEDED 原公告）。
     */
    @RequirePermission("bid:notice:view")
    @Transactional
    public Map<String, Object> ingest(Long sourceId, String url, String title, String content,
                                      String projectName, String lotNo, BigDecimal budgetAmount,
                                      LocalDateTime deadlineAt, String region, Long ownerId,
                                      String changeType) {
        return collectService.ingest(sourceId, url, title, content, projectName, lotNo, budgetAmount,
                deadlineAt, region, ownerId, changeType);
    }

    // ---------- 打分与分级（FR-BID-09） ----------

    /** 100 分制：关键词 25/区域 25/金额 15/截止期 15/业主 10/机型 10；≥70 HIGH/50-69 MEDIUM/<50 ARCHIVED */
    @RequirePermission("bid:notice:view")
    @Transactional
    public BidMatch score(Long noticeId) {
        return scoreService.score(noticeId);
    }

    // ---------- 一键转商机（FR-BID-12） ----------

    /** 预填 + source_type=BID 写回 + 公告置 CONVERTED；业主未归并时阻断引导 */
    @RequirePermission("bid:notice:view")
    @Transactional
    public Map<String, Object> convert(Long noticeId) {
        return pushService.convert(noticeId);
    }

    // ---------- 订阅 / 推送（FR-BID-10/11） ----------

    @RequirePermission("bid:push:subscribe")
    @Transactional
    public BidSubscribe saveSubscribe(BidSubscribe subscribe) {
        return pushService.saveSubscribe(subscribe);
    }

    /** SPRINT-UID-R15：当前用户订阅规则（每用户一条，saveSubscribe 同键覆盖）——补 BidRule 页数据源 */
    @RequirePermission("bid:push:subscribe")
    public BidSubscribe mySubscribe() {
        return pushService.mySubscribe();
    }

    /** 推送给匹配订阅条件的用户（INNER 站内演示；DINGTALK 随生产批次） */
    @RequirePermission("bid:notice:view")
    @Transactional
    public Map<String, Object> push(Long noticeId) {
        return pushService.push(noticeId);
    }

    // ---------- 反馈回训（FR-BID-13/14） ----------

    @RequirePermission("bid:notice:manual")
    @Transactional
    public Long feedback(BidFeedback feedback) {
        return pushService.feedback(feedback);
    }

    // ---------- 查询 ----------

    public PageResp<BidSource> sources(PageReq pageReq, String status) {
        return collectService.sources(pageReq, status);
    }

    public PageResp<BidNotice> notices(PageReq pageReq, String status, String level) {
        return collectService.notices(pageReq, status, level);
    }

    public BidNotice noticeDetail(Long id) {
        return collectService.noticeDetail(id);
    }

    public BidMatch matchOf(Long noticeId) {
        return scoreService.matchOf(noticeId);
    }
}
