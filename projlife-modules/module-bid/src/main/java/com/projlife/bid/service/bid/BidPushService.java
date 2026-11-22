package com.projlife.bid.service.bid;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.projlife.bid.entity.BidFeedback;
import com.projlife.bid.entity.BidMatch;
import com.projlife.bid.entity.BidNotice;
import com.projlife.bid.entity.BidPush;
import com.projlife.bid.entity.BidSubscribe;
import com.projlife.bid.mapper.BidFeedbackMapper;
import com.projlife.bid.mapper.BidMatchMapper;
import com.projlife.bid.mapper.BidNoticeMapper;
import com.projlife.bid.mapper.BidPushMapper;
import com.projlife.bid.mapper.BidSubscribeMapper;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import com.projlife.crm.api.CrmApi;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 招标分发转化域（C3 拆分）：一键转商机（FR-BID-12，SEC-R26 CAS 守卫防并发双建商机）/
 * 订阅推送（FR-BID-10/11，每用户一条订阅 + UK 幂等推送）/反馈回训（FR-BID-13/14，校准打分 is_correct）。
 * 依赖基础层 {@link BidScoreService}（公告读取 mustGetNotice、打分结果 scoreOf），分层无环。
 * 审计/权限注解统一保留在外观类 com.projlife.bid.service.BidService。
 * 说明：splitCsv/nvl 为本域与打分域各自所需的工具（分别被 scoreWithActiveRule 与 matchSubscribe 使用，
 * 跨上/下两层无法经单向下层复用），按原方法体逐行保留副本，各域自包含。
 */
@Service
public class BidPushService {

    private final BidSubscribeMapper subscribeMapper;
    private final BidPushMapper pushMapper;
    private final BidFeedbackMapper feedbackMapper;
    private final BidMatchMapper matchMapper;
    private final BidNoticeMapper noticeMapper;
    private final CrmApi crmApi;
    private final BidScoreService scoreService;

    public BidPushService(BidSubscribeMapper subscribeMapper, BidPushMapper pushMapper,
                          BidFeedbackMapper feedbackMapper, BidMatchMapper matchMapper,
                          BidNoticeMapper noticeMapper, CrmApi crmApi, BidScoreService scoreService) {
        this.subscribeMapper = subscribeMapper;
        this.pushMapper = pushMapper;
        this.feedbackMapper = feedbackMapper;
        this.matchMapper = matchMapper;
        this.noticeMapper = noticeMapper;
        this.crmApi = crmApi;
        this.scoreService = scoreService;
    }

    // ---------- 一键转商机（FR-BID-12） ----------

    /** 预填 + source_type=BID 写回 + 公告置 CONVERTED；业主未归并时阻断引导 */
    @Transactional
    public Map<String, Object> convert(Long noticeId) {
        BidNotice notice = scoreService.mustGetNotice(noticeId);
        // SEC-R26：CAS 守卫（ACTIVE→CONVERTED 条件更新）——并发双转只创建一个商机，CAS 先于 crmApi 落位
        int rows = noticeMapper.update(null, new LambdaUpdateWrapper<BidNotice>()
                .eq(BidNotice::getId, noticeId)
                .eq(BidNotice::getStatus, "ACTIVE")
                .set(BidNotice::getStatus, "CONVERTED"));
        if (rows == 0) {
            BidNotice current = noticeMapper.selectById(noticeId);
            throw BizException.of(ErrorCode.PARAM_INVALID, "公告状态 "
                    + (current == null ? notice.getStatus() : current.getStatus()) + " 不可转商机");
        }
        if (notice.getOwnerId() == null) {
            throw BizException.blocked("BID-OWNER-UNMERGED",
                    "业主未归并到主体库，请先在客户主体完成归并后再转商机（FR-BID-12）", null);
        }
        String oppName = notice.getProjectName() == null ? notice.getTitle() : notice.getProjectName();
        Long oppId = crmApi.createOpportunityFromBid(oppName, notice.getOwnerId(),
                notice.getBudgetAmount(), notice.getSummary() == null ? notice.getTitle() : notice.getSummary(),
                notice.getId());
        Map<String, Object> result = new HashMap<>();
        result.put("opportunityId", oppId);
        result.put("noticeId", notice.getId());
        result.put("sourceType", "BID");
        return result;
    }

    // ---------- 订阅 / 推送（FR-BID-10/11） ----------

    @Transactional
    public BidSubscribe saveSubscribe(BidSubscribe subscribe) {
        // R32 P2（安全 B-6）：订阅是本人操作——强制当前用户，忽略请求体 userId（防替他人覆写订阅规则）
        subscribe.setUserId(UserContextHolderUserId());
        BidSubscribe existing = subscribeMapper.selectOne(new LambdaQueryWrapper<BidSubscribe>()
                .eq(BidSubscribe::getUserId, subscribe.getUserId()).last("LIMIT 1"));
        if (existing != null) {
            subscribe.setId(existing.getId());
            subscribeMapper.updateById(subscribe);
        } else {
            try {
                subscribeMapper.insert(subscribe);
            } catch (org.springframework.dao.DuplicateKeyException ex) {
                // SEC-R27：并发首订撞 uniq_bid_sub_user——回查改更新（每用户一条语义不变）
                BidSubscribe winner = subscribeMapper.selectOne(new LambdaQueryWrapper<BidSubscribe>()
                        .eq(BidSubscribe::getUserId, subscribe.getUserId()).last("LIMIT 1"));
                subscribe.setId(winner.getId());
                subscribeMapper.updateById(subscribe);
            }
        }
        return subscribe;
    }

    /** SPRINT-UID-R15：当前用户订阅规则（每用户一条，saveSubscribe 同键覆盖）——补 BidRule 页数据源 */
    public BidSubscribe mySubscribe() {
        return subscribeMapper.selectOne(new LambdaQueryWrapper<BidSubscribe>()
                .eq(BidSubscribe::getUserId, UserContextHolderUserId()).last("LIMIT 1"));
    }

    /** 推送给匹配订阅条件的用户（INNER 站内演示；DINGTALK 随生产批次） */
    @Transactional
    public Map<String, Object> push(Long noticeId) {
        BidNotice notice = scoreService.mustGetNotice(noticeId);
        List<BidSubscribe> subs = subscribeMapper.selectList(new LambdaQueryWrapper<BidSubscribe>()
                .eq(BidSubscribe::getDeleted, 0));
        int sent = 0;
        List<Long> receivers = new ArrayList<>();
        for (BidSubscribe sub : subs) {
            if (matchSubscribe(sub, notice)) {
                BidPush push = new BidPush();
                push.setNoticeId(noticeId);
                push.setReceiverId(sub.getUserId());
                push.setChannel("INNER");
                push.setSendStatus("SENT");
                push.setSentAt(LocalDateTime.now());
                try {
                    pushMapper.insert(push);
                    sent++;
                    receivers.add(sub.getUserId());
                } catch (org.springframework.dao.DuplicateKeyException ignore) {
                    // 已推送过（UK notice+receiver+channel），幂等跳过
                }
            }
        }
        Map<String, Object> result = new HashMap<>();
        result.put("noticeId", noticeId);
        result.put("sent", sent);
        result.put("receivers", receivers);
        return result;
    }

    private boolean matchSubscribe(BidSubscribe sub, BidNotice notice) {
        if (sub.getKeywords() != null) {
            String text = nvl(notice.getTitle()) + " " + nvl(notice.getProjectName());
            boolean hit = false;
            for (String kw : splitCsv(sub.getKeywords())) {
                if (!kw.isEmpty() && text.contains(kw)) {
                    hit = true;
                }
            }
            if (!hit) {
                return false;
            }
        }
        if (sub.getRegions() != null && notice.getRegion() != null
                && !splitCsv(sub.getRegions()).contains(notice.getRegion())) {
            return false;
        }
        if (sub.getAmountMin() != null
                && (notice.getBudgetAmount() == null
                || notice.getBudgetAmount().compareTo(sub.getAmountMin()) < 0)) {
            return false;
        }
        return true;
    }

    // ---------- 反馈回训（FR-BID-13/14） ----------

    @Transactional
    public Long feedback(BidFeedback feedback) {
        if (feedback.getNoticeId() == null || feedback.getFeedbackType() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "公告与反馈类型必填");
        }
        scoreService.mustGetNotice(feedback.getNoticeId());
        if (!feedback.getFeedbackType().matches("EFFECTIVE|IRRELEVANT|BID_RESULT")) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "反馈类型必须为 EFFECTIVE/IRRELEVANT/BID_RESULT");
        }
        if (feedback.getOperatorId() == null) {
            feedback.setOperatorId(UserContextHolderUserId());
        }
        feedbackMapper.insert(feedback);
        // 回训：EFFECTIVE/IRRELEVANT 校准打分 is_correct
        BidMatch match = scoreService.scoreOf(feedback.getNoticeId());
        if (match != null) {
            match.setIsCorrect("IRRELEVANT".equals(feedback.getFeedbackType()) ? 0 : 1);
            matchMapper.updateById(match);
        }
        return feedback.getId();
    }

    // ---------- 内部 ----------

    private Long UserContextHolderUserId() {
        return com.projlife.common.context.UserContextHolder.currentUserId();
    }

    private List<String> splitCsv(String json) {
        List<String> list = new ArrayList<>();
        for (String s : json.replace("[", "").replace("]", "").replace("\"", "").split(",")) {
            if (!s.trim().isEmpty()) {
                list.add(s.trim());
            }
        }
        return list;
    }

    private String nvl(String value) {
        return value == null ? "" : value;
    }
}
