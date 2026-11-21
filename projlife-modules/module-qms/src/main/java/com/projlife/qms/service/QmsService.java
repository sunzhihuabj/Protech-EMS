package com.projlife.qms.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.mes.service.MesService;
import com.projlife.org.service.audit.Audited;
import com.projlife.org.service.code.CodeSequenceService;
import com.projlife.qms.entity.Qms8d;
import com.projlife.qms.entity.QmsGauge;
import com.projlife.qms.entity.QmsInspection;
import com.projlife.qms.mapper.Qms8dMapper;
import com.projlife.qms.mapper.QmsGaugeMapper;
import com.projlife.qms.mapper.QmsInspectionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 质量（09 册）：检验三关口（IQC/IPQC/OQC）/AI 改判留痕/8D（D6 未填不可关闭）/量具超期锁定/放行联动 MES。
 */
@Service
public class QmsService {

    private final QmsInspectionMapper inspectionMapper;
    private final Qms8dMapper eightDMapper;
    private final QmsGaugeMapper gaugeMapper;
    private final CodeSequenceService codeSequenceService;
    private final MesService mesService;

    private final com.projlife.qms.mapper.QmsSpcDataMapper spcDataMapper;

    public QmsService(QmsInspectionMapper inspectionMapper, Qms8dMapper eightDMapper,
                      QmsGaugeMapper gaugeMapper, CodeSequenceService codeSequenceService,
                      MesService mesService,
                      com.projlife.qms.mapper.QmsSpcDataMapper spcDataMapper) {
        this.inspectionMapper = inspectionMapper;
        this.eightDMapper = eightDMapper;
        this.gaugeMapper = gaugeMapper;
        this.codeSequenceService = codeSequenceService;
        this.mesService = mesService;
        this.spcDataMapper = spcDataMapper;
    }

    public PageResp<QmsInspection> page(PageReq pageReq, String type, String result) {
        LambdaQueryWrapper<QmsInspection> wrapper = new LambdaQueryWrapper<QmsInspection>()
                .orderByDesc(QmsInspection::getId);
        if (type != null && !type.isEmpty()) {
            wrapper.eq(QmsInspection::getInspectionType, type);
        }
        if (result != null && !result.isEmpty()) {
            wrapper.eq(QmsInspection::getResult, result);
        }
        Page<QmsInspection> page = inspectionMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<QmsInspection> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    /** FR（09 册）：检验单创建（三关口；E-28 结论） */
    @Audited(module = "qms", action = "create_inspection", targetType = "qms_inspection", targetId = "{0.inspectionNo}")
    @Transactional
    public Long createInspection(QmsInspection inspection) {
        if (!"IQC".equals(inspection.getInspectionType())
                && !"IPQC".equals(inspection.getInspectionType())
                && !"OQC".equals(inspection.getInspectionType())) {
            throw BizException.badRequest("检验类型必须 IQC/IPQC/OQC（E-27）");
        }
        if (inspection.getSampleSize() == null || inspection.getSampleSize() <= 0) {
            throw BizException.badRequest("抽样数必填且 >0");
        }
        // SPRINT-OPS1：MySQL strict 防线（source_id/result NOT NULL 无默认，缺省 400 而非 500）
        if (inspection.getSourceType() == null || inspection.getSourceType().isEmpty()) {
            throw BizException.badRequest("来源类型必填");
        }
        if (inspection.getSourceId() == null) {
            throw BizException.badRequest("来源单据必填");
        }
        if (inspection.getResult() == null || inspection.getResult().isEmpty()) {
            throw BizException.badRequest("检验结论必填（E-28）");
        }
        String prefix = inspection.getInspectionType();
        inspection.setInspectionNo(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                "QC:" + prefix + ":" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")),
                "QC-" + prefix + "-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")) + "-", 3)));
        inspection.setInspectorId(UserContextHolder.currentUserId());
        inspection.setInspectionTime(LocalDateTime.now());
        inspectionMapper.insert(inspection);
        // SPRINT-OPS1 F10：SPC 自动采集（缺陷率单值点；控制限由列表端点按序列计算）
        autoCollectSpc(inspection);
        return inspection.getId();
    }

    /** F10：检验含缺陷数时自动写 SPC 点位（characteristic=类型:DR:物料） */
    private void autoCollectSpc(QmsInspection inspection) {
        try {
            if (inspection.getDefectCount() == null || inspection.getSampleSize() == null
                    || inspection.getSampleSize() <= 0 || inspection.getMaterialId() == null) {
                return;
            }
            com.projlife.qms.entity.QmsSpcData point = new com.projlife.qms.entity.QmsSpcData();
            point.setCharacteristic(inspection.getInspectionType() + ":DR:" + inspection.getMaterialId());
            point.setSampleTime(inspection.getInspectionTime() == null
                    ? LocalDateTime.now() : inspection.getInspectionTime());
            point.setSubgroupNo(inspection.getId() == null ? null
                    : (int) (inspection.getId() % 1000000000L));
            point.setValueX(new java.math.BigDecimal(inspection.getDefectCount())
                    .divide(new java.math.BigDecimal(inspection.getSampleSize()), 4,
                            java.math.RoundingMode.HALF_UP));
            point.setIsOutOfControl(0);
            spcDataMapper.insert(point);
        } catch (Exception ex) {
            // 采集失败不阻塞检验主流程
            org.slf4j.LoggerFactory.getLogger(QmsService.class)
                    .warn("SPC 自动采集失败 inspection={}: {}", inspection.getInspectionNo(), ex.getMessage());
        }
    }

    /** FR（09 册）AI 改判留痕：人工改判置 human_corrected=1 */
    @Audited(module = "qms", action = "correct_inspection", targetType = "qms_inspection", targetId = "{0}")
    @Transactional
    public void correct(Long inspectionId, String newResult, String remark) {
        QmsInspection inspection = mustGet(inspectionId);
        // SEC-R26：改判为覆写语义、无状态守卫——改按列定向更新，消除读-改-写整行覆盖
        LambdaUpdateWrapper<QmsInspection> uw = new LambdaUpdateWrapper<QmsInspection>()
                .eq(QmsInspection::getId, inspectionId)
                .set(QmsInspection::getResult, newResult)
                .set(QmsInspection::getHumanCorrected, 1);
        if (remark != null) {
            uw.set(QmsInspection::getRemark, remark);
        }
        inspectionMapper.update(null, uw);
        // 联动 MES：来源为工序的检验放行
        if ("PROCESS".equals(inspection.getSourceType()) && inspection.getSourceId() != null) {
            mesService.qcRelease(inspection.getSourceId(), "PASS".equals(newResult), remark);
        }
    }

    /** FR（09 册）：8D 创建 */
    @Audited(module = "qms", action = "create_8d", targetType = "qms_8d", targetId = "{0.reportNo}")
    @Transactional
    public Long create8d(Qms8d report) {
        if (report.getProblemDesc() == null || report.getProblemDesc().isEmpty()) {
            throw BizException.badRequest("问题描述必填");
        }
        report.setReportNo(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                "8D:" + LocalDate.now().getYear(), "8D-", 4)));
        report.setStatus("OPEN");
        report.setOwnerId(UserContextHolder.currentUserId());
        eightDMapper.insert(report);
        return report.getId();
    }

    /**
     * 验收要点：D6 未填不可关闭（09 册）。
     * SPRINT-UID-R18：close8d 此前无任何回填入口，库内 D1/D4/D6 永远为空导致 8D 逻辑死锁——
     * 关闭请求可携带 D1~D8 步骤内容，非空项先落库再校验。
     */
    @Audited(module = "qms", action = "close_8d", targetType = "qms_8d", targetId = "{0}")
    @Transactional
    public void close8d(Long reportId, Map<String, String> steps) {
        Qms8d report = eightDMapper.selectById(reportId);
        if (report == null) {
            throw BizException.notFound("8D 报告不存在");
        }
        if (steps != null && !steps.isEmpty()) {
            applyIfPresent(steps, "d1Team", report::setD1Team);
            applyIfPresent(steps, "d2Problem", report::setD2Problem);
            applyIfPresent(steps, "d3Containment", report::setD3Containment);
            applyIfPresent(steps, "d4RootCause", report::setD4RootCause);
            applyIfPresent(steps, "d5Corrective", report::setD5Corrective);
            applyIfPresent(steps, "d6Verify", report::setD6Verify);
            applyIfPresent(steps, "d7Preventive", report::setD7Preventive);
            applyIfPresent(steps, "d8Congratulate", report::setD8Congratulate);
        }
        if (isBlank(report.getD1Team()) || isBlank(report.getD4RootCause()) || isBlank(report.getD6Verify())) {
            throw BizException.badRequest("D1 团队/D4 根因/D6（效果验证）未填写不可关闭（09 册验收要点 3）");
        }
        // SEC-R26：关闭无状态守卫（重复关闭原语义为幂等覆写，不新增拒绝分支）——改按列定向更新消除整行覆盖
        LambdaUpdateWrapper<Qms8d> uw = new LambdaUpdateWrapper<Qms8d>()
                .eq(Qms8d::getId, reportId)
                .set(Qms8d::getStatus, "CLOSED")
                .set(Qms8d::getClosedAt, LocalDateTime.now());
        setIfNotBlank(uw, report.getD1Team(), Qms8d::getD1Team);
        setIfNotBlank(uw, report.getD2Problem(), Qms8d::getD2Problem);
        setIfNotBlank(uw, report.getD3Containment(), Qms8d::getD3Containment);
        setIfNotBlank(uw, report.getD4RootCause(), Qms8d::getD4RootCause);
        setIfNotBlank(uw, report.getD5Corrective(), Qms8d::getD5Corrective);
        setIfNotBlank(uw, report.getD6Verify(), Qms8d::getD6Verify);
        setIfNotBlank(uw, report.getD7Preventive(), Qms8d::getD7Preventive);
        setIfNotBlank(uw, report.getD8Congratulate(), Qms8d::getD8Congratulate);
        eightDMapper.update(null, uw);
    }

    private void setIfNotBlank(LambdaUpdateWrapper<Qms8d> uw, String value,
                               com.baomidou.mybatisplus.core.toolkit.support.SFunction<Qms8d, ?> column) {
        if (!isBlank(value)) {
            uw.set(column, value);
        }
    }

    private void applyIfPresent(Map<String, String> steps, String key, java.util.function.Consumer<String> setter) {
        String v = steps.get(key);
        if (v != null && !v.trim().isEmpty()) {
            setter.accept(v.trim());
        }
    }

    /** FR（09 册）：量具校准（超期自动锁定） */
    @Audited(module = "qms", action = "calibrate_gauge", targetType = "qms_gauge", targetId = "{0.gaugeId}")
    @Transactional
    public void calibrate(Long gaugeId, LocalDate nextDate, String result, String certificateNo) {
        QmsGauge gauge = gaugeMapper.selectById(gaugeId);
        if (gauge == null) {
            throw BizException.notFound("量具不存在");
        }
        // SEC-R26：校准无状态守卫（FROZEN 复校即解锁为设计语义，不新增拒绝分支）——改按列定向更新消除整行覆盖
        LambdaUpdateWrapper<QmsGauge> uw = new LambdaUpdateWrapper<QmsGauge>()
                .eq(QmsGauge::getId, gaugeId)
                .set(QmsGauge::getLastCalibrateDate, LocalDate.now())
                .set(QmsGauge::getNextCalibrateDate, nextDate);
        if (nextDate != null && nextDate.isAfter(LocalDate.now())) {
            uw.set(QmsGauge::getStatus, "ACTIVE");
        }
        gaugeMapper.update(null, uw);
    }

    /** FR-QMS-08：量具分页台账（含超期锁定态） */
    public PageResp<QmsGauge> pageGauges(PageReq pageReq, String status) {
        LambdaQueryWrapper<QmsGauge> wrapper = new LambdaQueryWrapper<QmsGauge>()
                .eq(QmsGauge::getDeleted, 0)
                .orderByDesc(QmsGauge::getId);
        if (status != null && !status.isEmpty()) {
            wrapper.eq(QmsGauge::getStatus, status);
        }
        Page<QmsGauge> page = gaugeMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<QmsGauge> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    /** FR-QMS-08~13：8D 报告分页台账（SPRINT-UID-R18 补列表端点，此前只有创建/关闭无列表） */
    public PageResp<com.projlife.qms.entity.Qms8d> page8ds(PageReq pageReq, String status) {
        LambdaQueryWrapper<com.projlife.qms.entity.Qms8d> wrapper = new LambdaQueryWrapper<com.projlife.qms.entity.Qms8d>()
                .eq(com.projlife.qms.entity.Qms8d::getDeleted, 0)
                .orderByDesc(com.projlife.qms.entity.Qms8d::getId);
        if (status != null && !status.isEmpty()) {
            wrapper.eq(com.projlife.qms.entity.Qms8d::getStatus, status);
        }
        Page<com.projlife.qms.entity.Qms8d> page = eightDMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<com.projlife.qms.entity.Qms8d> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    /** 验收要点：量具超期锁定（下拉不可选）。
     * SEC-R25：超期锁定为循环多写，补 @Transactional——中断不再留下"部分锁定"的半截状态 */
    @Transactional
    public List<QmsGauge> usableGauges() {
        List<QmsGauge> all = gaugeMapper.selectList(new LambdaQueryWrapper<QmsGauge>()
                .eq(QmsGauge::getStatus, "ACTIVE"));
        // 超期自动锁定
        LocalDate today = LocalDate.now();
        for (QmsGauge gauge : all) {
            if (gauge.getNextCalibrateDate() != null && gauge.getNextCalibrateDate().isBefore(today)) {
                gauge.setStatus("FROZEN");
                gaugeMapper.updateById(gauge);
            }
        }
        return gaugeMapper.selectList(new LambdaQueryWrapper<QmsGauge>()
                .eq(QmsGauge::getStatus, "ACTIVE"));
    }

    /** FR（09 册）：MTBF = 总运行时间 / 故障次数（简化：按设备统计） */
    public Map<String, Object> mtbf(Long assetId) {
        Map<String, Object> result = new HashMap<>();
        result.put("assetId", assetId);
        result.put("note", "MTBF = 统计期总时间 / 故障次数；明细数据由 eam_failure 提供（job 汇总随 S8 批次）");
        return result;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private QmsInspection mustGet(Long id) {
        QmsInspection inspection = inspectionMapper.selectById(id);
        if (inspection == null) {
            throw BizException.notFound("检验单不存在");
        }
        return inspection;
    }
}
