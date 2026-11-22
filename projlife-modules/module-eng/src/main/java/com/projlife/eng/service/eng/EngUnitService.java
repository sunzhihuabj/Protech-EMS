package com.projlife.eng.service.eng;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.exception.BizException;
import com.projlife.eng.entity.EngUnit;
import com.projlife.eng.mapper.EngUnitMapper;
import com.projlife.org.service.code.CodeSequenceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

/**
 * 机组域（C3 拆分）：机组建档（FR-ENG-21 一机一档，U-P{项目}-{3位}）、机组状态机 E-29
 * TO_INSTALL→INSTALLING→TO_DEBUG→ACCEPTED（SEC-R26 CAS 守卫，节点日期随迁移原子落位，
 * 验收落 24 个月质保）、机组台账查询。机组建档 createUnit 随 EngUnit 聚合归本域（与
 * advanceUnit/units 同实体同状态机），未并入人员班组建档域——实体内聚优先于建档/推进的过程划分。
 * 仅依赖 EngUnitMapper 与共享基础设施 CodeSequenceService，与派工/整改/人员班组三个兄弟子域
 * 零互调边，分层无环。审计注解统一保留在外观类 com.projlife.eng.service.EngService。
 */
@Service
public class EngUnitService {

    private final EngUnitMapper unitMapper;
    private final CodeSequenceService codeSequenceService;

    public EngUnitService(EngUnitMapper unitMapper, CodeSequenceService codeSequenceService) {
        this.unitMapper = unitMapper;
        this.codeSequenceService = codeSequenceService;
    }

    /** 机组台账（FR-ENG-21 一机一档；按项目过滤） */
    public PageResp<EngUnit> units(PageReq pageReq, Long projectId, String status) {
        LambdaQueryWrapper<EngUnit> wrapper = new LambdaQueryWrapper<EngUnit>()
                .orderByDesc(EngUnit::getId);
        if (projectId != null) {
            wrapper.eq(EngUnit::getMdProjectId, projectId);
        }
        if (status != null && !status.isEmpty()) {
            wrapper.eq(EngUnit::getStatus, status);
        }
        Page<EngUnit> page = unitMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<EngUnit> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    /** FR-ENG-21：机组建档（U-{project_code}-{3位}） */
    @Transactional
    public Long createUnit(EngUnit unit) {
        if (unit.getMdProjectId() == null) {
            throw BizException.badRequest("机组必挂项目档案");
        }
        if (unit.getProductLines() == null || unit.getProductLines().isEmpty()) {
            throw BizException.badRequest("产品线必填（一机一档追溯依据）");
        }
        unit.setUnitNo(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                "UNIT:" + unit.getMdProjectId(), "U-P" + unit.getMdProjectId() + "-", 3)));
        unit.setStatus("TO_INSTALL");
        unitMapper.insert(unit);
        return unit.getId();
    }

    /** E-29：TO_INSTALL → INSTALLING → TO_DEBUG → ACCEPTED（安装/调试/验收推进） */
    @Transactional
    public void advanceUnit(Long unitId, String targetStatus) {
        EngUnit unit = unitMapper.selectById(unitId);
        if (unit == null) {
            throw BizException.notFound("机组不存在");
        }
        // E-29 合法迁移表
        boolean legal;
        if ("INSTALLING".equals(targetStatus)) {
            legal = "TO_INSTALL".equals(unit.getStatus());
        } else if ("TO_DEBUG".equals(targetStatus)) {
            legal = "INSTALLING".equals(unit.getStatus());
        } else if ("ACCEPTED".equals(targetStatus)) {
            legal = "TO_DEBUG".equals(unit.getStatus()) || "DEBUGGING".equals(unit.getStatus());
        } else {
            legal = false;
        }
        if (!legal) {
            throw BizException.badRequest("机组状态 " + unit.getStatus() + " 不可迁移到 " + targetStatus + "（E-29）");
        }
        // SEC-R26：CAS 守卫——以读到的旧状态为比较值做条件更新，并发迁移只有一个通过；节点日期随迁移原子落位
        LambdaUpdateWrapper<EngUnit> uw = new LambdaUpdateWrapper<EngUnit>()
                .eq(EngUnit::getId, unitId)
                .eq(EngUnit::getStatus, unit.getStatus())
                .set(EngUnit::getStatus, targetStatus);
        if ("INSTALLING".equals(targetStatus)) {
            uw.set(EngUnit::getInstallDate, LocalDate.now());
        }
        if ("TO_DEBUG".equals(targetStatus)) {
            uw.set(EngUnit::getDebugDate, LocalDate.now());
        }
        if ("ACCEPTED".equals(targetStatus)) {
            uw.set(EngUnit::getAcceptDate, LocalDate.now());
            uw.set(EngUnit::getWarrantyStart, LocalDate.now());
            uw.set(EngUnit::getWarrantyEnd, LocalDate.now().plusMonths(24));
        }
        int rows = unitMapper.update(null, uw);
        if (rows == 0) {
            throw BizException.badRequest("机组状态 " + unit.getStatus() + " 不可迁移到 " + targetStatus + "（E-29）");
        }
    }
}
