package com.projlife.bid.service.bid;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.projlife.bid.entity.BidMatch;
import com.projlife.bid.entity.BidNotice;
import com.projlife.bid.entity.BidRule;
import com.projlife.bid.mapper.BidMatchMapper;
import com.projlife.bid.mapper.BidNoticeMapper;
import com.projlife.bid.mapper.BidRuleMapper;
import com.projlife.common.exception.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 招标打分分级域（C3 拆分基础层）：FR-BID-09 100 分制（25/25/15/15/10/10）打分与分级、
 * BidMatch 结果持久化（SEC-R27 查后插/upsert 收敛）、公告与打分结果读取（mustGetNotice/scoreOf 供上层域复用）。
 * 最独立只读计算域（仅依赖 mapper，无服务级下游），优先抽出为基础层；
 * 采集登记域 ingest 入库即打分、分发转化域 feedback 回训读打分结果，均向下依赖本域，分层无环。
 * 审计/权限注解（@Audited/@RequirePermission）统一保留在外观类 com.projlife.bid.service.BidService
 * （切面基于 Spring 代理：仅外部调用触发一次，内部委托不重复触发，与拆分前"类内自调用绕过代理"行为逐一对齐）。
 */
@Service
public class BidScoreService {

    private final BidRuleMapper ruleMapper;
    private final BidMatchMapper matchMapper;
    private final BidNoticeMapper noticeMapper;

    public BidScoreService(BidRuleMapper ruleMapper, BidMatchMapper matchMapper, BidNoticeMapper noticeMapper) {
        this.ruleMapper = ruleMapper;
        this.matchMapper = matchMapper;
        this.noticeMapper = noticeMapper;
    }

    /** 100 分制：关键词 25/区域 25/金额 15/截止期 15/业主 10/机型 10；≥70 HIGH/50-69 MEDIUM/<50 ARCHIVED */
    @Transactional
    public BidMatch score(Long noticeId) {
        BidNotice notice = mustGetNotice(noticeId);
        return scoreWithActiveRule(notice);
    }

    // ---------- 打分与分级（FR-BID-09） ----------

    BidMatch scoreWithActiveRule(BidNotice notice) {
        BidRule rule = ruleMapper.selectOne(new LambdaQueryWrapper<BidRule>()
                .eq(BidRule::getStatus, "ACTIVE").last("LIMIT 1"));
        String ruleVersion = rule == null ? "V1.0" : rule.getRuleVersion();
        List<String> positive = rule == null || rule.getKeywordPositive() == null
                ? defaultKeywords() : splitCsv(rule.getKeywordPositive());
        List<String> negative = rule == null || rule.getKeywordNegative() == null
                ? new ArrayList<String>() : splitCsv(rule.getKeywordNegative());
        List<String> regions = rule == null || rule.getRegionList() == null
                ? new ArrayList<String>() : splitCsv(rule.getRegionList());
        BigDecimal amountMin = rule == null ? null : rule.getAmountMin();
        BigDecimal amountMax = rule == null ? null : rule.getAmountMax();

        Map<String, Object> breakdown = new HashMap<>();
        String text = nvl(notice.getTitle()) + " " + nvl(notice.getProjectName())
                + " " + nvl(notice.getSummary());

        // 关键词 25：命中正向每个 +12.5（封顶 25），命中负向直接 0（BigDecimal，编码规范禁 double 金额/分值）
        BigDecimal keyword = BigDecimal.ZERO;
        boolean negHit = false;
        for (String kw : negative) {
            if (!kw.isEmpty() && text.contains(kw)) {
                negHit = true;
            }
        }
        if (!negHit) {
            for (String kw : positive) {
                if (!kw.isEmpty() && text.contains(kw)) {
                    keyword = keyword.add(new BigDecimal("12.5"));
                }
            }
        }
        keyword = keyword.min(new BigDecimal(25));
        breakdown.put("keyword", keyword);

        // 区域 25：命中白名单 25，白名单为空视为不限 15
        BigDecimal region = regions.isEmpty() ? new BigDecimal(15)
                : (notice.getRegion() != null && regions.contains(notice.getRegion())
                ? new BigDecimal(25) : BigDecimal.ZERO);
        breakdown.put("region", region);

        // 金额 15：在区间内 15，区间为空 10，区间外 0
        BigDecimal amount = new BigDecimal(10);
        if (amountMin != null || amountMax != null) {
            amount = BigDecimal.ZERO;
            BigDecimal budget = notice.getBudgetAmount();
            if (budget != null
                    && (amountMin == null || budget.compareTo(amountMin) >= 0)
                    && (amountMax == null || budget.compareTo(amountMax) <= 0)) {
                amount = new BigDecimal(15);
            }
        }
        breakdown.put("amount", amount);

        // 截止期 15：距截止 ≥14 天 15 / ≥7 天 10 / 其余 5 / 无截止 0
        BigDecimal deadline = BigDecimal.ZERO;
        if (notice.getDeadlineAt() != null) {
            long days = java.time.Duration.between(LocalDateTime.now(),
                    notice.getDeadlineAt()).toDays();
            deadline = days >= 14 ? new BigDecimal(15) : days >= 7 ? new BigDecimal(10) : new BigDecimal(5);
        }
        breakdown.put("deadline", deadline);

        // 业主 10：已归并到主体库 10
        BigDecimal owner = notice.getOwnerId() != null ? new BigDecimal(10) : BigDecimal.ZERO;
        breakdown.put("owner", owner);

        // 机型 10：标题含机型需求关键字（演示模板解析）
        BigDecimal turbine = text.contains("风机") || text.contains("机组") || text.contains("塔筒")
                ? new BigDecimal(10) : BigDecimal.ZERO;
        breakdown.put("turbine", turbine);

        BigDecimal total = keyword.add(region).add(amount).add(deadline).add(owner).add(turbine);
        BigDecimal score = total.setScale(2, RoundingMode.HALF_UP);
        String level = score.compareTo(new BigDecimal(70)) >= 0 ? "HIGH"
                : score.compareTo(new BigDecimal(50)) >= 0 ? "MEDIUM" : "ARCHIVED";

        // JSON 列要求合法 JSON（HashMap.toString 不是 JSON，MySQL 会拒收）
        String breakdownJson;
        try {
            breakdownJson = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(breakdown);
        } catch (Exception e) {
            throw new IllegalStateException("breakdown 序列化失败", e);
        }
        // SEC-R27：查后插/upsert 收敛——先条件更新（uniq_bid_match notice_id+rule_version），无行再插入，
        // 并发撞键回查更新（insert-first 竞态窗口消除）
        int updated = matchMapper.update(null, new LambdaUpdateWrapper<BidMatch>()
                .eq(BidMatch::getNoticeId, notice.getId())
                .eq(BidMatch::getRuleVersion, ruleVersion)
                .set(BidMatch::getScore, score)
                .set(BidMatch::getLevel, level)
                .set(BidMatch::getBreakdown, breakdownJson));
        if (updated > 0) {
            return matchMapper.selectOne(new LambdaQueryWrapper<BidMatch>()
                    .eq(BidMatch::getNoticeId, notice.getId())
                    .eq(BidMatch::getRuleVersion, ruleVersion).last("LIMIT 1"));
        }
        BidMatch existing = new BidMatch();
        existing.setNoticeId(notice.getId());
        existing.setRuleVersion(ruleVersion);
        existing.setScore(score);
        existing.setLevel(level);
        existing.setBreakdown(breakdownJson);
        try {
            matchMapper.insert(existing);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            existing = matchMapper.selectOne(new LambdaQueryWrapper<BidMatch>()
                    .eq(BidMatch::getNoticeId, notice.getId())
                    .eq(BidMatch::getRuleVersion, ruleVersion).last("LIMIT 1"));
            existing.setScore(score);
            existing.setLevel(level);
            existing.setBreakdown(breakdownJson);
            matchMapper.updateById(existing);
        }
        return existing;
    }

    // ---------- 内部（供上层域复用：采集域 ingest/noticeDetail、分发域 push/convert/feedback） ----------

    /** 打分结果查询（最近一条）：外观 matchOf 与采集域 ingest、分发域 feedback 复用 */
    BidMatch scoreOf(Long noticeId) {
        return matchMapper.selectOne(new LambdaQueryWrapper<BidMatch>()
                .eq(BidMatch::getNoticeId, noticeId).last("LIMIT 1"));
    }

    /** 公告存在性读取：分发域 push/convert/feedback 与采集域 noticeDetail 复用 */
    BidNotice mustGetNotice(Long id) {
        BidNotice notice = noticeMapper.selectById(id);
        if (notice == null) {
            throw BizException.notFound("公告不存在: " + id);
        }
        return notice;
    }

    public BidMatch matchOf(Long noticeId) {
        return scoreOf(noticeId);
    }

    private List<String> defaultKeywords() {
        List<String> kws = new ArrayList<>();
        kws.add("风电");
        kws.add("风机");
        kws.add("塔筒");
        kws.add("风电场");
        return kws;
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
