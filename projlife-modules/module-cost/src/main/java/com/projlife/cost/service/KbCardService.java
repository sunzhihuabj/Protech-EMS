package com.projlife.cost.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import com.projlife.cost.entity.KbCard;
import com.projlife.cost.entity.KbCardLog;
import com.projlife.cost.entity.KbEscalation;
import com.projlife.cost.mapper.KbCardLogMapper;
import com.projlife.cost.mapper.KbCardMapper;
import com.projlife.cost.mapper.KbEscalationMapper;
import com.projlife.org.service.NotificationService;
import com.projlife.org.service.audit.Audited;
import com.projlife.org.service.code.CodeSequenceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 看板卡片（V4-05 M12：FR-KB-04/05/06/07）。
 * 五要素缺一不许上板；VAGUE 拦截；红灯卡点必填；红灯 3 天自动升级。
 * R45 新增：进度说明/调整闭环日/关联单据/跟进提醒四类责任人操作 + 升级时站内通知补发。
 */
@Service
public class KbCardService {

    /** VAGUE 词表（FR-KB-05）：无交付物表述拒绝 */
    private static final Pattern VAGUE = Pattern.compile("^(跟进|推进|持续|加强|关注|协调).*");

    private final KbCardMapper cardMapper;
    private final KbCardLogMapper logMapper;
    private final KbEscalationMapper escalationMapper;
    private final CodeSequenceService codeSequenceService;
    private final NotificationService notificationService;

    public KbCardService(KbCardMapper cardMapper, KbCardLogMapper logMapper,
                         KbEscalationMapper escalationMapper, CodeSequenceService codeSequenceService,
                         NotificationService notificationService) {
        this.cardMapper = cardMapper;
        this.logMapper = logMapper;
        this.escalationMapper = escalationMapper;
        this.codeSequenceService = codeSequenceService;
        this.notificationService = notificationService;
    }

    public PageResp<KbCard> page(PageReq pageReq, Long boardId, String status) {
        LambdaQueryWrapper<KbCard> wrapper = new LambdaQueryWrapper<KbCard>()
                .orderByDesc(KbCard::getId);
        if (boardId != null) {
            wrapper.eq(KbCard::getBoardId, boardId);
        }
        if (status != null && !status.isEmpty()) {
            wrapper.eq(KbCard::getStatus, status);
        }
        Page<KbCard> page = cardMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<KbCard> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    /** FR-KB-04 五要素校验 + FR-KB-05 VAGUE 拦截（UC-KB-01） */
    @Audited(module = "kb", action = "create_card", targetType = "kb_card", targetId = "{0.cardNo}")
    @Transactional
    public Long create(KbCard card) {
        if (card.getBoardId() == null || card.getTitle() == null || card.getTitle().isEmpty()
                || card.getOwnerId() == null || card.getPromiseDate() == null) {
            throw BizException.badRequest("五要素缺一不许上板（FR-KB-04）：事项/责任人/承诺日/状态/卡点说明");
        }
        if (VAGUE.matcher(card.getTitle().trim()).find() && card.getTitle().trim().length() <= 12) {
            throw BizException.of(com.projlife.common.exception.ErrorCode.PARAM_INVALID,
                    "表述模糊（VAGUE），请改写为含交付物的具体事项").with("blockCode", "SYS-KB-VAGUE");
        }
        card.setCardNo(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                "CARD:" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")),
                "CARD-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")) + "-", 3)));
        card.setStatus("TODO");
        // created_by 必须存工号（项目硬约束：按 created_by 找人一律走工号口径，SELF 范围过滤依赖此列）；
        // 原实现误存 realName（如"商务专员"），无法反查人员
        card.setCreatedBy(UserContextHolder.currentUserCode());
        cardMapper.insert(card);
        logTransition(card.getId(), "CREATE", "TODO", null);
        return card.getId();
    }

    /** FR-KB-06：红灯（BLOCKED）必填卡点说明（UC-KB-02） */
    @Audited(module = "kb", action = "block_card", targetType = "kb_card", targetId = "{0}")
    @Transactional
    public void block(Long cardId, String blockReason) {
        KbCard card = mustGet(cardId);
        if (blockReason == null || blockReason.trim().length() < 5) {
            throw BizException.of(com.projlife.common.exception.ErrorCode.BLOCKED, "红灯卡点说明必填（≥5 字，UC-KB-02）")
                    .with("blockCode", "SYS-KB-BLOCK-REASON");
        }
        String from = card.getStatus();
        // SEC-R26：定点条件更新——仅写目标列并带乐观锁版本（原整行 updateById 会以旧读快照覆盖并发变更）；
        // 卡片无"旧状态守卫"（任意状态可红灯），故以 id+version 为并发条件
        KbCard patch = new KbCard();
        patch.setStatus("BLOCKED");
        patch.setBlockReason(blockReason);
        patch.setVersion(card.getVersion());
        cardMapper.update(patch, new LambdaUpdateWrapper<KbCard>().eq(KbCard::getId, cardId));
        logTransition(cardId, from, "BLOCKED", blockReason);
    }

    /** FR-KB-07：红灯 3 天未解 → 自动升级上总板（UC-KB-03）；job 入口 */
    @Audited(module = "kb", action = "escalate_red_cards", targetType = "kb_card", targetId = "batch")
    @Transactional
    public int escalateRedCards() {
        List<KbCard> reds = cardMapper.selectList(new LambdaQueryWrapper<KbCard>()
                .eq(KbCard::getStatus, "BLOCKED")
                .lt(KbCard::getUpdatedAt, LocalDateTime.now().minusDays(3)));
        int count = 0;
        for (KbCard card : reds) {
            // SEC-R26：CAS 守卫（BLOCKED→ESCALATED 条件更新）——并发已处理/已解除红灯时行数=0，跳过不重复升级
            KbCard patch = new KbCard();
            patch.setStatus("ESCALATED");
            patch.setVersion(card.getVersion());
            int rows = cardMapper.update(patch, new LambdaUpdateWrapper<KbCard>()
                    .eq(KbCard::getId, card.getId())
                    .eq(KbCard::getStatus, "BLOCKED"));
            if (rows == 0) {
                continue;
            }
            logTransition(card.getId(), "BLOCKED", "ESCALATED", "红灯超 3 天自动升级上总板");
            KbEscalation escalation = new KbEscalation();
            escalation.setCardId(card.getId());
            escalation.setLevel("DAY3");
            escalation.setEscalatedAt(LocalDateTime.now());
            // R45：升级必须触达责任人——站内通知必达 + notified_ids 回写（V12 建列后首次真实写入）
            escalation.setNotifiedIds(card.getOwnerId() == null ? null : String.valueOf(card.getOwnerId()));
            escalationMapper.insert(escalation);
            notificationService.send(card.getOwnerId(), "KB", "红灯升级提醒",
                    "卡片【" + card.getTitle() + "】红灯滞留超 3 天，已自动升级上总板，请尽快过堂闭环",
                    "KB_CARD", String.valueOf(card.getId()), "INNER");
            count++;
        }
        return count;
    }

    /** FR-KB-10：三问过堂（卡在哪/谁解决/何时解决）→ DONE 闭环 */
    @Audited(module = "kb", action = "close_card", targetType = "kb_card", targetId = "{0}")
    @Transactional
    public void close(Long cardId, String solution) {
        KbCard card = mustGet(cardId);
        if (solution == null || solution.trim().length() < 5) {
            throw BizException.badRequest("三问过堂：卡在哪/谁解决/何时解决——未填写视为未闭环（UC-KB-06）");
        }
        String from = card.getStatus();
        // SEC-R26：定点条件更新——仅写目标列并带乐观锁版本（原整行 updateById 会以旧读快照覆盖并发变更）
        KbCard patch = new KbCard();
        patch.setStatus("DONE");
        patch.setBlockReason(solution);
        patch.setVersion(card.getVersion());
        cardMapper.update(patch, new LambdaUpdateWrapper<KbCard>().eq(KbCard::getId, cardId));
        logTransition(cardId, from, "DONE", solution);
    }

    /** FR-KB-13：补录率校验（补录 ÷ 新增 ≤ 5%） */
    public BigDecimal backfillRate() {
        long total = cardMapper.selectCount(new LambdaQueryWrapper<KbCard>());
        long backfill = cardMapper.selectCount(new LambdaQueryWrapper<KbCard>()
                .eq(KbCard::getIsBackfill, 1));
        if (total == 0) {
            return BigDecimal.ZERO;
        }
        return new BigDecimal(backfill * 100L / total);
    }

    // ---------- R45 红灯责任人操作（docs/KB-REDLIGHT-ROLES.md §五） ----------

    /** 更新进度说明：不改状态，追加流转日志（红灯详情"当前处理进度"的数据源之一） */
    @Audited(module = "kb", action = "progress_card", targetType = "kb_card", targetId = "{0}")
    @Transactional
    public void progress(Long cardId, String note) {
        KbCard card = mustGet(cardId);
        if (note == null || note.trim().length() < 2) {
            throw BizException.badRequest("进度说明至少 2 个字");
        }
        logAction(card.getId(), card.getStatus(), card.getStatus(), "PROGRESS", note.trim());
    }

    /** 调整预计闭环日（承诺日）：SEC-R26 定点条件更新 + REPLAN 日志留痕 */
    @Audited(module = "kb", action = "replan_card", targetType = "kb_card", targetId = "{0}")
    @Transactional
    public void replan(Long cardId, LocalDate promiseDate, String note) {
        KbCard card = mustGet(cardId);
        if (promiseDate == null) {
            throw BizException.badRequest("预计闭环日必填");
        }
        KbCard patch = new KbCard();
        patch.setPromiseDate(promiseDate);
        patch.setVersion(card.getVersion());
        cardMapper.update(patch, new LambdaUpdateWrapper<KbCard>().eq(KbCard::getId, cardId));
        logAction(cardId, card.getStatus(), card.getStatus(), "REPLAN",
                (note == null || note.isBlank() ? "" : note.trim() + " ") + "预计闭环调整为 " + promiseDate);
    }

    /** 关联业务单据（全链路字段"关联业务单据"，建卡后可补录） */
    @Audited(module = "kb", action = "link_card", targetType = "kb_card", targetId = "{0}")
    @Transactional
    public void link(Long cardId, String bizType, String bizNo) {
        mustGet(cardId);
        if (bizType == null || bizType.isBlank() || bizNo == null || bizNo.isBlank()) {
            throw BizException.badRequest("单据类型与编号必填");
        }
        KbCard patch = new KbCard();
        patch.setBizType(bizType.trim());
        patch.setBizNo(bizNo.trim());
        patch.setVersion(mustGet(cardId).getVersion());
        cardMapper.update(patch, new LambdaUpdateWrapper<KbCard>().eq(KbCard::getId, cardId));
        logAction(cardId, "LINK", "LINK", "LINK", "关联单据 " + bizType.trim() + " " + bizNo.trim());
    }

    /** 设置跟进提醒（到期由 job 扫描向责任人发一次性站内通知后清空） */
    @Audited(module = "kb", action = "followup_card", targetType = "kb_card", targetId = "{0}")
    @Transactional
    public void followup(Long cardId, LocalDateTime nextFollowupAt, String note) {
        KbCard card = mustGet(cardId);
        if (nextFollowupAt == null || nextFollowupAt.isBefore(LocalDateTime.now())) {
            throw BizException.badRequest("跟进提醒时间必须晚于当前时间");
        }
        KbCard patch = new KbCard();
        patch.setNextFollowupAt(nextFollowupAt);
        patch.setVersion(card.getVersion());
        cardMapper.update(patch, new LambdaUpdateWrapper<KbCard>().eq(KbCard::getId, cardId));
        logAction(cardId, card.getStatus(), card.getStatus(), "FOLLOWUP",
                "跟进提醒定于 " + nextFollowupAt + (note == null || note.isBlank() ? "" : " · " + note.trim()));
    }

    /** 卡片流转日志（红灯详情处理进度时间线） */
    public List<KbCardLog> logsOf(Long cardId) {
        mustGet(cardId);
        return logMapper.selectList(new LambdaQueryWrapper<KbCardLog>()
                .eq(KbCardLog::getCardId, cardId)
                .orderByDesc(KbCardLog::getId));
    }

    /**
     * 跟进提醒扫描（R45，job 入口 /api/internal/jobs/kb/followup-remind）：
     * 到期红灯（next_followup_at ≤ now）向责任人发一次性站内通知，写 FOLLOWUP_NOTIFIED 日志并清空提醒时间。
     */
    @Audited(module = "kb", action = "followup_remind_scan", targetType = "kb_card", targetId = "batch")
    @Transactional
    public int followupRemindScan() {
        List<KbCard> due = cardMapper.selectList(new LambdaQueryWrapper<KbCard>()
                .in(KbCard::getStatus, "BLOCKED", "ESCALATED")
                .isNotNull(KbCard::getNextFollowupAt)
                .le(KbCard::getNextFollowupAt, LocalDateTime.now()));
        int count = 0;
        for (KbCard card : due) {
            // CAS 守卫：并发清零时行数=0 跳过，避免重复通知；
            // 清空列必须走 wrapper 显式 set（update(entity) 的空值字段会被 NOT_NULL 策略跳过）
            int rows = cardMapper.update(null, new LambdaUpdateWrapper<KbCard>()
                    .eq(KbCard::getId, card.getId())
                    .eq(KbCard::getNextFollowupAt, card.getNextFollowupAt())
                    .set(KbCard::getNextFollowupAt, null));
            if (rows == 0) {
                continue;
            }
            logAction(card.getId(), card.getStatus(), card.getStatus(), "FOLLOWUP_NOTIFIED",
                    "跟进提醒已发送（原定 " + card.getNextFollowupAt() + "）");
            notificationService.send(card.getOwnerId(), "KB", "红灯跟进提醒",
                    "卡片【" + card.getTitle() + "】到了你设定的跟进时间，请更新处理进度或闭环",
                    "KB_CARD", String.valueOf(card.getId()), "INNER");
            count++;
        }
        return count;
    }

    private void logTransition(Long cardId, String from, String to, String remark) {
        logAction(cardId, from, to, to, remark);
    }

    /** 流转日志通用写入：from/to + 显式动作（PROGRESS/REPLAN/LINK/FOLLOWUP/COOPERATE 等） */
    private void logAction(Long cardId, String from, String to, String action, String remark) {
        KbCardLog logRow = new KbCardLog();
        logRow.setCardId(cardId);
        logRow.setFromStatus(from);
        logRow.setToStatus(to);
        logRow.setAction(action);
        logRow.setRemark(remark);
        logRow.setOperatorId(UserContextHolder.currentUserId() == null ? 0L : UserContextHolder.currentUserId());
        logMapper.insert(logRow);
    }

    private KbCard mustGet(Long id) {
        KbCard card = cardMapper.selectById(id);
        if (card == null) {
            throw BizException.notFound("卡片不存在");
        }
        return card;
    }
}
