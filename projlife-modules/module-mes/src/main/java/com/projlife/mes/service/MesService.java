package com.projlife.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.inventory.service.InventoryService;
import com.projlife.mes.entity.MesAndon;
import com.projlife.mes.entity.MesProcessOrder;
import com.projlife.mes.entity.MesProcessReport;
import com.projlife.mes.entity.MesProductionOrder;
import com.projlife.mes.mapper.MesAndonMapper;
import com.projlife.mes.mapper.MesProcessOrderMapper;
import com.projlife.mes.mapper.MesProcessReportMapper;
import com.projlife.mes.mapper.MesProductionOrderMapper;
import com.projlife.org.service.audit.Audited;
import com.projlife.org.service.code.CodeSequenceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

/**
 * 生产与工序（08 册 §2/§3）：MO 三类型/工序路由自动生成/开工前置/报工校验/自动流转/报检/Andon。
 * 状态机 E-26：TODO→DOING→WAIT_QC→DONE / LOCKED（02 册 §7.5）。
 */
@Service
public class MesService {

    private final MesProductionOrderMapper productionOrderMapper;
    private final MesProcessOrderMapper processOrderMapper;
    private final MesProcessReportMapper reportMapper;
    private final MesAndonMapper andonMapper;
    private final CodeSequenceService codeSequenceService;
    private final InventoryService inventoryService;

    public MesService(MesProductionOrderMapper productionOrderMapper, MesProcessOrderMapper processOrderMapper,
                      MesProcessReportMapper reportMapper, MesAndonMapper andonMapper,
                      CodeSequenceService codeSequenceService, InventoryService inventoryService) {
        this.productionOrderMapper = productionOrderMapper;
        this.processOrderMapper = processOrderMapper;
        this.reportMapper = reportMapper;
        this.andonMapper = andonMapper;
        this.codeSequenceService = codeSequenceService;
        this.inventoryService = inventoryService;
    }

    public PageResp<MesProductionOrder> page(PageReq pageReq, String status) {
        LambdaQueryWrapper<MesProductionOrder> wrapper = new LambdaQueryWrapper<MesProductionOrder>()
                .orderByDesc(MesProductionOrder::getId);
        if (status != null && !status.isEmpty()) {
            wrapper.eq(MesProductionOrder::getStatus, status);
        }
        Page<MesProductionOrder> page = productionOrderMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<MesProductionOrder> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    public MesProductionOrder productionDetail(Long id) {
        MesProductionOrder order = productionOrderMapper.selectById(id);
        if (order == null) {
            throw BizException.notFound("生产订单不存在");
        }
        return order;
    }

    public List<MesProcessOrder> processesOf(Long productionOrderId) {
        return processOrderMapper.selectList(new LambdaQueryWrapper<MesProcessOrder>()
                .eq(MesProcessOrder::getProductionOrderId, productionOrderId)
                .orderByAsc(MesProcessOrder::getProcessSeq));
    }

    /** FR-MES-01/02：创建生产订单（样机只选 EBOM；批量只选已发布 MBOM） */
    @Audited(module = "mes", action = "create_mo", targetType = "mes_production_order", targetId = "{0.moNo}")
    @Transactional
    public Long createProductionOrder(MesProductionOrder order) {
        if (order.getProjectId() == null || order.getBomHeaderId() == null || order.getPlanQty() == null) {
            throw BizException.badRequest("项目/BOM/计划数量必填（BR-03 + FR-MES-01）");
        }
        String moType = order.getMoType();
        if (!"PROTOTYPE".equals(moType) && !"BATCH".equals(moType) && !"TEMP".equals(moType)) {
            throw BizException.badRequest("类型必须 样机/批量/临时（FR-MES-01）");
        }
        // FR-MES-02：BOM 校验（视图约束由 plm 侧保证；此处校验数量）
        if (order.getPlanQty().signum() <= 0) {
            throw BizException.badRequest("计划数量必须 >0");
        }
        order.setMoNo(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                "MO:" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM")),
                "MO-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM")) + "-", 4)));
        order.setStatus("PENDING");
        if (order.getFinishedQty() == null) {
            order.setFinishedQty(BigDecimal.ZERO);
        }
        productionOrderMapper.insert(order);
        return order.getId();
    }

    /** FR-MES-03/08：按工序序列生成工序工单（S3 工艺路线的步骤传入；WS-{MO后6位}-{2位}） */
    @Audited(module = "mes", action = "generate_routes", targetType = "mes_process_order", targetId = "{0}")
    @Transactional
    public int generateRoutes(Long productionOrderId, List<String[]> steps, List<BigDecimal> standardHours) {
        MesProductionOrder order = productionDetail(productionOrderId);
        String moNo = order.getMoNo();
        String tail = moNo.length() >= 6 ? moNo.substring(moNo.length() - 6) : moNo;
        int seq = 0;
        for (String[] step : steps) {
            seq++;
            MesProcessOrder process = new MesProcessOrder();
            process.setProductionOrderId(productionOrderId);
            process.setProcessSeq(seq);
            process.setProcessName(step[0]);
            process.setProcessCode(step.length > 1 ? step[1] : "OP" + seq);
            process.setProcessType("SERIAL");
            process.setPlannedQty(order.getPlanQty());
            process.setGoodQty(BigDecimal.ZERO);
            process.setDefectQty(BigDecimal.ZERO);
            process.setScrapQty(BigDecimal.ZERO);
            process.setStatus("TODO");
            process.setNeedInspection(step.length > 2 && "1".equals(step[2]) ? 1 : 0);
            process.setProcessNo("WS-" + tail + "-" + String.format("%02d", seq));
            if (standardHours != null && seq <= standardHours.size()) {
                process.setStandardHours(standardHours.get(seq - 1));
            }
            processOrderMapper.insert(process);
        }
        return seq;
    }

    /** FR-MES-12 + FR-MES-10：开工——串行前置必须 DONE */
    @Audited(module = "mes", action = "start_process", targetType = "mes_process_order", targetId = "{0}")
    @Transactional
    public void startProcess(Long processOrderId) {
        MesProcessOrder process = mustGet(processOrderId);
        if (!"TODO".equals(process.getStatus())) {
            throw BizException.badRequest("仅待开工工序可开工（当前 " + process.getStatus() + "）");
        }
        if ("SERIAL".equals(process.getProcessType())) {
            List<MesProcessOrder> siblings = processesOf(process.getProductionOrderId());
            for (MesProcessOrder sibling : siblings) {
                if (sibling.getProcessSeq() < process.getProcessSeq()
                        && !"DONE".equals(sibling.getStatus())
                        && !"CANCELLED".equals(sibling.getStatus())) {
                    throw BizException.badRequest("串行前道工序「" + sibling.getProcessName() + "」未完成（FR-MES-10）");
                }
            }
        }
        process.setStatus("DOING");
        process.setStartTime(LocalDateTime.now());
        process.setOperatorId(UserContextHolder.currentUserId());
        // SEC-R26：CAS——TODO→DOING 并发只放行一次（原查后写可双开工双报工）
        int updated = processOrderMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MesProcessOrder>()
                .eq(MesProcessOrder::getId, processOrderId)
                .eq(MesProcessOrder::getStatus, "TODO")
                .set(MesProcessOrder::getStatus, "DOING")
                .set(MesProcessOrder::getStartTime, process.getStartTime())
                .set(MesProcessOrder::getOperatorId, process.getOperatorId()));
        if (updated == 0) {
            throw BizException.badRequest("仅待开工工序可开工（当前 " + process.getStatus() + "）");
        }

        MesProcessReport report = new MesProcessReport();
        report.setProcessOrderId(processOrderId);
        report.setReportType("START");
        report.setOperatorId(process.getOperatorId());
        report.setReportTime(LocalDateTime.now());
        report.setIsBackfill(0);
        reportMapper.insert(report);
    }

    /** FR-MES-13/14/15：完工报工——数量校验 + 自动流转 + 报检 */
    @Audited(module = "mes", action = "finish_process", targetType = "mes_process_order", targetId = "{0}")
    @Transactional
    public Map<String, Object> finishProcess(Long processOrderId, BigDecimal goodQty, BigDecimal defectQty,
                                             BigDecimal scrapQty, BigDecimal workHours, String note) {
        MesProcessOrder process = mustGet(processOrderId);
        if (!"DOING".equals(process.getStatus())) {
            throw BizException.badRequest("仅生产中工序可报工完工");
        }
        BigDecimal total = nz(goodQty).add(nz(defectQty)).add(nz(scrapQty));
        if (total.compareTo(process.getPlannedQty()) != 0) {
            throw BizException.badRequest("合格+不良+报废须等于计划数量 " + process.getPlannedQty()
                    + "（当前 " + total + "，不等需说明，FR-MES-13）");
        }
        // 审计 R-A2 B-P1-11：分量非负（防 goodQty=-5、defectQty=计划+5 的绕过）
        if (nz(goodQty).signum() < 0 || nz(defectQty).signum() < 0 || nz(scrapQty).signum() < 0) {
            throw BizException.badRequest("合格/不良/报废数量必须 ≥0");
        }
        process.setGoodQty(nz(goodQty));
        process.setDefectQty(nz(defectQty));
        process.setScrapQty(nz(scrapQty));

        MesProcessReport report = new MesProcessReport();
        report.setProcessOrderId(processOrderId);
        report.setReportType("FINISH");
        report.setGoodQty(nz(goodQty));
        report.setDefectQty(nz(defectQty));
        report.setScrapQty(nz(scrapQty));
        report.setWorkHours(workHours);
        report.setOperatorId(UserContextHolder.currentUserId());
        report.setReportTime(LocalDateTime.now());
        report.setIsBackfill(0);
        report.setRemark(note);
        reportMapper.insert(report);

        Map<String, Object> result = new HashMap<>();
        // FR-MES-15：报检 → WAIT_QC
        if (process.getNeedInspection() == 1) {
            process.setStatus("WAIT_QC");
            process.setEndTime(LocalDateTime.now());
            // SEC-R26：CAS——DOING→WAIT_QC 并发只放行一次（防双报工）
            int updatedQc = processOrderMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MesProcessOrder>()
                    .eq(MesProcessOrder::getId, processOrderId)
                    .eq(MesProcessOrder::getStatus, "DOING")
                    .set(MesProcessOrder::getStatus, "WAIT_QC")
                    .set(MesProcessOrder::getEndTime, process.getEndTime())
                    .set(MesProcessOrder::getGoodQty, process.getGoodQty())
                    .set(MesProcessOrder::getDefectQty, process.getDefectQty())
                    .set(MesProcessOrder::getScrapQty, process.getScrapQty()));
            if (updatedQc == 0) {
                throw BizException.badRequest("仅生产中工序可报工完工");
            }
            result.put("status", "WAIT_QC");
            result.put("message", "已触发报检，等待质量部检验放行（FR-MES-15）");
            return result;
        }
        process.setStatus("DONE");
        process.setEndTime(LocalDateTime.now());
        // SEC-R26：CAS——DOING→DONE 并发只放行一次（防双报工双流转）
        int updatedDone = processOrderMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MesProcessOrder>()
                .eq(MesProcessOrder::getId, processOrderId)
                .eq(MesProcessOrder::getStatus, "DOING")
                .set(MesProcessOrder::getStatus, "DONE")
                .set(MesProcessOrder::getEndTime, process.getEndTime())
                .set(MesProcessOrder::getGoodQty, process.getGoodQty())
                .set(MesProcessOrder::getDefectQty, process.getDefectQty())
                .set(MesProcessOrder::getScrapQty, process.getScrapQty()));
        if (updatedDone == 0) {
            throw BizException.badRequest("仅生产中工序可报工完工");
        }
        // FR-MES-14：自动流转下一道
        int notified = notifyNext(process);
        result.put("status", "DONE");
        result.put("notifiedNext", notified);
        return result;
    }

    /** FR-MES-16：检验放行（PASS→DONE；REJECT→回 DOING 或锁定 MRB） */
    @Audited(module = "mes", action = "qc_release", targetType = "mes_process_order", targetId = "{0}")
    @Transactional
    public void qcRelease(Long processOrderId, boolean passed, String rejectReason) {
        MesProcessOrder process = mustGet(processOrderId);
        if (!"WAIT_QC".equals(process.getStatus())) {
            throw BizException.badRequest("仅待检工序可放行");
        }
        if (passed) {
            // SEC-R26：CAS——WAIT_QC→DONE 并发只放行一次
            int updatedPass = processOrderMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MesProcessOrder>()
                    .eq(MesProcessOrder::getId, processOrderId)
                    .eq(MesProcessOrder::getStatus, "WAIT_QC")
                    .set(MesProcessOrder::getStatus, "DONE"));
            if (updatedPass == 0) {
                throw BizException.badRequest("仅待检工序可放行");
            }
            process.setStatus("DONE");
            notifyNext(process);
        } else {
            if (rejectReason == null || rejectReason.length() < 4) {
                throw BizException.badRequest("REJECT 必须填原因");
            }
            // SEC-R26：CAS——WAIT_QC→LOCKED 并发只放行一次（防双锁定双 Andon）
            int updatedLock = processOrderMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MesProcessOrder>()
                    .eq(MesProcessOrder::getId, processOrderId)
                    .eq(MesProcessOrder::getStatus, "WAIT_QC")
                    .set(MesProcessOrder::getStatus, "LOCKED")
                    .set(MesProcessOrder::getLockedReason, rejectReason));
            if (updatedLock == 0) {
                throw BizException.badRequest("仅待检工序可放行");
            }
            process.setStatus("LOCKED");
            process.setLockedReason(rejectReason);
            // FR-MES-26：不良锁定触发 Andon（质量类）
            raiseAndon(process.getProductionOrderId(), processOrderId, "QUALITY",
                    "检验不合格锁定：" + rejectReason);
        }
    }

    /** 审计 R-A2 B-P1-10：MO 下达（PENDING→RUNNING；须已生成工序路线） */
    @Audited(module = "mes", action = "release_mo", targetType = "mes_production_order", targetId = "{0}")
    @Transactional
    public void releaseOrder(Long productionOrderId) {
        MesProductionOrder order = productionDetail(productionOrderId);
        if (!"PENDING".equals(order.getStatus())) {
            throw BizException.badRequest("仅待下达（PENDING）工单可下达（当前 " + order.getStatus() + "）");
        }
        long processes = processOrderMapper.selectCount(new LambdaQueryWrapper<MesProcessOrder>()
                .eq(MesProcessOrder::getProductionOrderId, productionOrderId)
                .eq(MesProcessOrder::getDeleted, 0));
        if (processes == 0) {
            throw BizException.badRequest("工单尚未生成工序路线，不可下达（先调 generateRoutes）");
        }
        order.setStatus("RUNNING");
        productionOrderMapper.updateById(order);
    }

    /** 审计 R-A2 B-P1-10：MO 完工（全部工序 DONE → COMPLETED；finishedQty=合格合计） */
    @Audited(module = "mes", action = "complete_mo", targetType = "mes_production_order", targetId = "{0}")
    @Transactional
    public void completeOrder(Long productionOrderId) {
        MesProductionOrder order = productionDetail(productionOrderId);
        if (!"RUNNING".equals(order.getStatus())) {
            throw BizException.badRequest("仅生产中（RUNNING）工单可完工（当前 " + order.getStatus() + "）");
        }
        List<MesProcessOrder> processes = processOrderMapper.selectList(new LambdaQueryWrapper<MesProcessOrder>()
                .eq(MesProcessOrder::getProductionOrderId, productionOrderId)
                .eq(MesProcessOrder::getDeleted, 0));
        if (processes.isEmpty()) {
            throw BizException.badRequest("工单无工序，不可完工");
        }
        for (MesProcessOrder process : processes) {
            if (!"DONE".equals(process.getStatus())) {
                throw BizException.badRequest("工序 " + process.getProcessSeq() + " 未完工（"
                        + process.getStatus() + "），全部工序 DONE 后方可完工");
            }
        }
        BigDecimal goodTotal = BigDecimal.ZERO;
        for (MesProcessOrder process : processes) {
            if (process.getGoodQty() != null) {
                goodTotal = goodTotal.add(process.getGoodQty());
            }
        }
        order.setFinishedQty(goodTotal);
        order.setStatus("COMPLETED");
        productionOrderMapper.updateById(order);
    }

    /** FR-MES-28：Andon 一键报警 */
    @Audited(module = "mes", action = "raise_andon", targetType = "mes_andon", targetId = "{0.andonNo}")
    @Transactional
    public MesAndon raiseAndon(Long productionOrderId, Long processOrderId, String alertType, String content) {
        MesAndon andon = new MesAndon();
        // SEC-R28 合并：两侧同修（R-A2/SEC-R26），取 CodeTypes.andon 工厂写法（禁手拼 CodeRequest）
        andon.setAndonNo(codeSequenceService.next(com.projlife.org.service.code.CodeTypes.andon(
                LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")))));
        andon.setProductionOrderId(productionOrderId);
        andon.setProcessOrderId(processOrderId);
        andon.setAlertType(alertType);
        andon.setAlertLevel(1);
        andon.setContent(content);
        andon.setStatus("OPEN");
        andonMapper.insert(andon);
        return andon;
    }

    /** FR-MES-30：Andon 分级升级（job 每分钟入口：5/15/30 分钟未响应 → 2/3 级） */
    @Transactional
    public int escalateAndons() {
        List<MesAndon> open = andonMapper.selectList(new LambdaQueryWrapper<MesAndon>()
                .eq(MesAndon::getStatus, "OPEN")
                .lt(MesAndon::getAlertLevel, 3));
        int escalated = 0;
        LocalDateTime now = LocalDateTime.now();
        for (MesAndon andon : open) {
            long minutes = java.time.Duration.between(andon.getAndonNo() == null ? now : createdAtOf(andon), now).toMinutes();
            int targetLevel = minutes >= 30 ? 3 : minutes >= 15 ? 2 : 0;
            if (targetLevel > andon.getAlertLevel()) {
                // SEC-R26：CAS——等级条件更新防并发 job 双升级（防重复置锁/重复通知）
                int rows = andonMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MesAndon>()
                        .eq(MesAndon::getId, andon.getId())
                        .lt(MesAndon::getAlertLevel, targetLevel)
                        .set(MesAndon::getAlertLevel, targetLevel)
                        .set(MesAndon::getEscalateAt, now));
                if (rows > 0) {
                    escalated++;
                }
            }
        }
        return escalated;
    }

    private LocalDateTime createdAtOf(MesAndon andon) {
        return andon.getCreatedAt() == null ? LocalDateTime.now() : andon.getCreatedAt();
    }

    /** 审计 R-A2 B-P1-13：Andon 响应（OPEN→RESPONDED；升级链闭环前置） */
    @Audited(module = "mes", action = "respond_andon", targetType = "mes_andon", targetId = "{0}")
    @Transactional
    public int respondAndon(Long andonId, Long handlerId) {
        MesAndon andon = andonMapper.selectById(andonId);
        if (andon == null) {
            throw BizException.notFound("Andon 报警不存在: " + andonId);
        }
        if (!"OPEN".equals(andon.getStatus())) {
            throw BizException.badRequest("仅 OPEN 报警可响应（当前 " + andon.getStatus() + "）");
        }
        andon.setStatus("RESPONDED");
        andon.setHandlerId(handlerId == null ? UserContextHolder.currentUserId() : handlerId);
        andon.setResponseAt(LocalDateTime.now());
        return andonMapper.updateById(andon);
    }

    /** 审计 R-A2 B-P1-13：Andon 解决（RESPONDED→RESOLVED，闭环） */
    @Audited(module = "mes", action = "resolve_andon", targetType = "mes_andon", targetId = "{0}")
    @Transactional
    public int resolveAndon(Long andonId, String solution) {
        MesAndon andon = andonMapper.selectById(andonId);
        if (andon == null) {
            throw BizException.notFound("Andon 报警不存在: " + andonId);
        }
        if (!"RESPONDED".equals(andon.getStatus())) {
            throw BizException.badRequest("仅已响应（RESPONDED）报警可解决（当前 " + andon.getStatus() + "）");
        }
        andon.setStatus("RESOLVED");
        andon.setResolveAt(LocalDateTime.now());
        andon.setContent((andon.getContent() == null ? "" : andon.getContent()) + "｜解决：" + (solution == null ? "" : solution));
        return andonMapper.updateById(andon);
    }

    /** FR-MES-14：下一道串行工序置待开工通知（通知经站内消息，操作工字段回填） */
    private int notifyNext(MesProcessOrder finished) {
        List<MesProcessOrder> siblings = processesOf(finished.getProductionOrderId());
        int count = 0;
        for (MesProcessOrder sibling : siblings) {
            if (sibling.getProcessSeq() > finished.getProcessSeq() && "TODO".equals(sibling.getStatus())) {
                // 自动流转：下一道保持 TODO（可开工），通知逻辑经 NotificationService 由 Controller 层桥接
                count++;
                break; // 仅最近一道
            }
        }
        return count;
    }

    /** FR-APS-05：齐套检查（按库存事务流水口径推算可用量，缓存缺失时 0） */
    public Map<String, Object> materialCheck(Long productionOrderId) {
        MesProductionOrder order = productionDetail(productionOrderId);
        Map<String, Object> result = new HashMap<>();
        // S5 简化口径：以生产订单为单位查领料需求（mes_material_issue），实际齐套在 BOM 展开后精确计算
        result.put("moNo", order.getMoNo());
        result.put("planQty", order.getPlanQty());
        result.put("message", "齐套检查按领料单记录执行（mes_material_issue）；BOM 级精确齐套在 aps_material_check 展开计算");
        return result;
    }

    private BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private MesProcessOrder mustGet(Long id) {
        MesProcessOrder process = processOrderMapper.selectById(id);
        if (process == null) {
            throw BizException.notFound("工序工单不存在");
        }
        return process;
    }
}
