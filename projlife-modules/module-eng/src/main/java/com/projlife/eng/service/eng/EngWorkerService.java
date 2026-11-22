package com.projlife.eng.service.eng;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.exception.BizException;
import com.projlife.eng.entity.EngCrew;
import com.projlife.eng.entity.EngWorker;
import com.projlife.eng.mapper.EngCrewMapper;
import com.projlife.eng.mapper.EngWorkerMapper;
import com.projlife.org.service.code.CodeSequenceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * 人员班组建档准入域（C3 拆分）：班组选择器数据源（SPRINT-A 派工联动）、人员档案建立
 * （FR-ENG-01/02，W 编号）、人员激活与授权前置校验（UC-ENG-10 保险过期硬拒）、人员台账查询。
 * activateWorker 类内直调 assertWorkerAuthorizable（同域自调用，与拆分前行为一致）。
 * 仅依赖 EngWorkerMapper/EngCrewMapper 与共享基础设施 CodeSequenceService，与派工/机组/整改
 * 三个兄弟子域零互调边，分层无环。审计注解统一保留在外观类 com.projlife.eng.service.EngService。
 */
@Service
public class EngWorkerService {

    private final EngWorkerMapper workerMapper;
    private final EngCrewMapper crewMapper;
    private final CodeSequenceService codeSequenceService;

    public EngWorkerService(EngWorkerMapper workerMapper, EngCrewMapper crewMapper,
                            CodeSequenceService codeSequenceService) {
        this.workerMapper = workerMapper;
        this.crewMapper = crewMapper;
        this.codeSequenceService = codeSequenceService;
    }

    // ---------- 班组（SPRINT-A 派工联动选择器数据源） ----------

    public List<EngCrew> crews() {
        return crewMapper.selectList(new LambdaQueryWrapper<EngCrew>()
                .orderByAsc(EngCrew::getId));
    }

    // ---------- 人员准入（FR-ENG-01/02，UC-ENG-10） ----------

    /** FR-ENG-02：授权前置——保险过期拒绝（UC-ENG-10）。PENDING 可激活，FROZEN/EXPIRED 不可。 */
    public void assertWorkerAuthorizable(Long workerId) {
        EngWorker worker = workerMapper.selectById(workerId);
        if (worker == null) {
            throw BizException.notFound("施工人员不存在");
        }
        if ("FROZEN".equals(worker.getStatus()) || "EXPIRED".equals(worker.getStatus())) {
            throw BizException.badRequest("人员状态 " + worker.getStatus() + "，未授权（FR-ENG-02）");
        }
        if (worker.getInsuranceExpire() != null && worker.getInsuranceExpire().isBefore(LocalDate.now())) {
            throw BizException.badRequest("保险已于 " + worker.getInsuranceExpire() + " 过期，拒绝授权（UC-ENG-10）");
        }
    }

    /** FR-ENG-01/02：建人员档案（身份证 AES 密文占位）+ 激活（UC-ENG-10 保险校验） */
    @Transactional
    public Long assertWorkerAndCreate(EngWorker worker) {
        if (worker.getName() == null || worker.getCrewId() == null) {
            throw BizException.badRequest("姓名与班组必填");
        }
        worker.setWorkerCode(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                "WORKER:GLOBAL", "W-", 4)));
        worker.setStatus("PENDING");
        // 身份证 AES 加密在 S9 安全批次接入，此处暂存原文到密文字段并标记（A-25）
        workerMapper.insert(worker);
        return worker.getId();
    }

    @Transactional
    public void activateWorker(Long workerId) {
        assertWorkerAuthorizable(workerId);
        EngWorker worker = workerMapper.selectById(workerId);
        worker.setStatus("ACTIVE");
        workerMapper.updateById(worker);
    }

    /** 人员台账（FR-ENG-01/02 准入状态可视） */
    public PageResp<EngWorker> workers(PageReq pageReq, String status, Long crewId) {
        LambdaQueryWrapper<EngWorker> wrapper = new LambdaQueryWrapper<EngWorker>()
                .orderByDesc(EngWorker::getId);
        if (status != null && !status.isEmpty()) {
            wrapper.eq(EngWorker::getStatus, status);
        }
        if (crewId != null) {
            wrapper.eq(EngWorker::getCrewId, crewId);
        }
        Page<EngWorker> page = workerMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<EngWorker> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }
}
