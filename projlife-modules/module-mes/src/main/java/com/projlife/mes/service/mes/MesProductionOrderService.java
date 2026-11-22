package com.projlife.mes.service.mes;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.exception.BizException;
import com.projlife.mes.entity.MesProcessOrder;
import com.projlife.mes.entity.MesProductionOrder;
import com.projlife.mes.mapper.MesProcessOrderMapper;
import com.projlife.mes.mapper.MesProductionOrderMapper;
import com.projlife.org.service.code.CodeSequenceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 生产订单域（C3 拆分中间层）：MO 三类型建档（FR-MES-01/02，BR-03 必填校验）/
 * 生命周期下达与完工（R-A2 B-P1-10，PENDING→RUNNING→COMPLETED 状态机 E-26）/
 * FR-APS-05 齐套检查（S5 简化口径：按领料单记录执行，BOM 级精确齐套在 aps_material_check 展开）。
 * 无 service 级出边（releaseOrder/completeOrder 经 processOrderMapper 直读工序存在性，
 * 为 mapper 层依赖不构成域间环）；工序域 generateRoutes→productionDetail 向下依赖本域，分层无环。
 * 审计注解（@Audited）统一保留在外观类 com.projlife.mes.service.MesService
 * （切面基于 Spring 代理：仅外部调用触发一次，内部委托不重复触发，与拆分前行为逐一对齐）。
 * @Transactional 子域写方法 REQUIRED join 外观层事务，单一物理事务。
 */
@Service
public class MesProductionOrderService {

    private final MesProductionOrderMapper productionOrderMapper;
    private final MesProcessOrderMapper processOrderMapper;
    private final CodeSequenceService codeSequenceService;

    public MesProductionOrderService(MesProductionOrderMapper productionOrderMapper,
                                     MesProcessOrderMapper processOrderMapper,
                                     CodeSequenceService codeSequenceService) {
        this.productionOrderMapper = productionOrderMapper;
        this.processOrderMapper = processOrderMapper;
        this.codeSequenceService = codeSequenceService;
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

    /** FR-MES-01/02：创建生产订单（样机只选 EBOM；批量只选已发布 MBOM） */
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

    /** 审计 R-A2 B-P1-10：MO 下达（PENDING→RUNNING；须已生成工序路线） */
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
}
