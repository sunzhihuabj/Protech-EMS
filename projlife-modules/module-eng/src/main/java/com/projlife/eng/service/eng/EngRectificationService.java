package com.projlife.eng.service.eng;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.exception.BizException;
import com.projlife.eng.entity.EngRectification;
import com.projlife.eng.mapper.EngRectificationMapper;
import com.projlife.org.service.code.CodeSequenceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 整改闭环域（C3 拆分）：三来源整改登记（AI/MANUAL/SUPERVISOR，RECT-{年} 编号）、整改状态机
 * PENDING→DOING→TO_REVIEW→PASSED→CLOSED（不通过带理由回 DOING，SEC-R26 CAS 守卫）、
 * FR-ENG-08 整体验收前置——无未闭环整改校验、整改台账查询。
 * 仅依赖 EngRectificationMapper 与共享基础设施 CodeSequenceService，与派工/机组/人员班组
 * 三个兄弟子域零互调边，分层无环。审计注解统一保留在外观类 com.projlife.eng.service.EngService。
 */
@Service
public class EngRectificationService {

    private final EngRectificationMapper rectificationMapper;
    private final CodeSequenceService codeSequenceService;

    public EngRectificationService(EngRectificationMapper rectificationMapper,
                                   CodeSequenceService codeSequenceService) {
        this.rectificationMapper = rectificationMapper;
        this.codeSequenceService = codeSequenceService;
    }

    /** 整改台账（FR-ENG-14 闭环可视；按项目过滤） */
    public PageResp<EngRectification> rectifications(PageReq pageReq, Long projectId, String status) {
        LambdaQueryWrapper<EngRectification> wrapper = new LambdaQueryWrapper<EngRectification>()
                .orderByDesc(EngRectification::getId);
        if (projectId != null) {
            wrapper.eq(EngRectification::getProjectId, projectId);
        }
        if (status != null && !status.isEmpty()) {
            wrapper.eq(EngRectification::getStatus, status);
        }
        Page<EngRectification> page = rectificationMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<EngRectification> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    /** 三来源整改（AI/MANUAL/SUPERVISOR） */
    @Transactional
    public Long createRectification(EngRectification rect) {
        if (rect.getProjectId() == null || rect.getProblemDesc() == null) {
            throw BizException.badRequest("项目与问题描述必填（FR-ENG-14）");
        }
        rect.setRectNo(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                "RECT:" + LocalDate.now().getYear(), "RECT-", 4)));
        rect.setStatus("PENDING");
        rectificationMapper.insert(rect);
        return rect.getId();
    }

    /** 整改状态机：PENDING → DOING → TO_REVIEW → PASSED → CLOSED（不通过回 DOING） */
    @Transactional
    public void advanceRectification(Long rectId, String targetStatus, String rejectReason) {
        EngRectification rect = rectificationMapper.selectById(rectId);
        if (rect == null) {
            throw BizException.notFound("整改单不存在");
        }
        boolean legal;
        if ("DOING".equals(targetStatus)) {
            legal = "PENDING".equals(rect.getStatus())
                    || ("TO_REVIEW".equals(rect.getStatus()) && rejectReason != null);
        } else if ("TO_REVIEW".equals(targetStatus)) {
            legal = "DOING".equals(rect.getStatus());
        } else if ("PASSED".equals(targetStatus)) {
            legal = "TO_REVIEW".equals(rect.getStatus());
        } else if ("CLOSED".equals(targetStatus)) {
            legal = "PASSED".equals(rect.getStatus());
        } else {
            legal = false;
        }
        if (!legal) {
            throw BizException.badRequest("整改状态 " + rect.getStatus() + " 不可迁移到 " + targetStatus);
        }
        // SEC-R26：CAS 守卫——以读到的旧状态为比较值做条件更新，并发迁移/复核回退只有一个通过
        LambdaUpdateWrapper<EngRectification> uw = new LambdaUpdateWrapper<EngRectification>()
                .eq(EngRectification::getId, rectId)
                .eq(EngRectification::getStatus, rect.getStatus())
                .set(EngRectification::getStatus, targetStatus);
        if ("CLOSED".equals(targetStatus)) {
            uw.set(EngRectification::getClosedAt, LocalDateTime.now());
        }
        if ("DOING".equals(targetStatus) && rejectReason != null) {
            uw.set(EngRectification::getRequirement, "复核不通过回退：" + rejectReason);
        }
        int rows = rectificationMapper.update(null, uw);
        if (rows == 0) {
            throw BizException.badRequest("整改状态 " + rect.getStatus() + " 不可迁移到 " + targetStatus);
        }
    }

    /** FR-ENG-08：整体验收前置——无未闭环整改 */
    public void assertNoOpenRectification(Long projectId) {
        long open = rectificationMapper.selectCount(new LambdaQueryWrapper<EngRectification>()
                .eq(EngRectification::getProjectId, projectId)
                .in(EngRectification::getStatus, "PENDING", "DOING", "TO_REVIEW"));
        if (open > 0) {
            throw BizException.badRequest("存在 " + open + " 个未闭环整改单，不可提交整体验收（FR-ENG-08）");
        }
    }
}
