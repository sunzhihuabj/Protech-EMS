package com.projlife.cost.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.cost.entity.KbCard;
import com.projlife.cost.entity.KbCardLog;
import com.projlife.cost.entity.KbCooperation;
import com.projlife.cost.mapper.KbCardLogMapper;
import com.projlife.cost.mapper.KbCardMapper;
import com.projlife.cost.mapper.KbCooperationMapper;
import com.projlife.org.entity.SysDepartment;
import com.projlife.org.entity.SysUser;
import com.projlife.org.mapper.SysDepartmentMapper;
import com.projlife.org.mapper.SysUserMapper;
import com.projlife.org.service.NotificationService;
import com.projlife.org.service.audit.Audited;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 跨部门协同申请（R45，docs/KB-REDLIGHT-ROLES.md §五）。
 * 发起：红灯卡上向目标部门发起（SUPPORT/RESOURCE/DECISION），目标部门 ACTIVE 用户全员收站内通知；
 * 受理：任一持 kb:card:manage 者代表部门受理/婉拒（CAS 幂等，重复处理阻断），回执通知发起人。
 */
@Service
public class KbCooperationService {

    private static final Set<String> REQUEST_TYPES = Set.of("SUPPORT", "RESOURCE", "DECISION");

    private final KbCooperationMapper coopMapper;
    private final KbCardMapper cardMapper;
    private final KbCardLogMapper logMapper;
    private final SysUserMapper userMapper;
    private final SysDepartmentMapper deptMapper;
    private final NotificationService notificationService;

    public KbCooperationService(KbCooperationMapper coopMapper, KbCardMapper cardMapper,
                                KbCardLogMapper logMapper, SysUserMapper userMapper,
                                SysDepartmentMapper deptMapper, NotificationService notificationService) {
        this.coopMapper = coopMapper;
        this.cardMapper = cardMapper;
        this.logMapper = logMapper;
        this.userMapper = userMapper;
        this.deptMapper = deptMapper;
        this.notificationService = notificationService;
    }

    /** 发起协同申请（PENDING 落库 + 卡片日志留痕 + 目标部门通知） */
    @Audited(module = "kb", action = "create_cooperation", targetType = "kb_card", targetId = "{0}")
    @Transactional
    public KbCooperation cooperate(Long cardId, Long toDeptId, String requestType, String message) {
        KbCard card = cardMapper.selectById(cardId);
        if (card == null || card.getDeleted() != null && card.getDeleted() == 1) {
            throw BizException.notFound("卡片不存在");
        }
        if (!"BLOCKED".equals(card.getStatus()) && !"ESCALATED".equals(card.getStatus())) {
            throw BizException.badRequest("跨部门协同仅对红灯/升级卡发起（当前状态 " + card.getStatus() + "）");
        }
        if (toDeptId == null) {
            throw BizException.badRequest("目标部门必填");
        }
        if (requestType == null || !REQUEST_TYPES.contains(requestType)) {
            throw BizException.badRequest("协同类型须为 SUPPORT/RESOURCE/DECISION");
        }
        if (message == null || message.trim().length() < 5) {
            throw BizException.badRequest("申请说明至少 5 个字");
        }
        Long fromDeptId = UserContextHolder.get() == null ? null : UserContextHolder.get().getDeptId();
        if (fromDeptId == null) {
            throw BizException.badRequest("当前账号无部门归属，不能发起跨部门协同");
        }
        if (fromDeptId.equals(toDeptId)) {
            throw BizException.badRequest("目标部门不能是本部门");
        }
        KbCooperation coop = new KbCooperation();
        coop.setCardId(cardId);
        coop.setFromDeptId(fromDeptId);
        coop.setToDeptId(toDeptId);
        coop.setRequestType(requestType);
        coop.setMessage(message.trim());
        coop.setStatus("PENDING");
        // 存工号：受理回执走 sendToUserCode(工号)（存 realName 时回执会因工号不存在被静默跳过）
        coop.setCreatedBy(UserContextHolder.currentUserCode());
        coopMapper.insert(coop);

        logCard(cardId, card.getStatus(), "COOPERATE",
                "向「" + deptName(toDeptId) + "」发起" + labelOfType(requestType) + "申请：" + message.trim());
        notifyDept(toDeptId, card, "跨部门协同申请",
                "「" + deptName(fromDeptId) + "」就卡片【" + card.getTitle() + "】发起" + labelOfType(requestType)
                        + "申请：" + message.trim());
        return coop;
    }

    /** 受理/婉拒（CAS 幂等：仅 PENDING 可处理；回执通知发起人） */
    @Audited(module = "kb", action = "respond_cooperation", targetType = "kb_cooperation", targetId = "{0}")
    @Transactional
    public void respond(Long coopId, boolean accept, String respondMessage) {
        KbCooperation coop = coopMapper.selectById(coopId);
        if (coop == null) {
            throw BizException.notFound("协同申请不存在");
        }
        if (!"PENDING".equals(coop.getStatus())) {
            throw BizException.badRequest("该协同申请已处理（当前 " + coop.getStatus() + "），不可重复受理");
        }
        KbCooperation patch = new KbCooperation();
        patch.setStatus(accept ? "ACCEPTED" : "REJECTED");
        patch.setRespondMessage(respondMessage == null ? "" : respondMessage.trim());
        patch.setRespondedBy(UserContextHolder.currentUserId());
        patch.setRespondedAt(LocalDateTime.now());
        int rows = coopMapper.update(patch, new LambdaUpdateWrapper<KbCooperation>()
                .eq(KbCooperation::getId, coopId)
                .eq(KbCooperation::getStatus, "PENDING"));
        if (rows == 0) {
            throw BizException.badRequest("协同申请已被他人处理，请刷新后查看");
        }
        KbCard card = cardMapper.selectById(coop.getCardId());
        String title = card == null ? "#" + coop.getCardId() : card.getTitle();
        logCard(coop.getCardId(), card == null ? "UNKNOWN" : card.getStatus(),
                accept ? "COOP_ACCEPT" : "COOP_REJECT",
                "协同申请 #" + coopId + " " + (accept ? "已受理" : "已婉拒")
                        + (patch.getRespondMessage().isEmpty() ? "" : "：" + patch.getRespondMessage()));
        notificationService.sendToUserCode(coop.getCreatedBy(), "KB",
                "协同申请" + (accept ? "已受理" : "已婉拒"),
                "您就卡片【" + title + "】发起的协同申请 #" + coopId + " " + (accept ? "已受理" : "已婉拒")
                        + (patch.getRespondMessage().isEmpty() ? "" : "：" + patch.getRespondMessage()),
                "KB_CARD", String.valueOf(coop.getCardId()), "INNER");
    }

    /** 卡片的协同申请列表（红灯详情"跨部门协同"区） */
    public List<KbCooperation> listByCard(Long cardId) {
        return coopMapper.selectList(new LambdaQueryWrapper<KbCooperation>()
                .eq(KbCooperation::getCardId, cardId)
                .orderByDesc(KbCooperation::getId));
    }

    /** 部门名解析（通知/日志文案用；查无此部门时降级 #id 备案） */
    private String deptName(Long deptId) {
        if (deptId == null) {
            return "未知部门";
        }
        SysDepartment dept = deptMapper.selectById(deptId);
        return dept == null || dept.getDeptName() == null ? ("#" + deptId) : dept.getDeptName();
    }

    private void notifyDept(Long deptId, KbCard card, String title, String content) {        List<SysUser> users = userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getDeptId, deptId)
                .eq(SysUser::getStatus, "ACTIVE")
                .eq(SysUser::getDeleted, 0));
        for (SysUser user : users) {
            notificationService.send(user.getId(), "KB", title, content,
                    "KB_CARD", String.valueOf(card.getId()), "INNER");
        }
    }

    private void logCard(Long cardId, String status, String action, String remark) {
        KbCardLog row = new KbCardLog();
        row.setCardId(cardId);
        row.setFromStatus(status);
        row.setToStatus(status);
        row.setAction(action);
        row.setRemark(remark);
        row.setOperatorId(UserContextHolder.currentUserId() == null ? 0L : UserContextHolder.currentUserId());
        logMapper.insert(row);
    }

    private String labelOfType(String type) {
        switch (type) {
            case "RESOURCE":
                return "资源协调";
            case "DECISION":
                return "决策上报";
            default:
                return "协助";
        }
    }
}
