package com.projlife.eng.service.eng;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import com.projlife.eng.entity.EngDispatch;
import com.projlife.eng.mapper.EngDispatchMapper;
import com.projlife.mdm.api.MdmApi;
import com.projlife.org.service.code.CodeSequenceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 派工域（C3 拆分）：派工单创建（FR-ENG-03，BR-03 必挂项目/BR-04 必选风场）、派工五态机
 * E-32 TO_DISPATCH→DISPATCHED→DOING→TO_ACCEPT→DONE（SEC-R26 CAS 状态条件更新守卫）、
 * 派工台账查询。mustGetDispatch 仅本域五态机四方法使用，保持 private。
 * 仅依赖 EngDispatchMapper 与共享基础设施（MdmApi/CodeSequenceService），与机组/整改/人员班组
 * 三个兄弟子域零互调边，分层无环。审计注解统一保留在外观类 com.projlife.eng.service.EngService。
 */
@Service
public class EngDispatchService {

    private final EngDispatchMapper dispatchMapper;
    private final MdmApi mdmApi;
    private final CodeSequenceService codeSequenceService;

    public EngDispatchService(EngDispatchMapper dispatchMapper, MdmApi mdmApi,
                              CodeSequenceService codeSequenceService) {
        this.dispatchMapper = dispatchMapper;
        this.mdmApi = mdmApi;
        this.codeSequenceService = codeSequenceService;
    }

    // ---------- 派工（FR-ENG-03，BR-03/04） ----------

    public PageResp<EngDispatch> dispatchPage(PageReq pageReq, String status) {
        LambdaQueryWrapper<EngDispatch> wrapper = new LambdaQueryWrapper<EngDispatch>()
                .orderByDesc(EngDispatch::getId);
        if (status != null && !status.isEmpty()) {
            wrapper.eq(EngDispatch::getStatus, status);
        }
        Page<EngDispatch> page = dispatchMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<EngDispatch> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    /** FR-ENG-03：派工单（BR-03 必挂项目；BR-04 必选风场） */
    @Transactional
    public Long createDispatch(EngDispatch dispatch) {
        if (dispatch.getMdProjectId() == null) {
            throw BizException.of(ErrorCode.BLOCKED, "派工单必须关联项目编码")
                    .with("blockCode", "BR-03")
                    .with("suggestion", "请先建档取码");
        }
        if (dispatch.getFarmId() == null) {
            throw BizException.of(ErrorCode.BLOCKED, "派工单必须选择风场")
                    .with("blockCode", "BR-04")
                    .with("suggestion", "请补选风场（UC-ENG-02 弹窗二选一）");
        }
        if (!mdmApi.projectActive(dispatch.getMdProjectId())) {
            throw BizException.badRequest("项目档案不存在或已关闭");
        }
        if (dispatch.getPlanStart() == null || dispatch.getPlanEnd() == null) {
            throw BizException.badRequest("计划起止必填");
        }
        dispatch.setDispatchNo(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                "AS:" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")),
                "AS-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")) + "-", 4)));
        dispatch.setStatus("TO_DISPATCH");
        dispatchMapper.insert(dispatch);
        return dispatch.getId();
    }

    /** E-32：TO_DISPATCH → DISPATCHED（下发） */
    @Transactional
    public void sendDispatch(Long dispatchId) {
        EngDispatch dispatch = mustGetDispatch(dispatchId);
        if (!"TO_DISPATCH".equals(dispatch.getStatus())) {
            throw BizException.badRequest("仅待派状态可下发");
        }
        // SEC-R26：CAS 守卫——状态条件更新，并发双下发只有一个通过
        int rows = dispatchMapper.update(null, new LambdaUpdateWrapper<EngDispatch>()
                .eq(EngDispatch::getId, dispatchId)
                .eq(EngDispatch::getStatus, "TO_DISPATCH")
                .set(EngDispatch::getStatus, "DISPATCHED"));
        if (rows == 0) {
            throw BizException.badRequest("仅待派状态可下发");
        }
    }

    /** E-32：DISPATCHED → DOING（开工） */
    @Transactional
    public void startDispatch(Long dispatchId) {
        EngDispatch dispatch = mustGetDispatch(dispatchId);
        if (!"DISPATCHED".equals(dispatch.getStatus())) {
            throw BizException.badRequest("仅已派状态可开工");
        }
        // SEC-R26：CAS 守卫——状态条件更新，actualStart 随迁移原子落位
        int rows = dispatchMapper.update(null, new LambdaUpdateWrapper<EngDispatch>()
                .eq(EngDispatch::getId, dispatchId)
                .eq(EngDispatch::getStatus, "DISPATCHED")
                .set(EngDispatch::getStatus, "DOING")
                .set(EngDispatch::getActualStart, LocalDateTime.now()));
        if (rows == 0) {
            throw BizException.badRequest("仅已派状态可开工");
        }
    }

    /** E-32：DOING → TO_ACCEPT → DONE */
    @Transactional
    public void acceptDispatch(Long dispatchId) {
        EngDispatch dispatch = mustGetDispatch(dispatchId);
        if (!"DOING".equals(dispatch.getStatus())) {
            throw BizException.badRequest("仅进行中可提请验收");
        }
        // SEC-R26：CAS 守卫——状态条件更新
        int rows = dispatchMapper.update(null, new LambdaUpdateWrapper<EngDispatch>()
                .eq(EngDispatch::getId, dispatchId)
                .eq(EngDispatch::getStatus, "DOING")
                .set(EngDispatch::getStatus, "TO_ACCEPT"));
        if (rows == 0) {
            throw BizException.badRequest("仅进行中可提请验收");
        }
    }

    @Transactional
    public void closeDispatch(Long dispatchId) {
        EngDispatch dispatch = mustGetDispatch(dispatchId);
        if (!"TO_ACCEPT".equals(dispatch.getStatus())) {
            throw BizException.badRequest("仅待验收可关闭");
        }
        // SEC-R26：CAS 守卫——状态条件更新，actualEnd 随迁移原子落位
        int rows = dispatchMapper.update(null, new LambdaUpdateWrapper<EngDispatch>()
                .eq(EngDispatch::getId, dispatchId)
                .eq(EngDispatch::getStatus, "TO_ACCEPT")
                .set(EngDispatch::getStatus, "DONE")
                .set(EngDispatch::getActualEnd, LocalDateTime.now()));
        if (rows == 0) {
            throw BizException.badRequest("仅待验收可关闭");
        }
    }

    private EngDispatch mustGetDispatch(Long id) {
        EngDispatch dispatch = dispatchMapper.selectById(id);
        if (dispatch == null) {
            throw BizException.notFound("派工单不存在");
        }
        return dispatch;
    }
}
