package com.projlife.mes.service;

import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.mes.entity.MesAndon;
import com.projlife.mes.entity.MesProcessOrder;
import com.projlife.mes.entity.MesProductionOrder;
import com.projlife.mes.service.mes.MesAndonService;
import com.projlife.mes.service.mes.MesProcessService;
import com.projlife.mes.service.mes.MesProductionOrderService;
import com.projlife.org.service.audit.Audited;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 生产与工序外观服务（C3 拆分第四刀，模式=BidService/BomService）：对外契约零变化，
 * 内部委托三个子域（com.projlife.mes.service.mes 包）。状态机 E-26：TODO→DOING→WAIT_QC→DONE / LOCKED（02 册 §7.5）。
 * <ul>
 *   <li>{@link MesAndonService} Andon 报警域：FR-MES-28 一键报警（andon 编码引擎）/FR-MES-30 分级升级
 *       （SEC-R26 CAS）/响应与解决闭环（基础层：仅依赖 andonMapper + 编码服务，无 service 级出边）</li>
 *   <li>{@link MesProductionOrderService} 生产订单域：FR-MES-01/02 MO 三类型建档/FR-MES-03 生命周期
 *       下达与完工（R-A2 B-P1-10）/FR-APS-05 齐套检查（S5 简化口径）</li>
 *   <li>{@link MesProcessService} 工序域：FR-MES-03/08 路由生成/FR-MES-12 开工（SEC-R26 CAS）/
 *       FR-MES-13/14/15 完工报工（三 CAS + 自动流转）/FR-MES-16 检验放行（REJECT→锁定触发 Andon）</li>
 * </ul>
 * 依赖分层无环：Andon（基础层，0 出边）与 ProductionOrder（中间层，0 出边）← Process（上层，
 * 两条向下边 generateRoutes→productionDetail、qcRelease→raiseAndon），拓扑序无上溯边。
 * @Audited 10 处统一保留在本外观层（审计切面基于 Spring 代理：仅外部调用触发一次；
 * 子域之间互调——如 qcRelease→raiseAndon——不新增审计记录，与拆分前"类内自调用绕过代理"
 * 的审计触发行为逐一对齐，零变化）。
 * @Transactional 外观与子域双层 REQUIRED join，单一物理事务。
 * 调用点零改动：MesController 15 处 / QmsService.qcRelease 均经本外观签名不变委托。
 */
@Service
public class MesService {

    private final MesProductionOrderService productionOrderService;
    private final MesProcessService processService;
    private final MesAndonService andonService;

    public MesService(MesProductionOrderService productionOrderService, MesProcessService processService,
                      MesAndonService andonService) {
        this.productionOrderService = productionOrderService;
        this.processService = processService;
        this.andonService = andonService;
    }

    // ---------- 生产订单查询（FR-MES-01） ----------

    public PageResp<MesProductionOrder> page(PageReq pageReq, String status) {
        return productionOrderService.page(pageReq, status);
    }

    public MesProductionOrder productionDetail(Long id) {
        return productionOrderService.productionDetail(id);
    }

    // ---------- 工序查询（FR-MES-03） ----------

    public List<MesProcessOrder> processesOf(Long productionOrderId) {
        return processService.processesOf(productionOrderId);
    }

    // ---------- MO 建档 / 路由生成（FR-MES-01/02/03） ----------

    /** FR-MES-01/02：创建生产订单（样机只选 EBOM；批量只选已发布 MBOM） */
    @Audited(module = "mes", action = "create_mo", targetType = "mes_production_order", targetId = "{0.moNo}")
    @Transactional
    public Long createProductionOrder(MesProductionOrder order) {
        return productionOrderService.createProductionOrder(order);
    }

    /** FR-MES-03/08：按工序序列生成工序工单（S3 工艺路线的步骤传入；WS-{MO后6位}-{2位}） */
    @Audited(module = "mes", action = "generate_routes", targetType = "mes_process_order", targetId = "{0}")
    @Transactional
    public int generateRoutes(Long productionOrderId, List<String[]> steps, List<BigDecimal> standardHours) {
        return processService.generateRoutes(productionOrderId, steps, standardHours);
    }

    // ---------- 开工 / 报工 / 报检（FR-MES-12/13/14/15/16） ----------

    /** FR-MES-12 + FR-MES-10：开工——串行前置必须 DONE */
    @Audited(module = "mes", action = "start_process", targetType = "mes_process_order", targetId = "{0}")
    @Transactional
    public void startProcess(Long processOrderId) {
        processService.startProcess(processOrderId);
    }

    /** FR-MES-13/14/15：完工报工——数量校验 + 自动流转 + 报检 */
    @Audited(module = "mes", action = "finish_process", targetType = "mes_process_order", targetId = "{0}")
    @Transactional
    public Map<String, Object> finishProcess(Long processOrderId, BigDecimal goodQty, BigDecimal defectQty,
                                             BigDecimal scrapQty, BigDecimal workHours, String note) {
        return processService.finishProcess(processOrderId, goodQty, defectQty, scrapQty, workHours, note);
    }

    /** FR-MES-16：检验放行（PASS→DONE；REJECT→回 DOING 或锁定 MRB） */
    @Audited(module = "mes", action = "qc_release", targetType = "mes_process_order", targetId = "{0}")
    @Transactional
    public void qcRelease(Long processOrderId, boolean passed, String rejectReason) {
        processService.qcRelease(processOrderId, passed, rejectReason);
    }

    // ---------- MO 生命周期（审计 R-A2 B-P1-10） ----------

    /** 审计 R-A2 B-P1-10：MO 下达（PENDING→RUNNING；须已生成工序路线） */
    @Audited(module = "mes", action = "release_mo", targetType = "mes_production_order", targetId = "{0}")
    @Transactional
    public void releaseOrder(Long productionOrderId) {
        productionOrderService.releaseOrder(productionOrderId);
    }

    /** 审计 R-A2 B-P1-10：MO 完工（全部工序 DONE → COMPLETED；finishedQty=合格合计） */
    @Audited(module = "mes", action = "complete_mo", targetType = "mes_production_order", targetId = "{0}")
    @Transactional
    public void completeOrder(Long productionOrderId) {
        productionOrderService.completeOrder(productionOrderId);
    }

    // ---------- Andon（FR-MES-26/28/30，审计 R-A2 B-P1-13） ----------

    /** FR-MES-28：Andon 一键报警 */
    @Audited(module = "mes", action = "raise_andon", targetType = "mes_andon", targetId = "{0.andonNo}")
    @Transactional
    public MesAndon raiseAndon(Long productionOrderId, Long processOrderId, String alertType, String content) {
        return andonService.raiseAndon(productionOrderId, processOrderId, alertType, content);
    }

    /** FR-MES-30：Andon 分级升级（job 每分钟入口：5/15/30 分钟未响应 → 2/3 级） */
    @Transactional
    public int escalateAndons() {
        return andonService.escalateAndons();
    }

    /** 审计 R-A2 B-P1-13：Andon 响应（OPEN→RESPONDED；升级链闭环前置） */
    @Audited(module = "mes", action = "respond_andon", targetType = "mes_andon", targetId = "{0}")
    @Transactional
    public int respondAndon(Long andonId, Long handlerId) {
        return andonService.respondAndon(andonId, handlerId);
    }

    /** 审计 R-A2 B-P1-13：Andon 解决（RESPONDED→RESOLVED，闭环） */
    @Audited(module = "mes", action = "resolve_andon", targetType = "mes_andon", targetId = "{0}")
    @Transactional
    public int resolveAndon(Long andonId, String solution) {
        return andonService.resolveAndon(andonId, solution);
    }

    // ---------- 齐套检查（FR-APS-05） ----------

    /** FR-APS-05：齐套检查（按库存事务流水口径推算可用量，缓存缺失时 0） */
    public Map<String, Object> materialCheck(Long productionOrderId) {
        return productionOrderService.materialCheck(productionOrderId);
    }
}
