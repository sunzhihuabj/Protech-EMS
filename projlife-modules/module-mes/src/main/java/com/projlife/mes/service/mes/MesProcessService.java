package com.projlife.mes.service.mes;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.mes.entity.MesProcessOrder;
import com.projlife.mes.entity.MesProcessReport;
import com.projlife.mes.entity.MesProductionOrder;
import com.projlife.mes.mapper.MesProcessOrderMapper;
import com.projlife.mes.mapper.MesProcessReportMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 工序域（C3 拆分上层）：FR-MES-03/08 工序路由自动生成（WS-{MO后6位}-{2位}）/
 * FR-MES-12 开工前置校验（串行前道必须 DONE，SEC-R26 CAS TODO→DOING）/
 * FR-MES-13/14/15 完工报工（数量校验 + 分量非负 + 自动流转 + 报检，三处 SEC-R26 CAS）/
 * FR-MES-16 检验放行（PASS→DONE / REJECT→LOCKED 并触发质量类 Andon）。
 * 依赖两条向下边分层无环：generateRoutes→{@link MesProductionOrderService}#productionDetail（读 MO 域）、
 * qcRelease→{@link MesAndonService}#raiseAndon（Andon 基础域），均为向基础层的单向依赖，无上溯边。
 * 审计注解（@Audited）统一保留在外观类 com.projlife.mes.service.MesService
 * （切面基于 Spring 代理：仅外部调用触发一次；qcRelease 内部委托 raiseAndon 不新增审计记录，
 * 与拆分前"类内自调用绕过代理"行为逐一对齐，审计触发行为零变化）。
 * @Transactional 子域写方法 REQUIRED join 外观层事务，单一物理事务。
 */
@Service
public class MesProcessService {

    private final MesProcessOrderMapper processOrderMapper;
    private final MesProcessReportMapper reportMapper;
    private final MesProductionOrderService productionOrderService;
    private final MesAndonService andonService;

    public MesProcessService(MesProcessOrderMapper processOrderMapper, MesProcessReportMapper reportMapper,
                             MesProductionOrderService productionOrderService, MesAndonService andonService) {
        this.processOrderMapper = processOrderMapper;
        this.reportMapper = reportMapper;
        this.productionOrderService = productionOrderService;
        this.andonService = andonService;
    }

    public List<MesProcessOrder> processesOf(Long productionOrderId) {
        return processOrderMapper.selectList(new LambdaQueryWrapper<MesProcessOrder>()
                .eq(MesProcessOrder::getProductionOrderId, productionOrderId)
                .orderByAsc(MesProcessOrder::getProcessSeq));
    }

    /** FR-MES-03/08：按工序序列生成工序工单（S3 工艺路线的步骤传入；WS-{MO后6位}-{2位}） */
    @Transactional
    public int generateRoutes(Long productionOrderId, List<String[]> steps, List<BigDecimal> standardHours) {
        MesProductionOrder order = productionOrderService.productionDetail(productionOrderId);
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
            andonService.raiseAndon(process.getProductionOrderId(), processOrderId, "QUALITY",
                    "检验不合格锁定：" + rejectReason);
        }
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
