package com.projlife.scm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.mdm.entity.MdSupplier;
import com.projlife.mdm.mapper.MdSupplierMapper;
import com.projlife.org.service.audit.Audited;
import com.projlife.org.service.code.CodeSequenceService;
import com.projlife.scm.entity.ScmPurchaseOrder;
import com.projlife.scm.entity.ScmPurchaseOrderItem;
import com.projlife.scm.entity.ScmPurchaseRequirement;
import com.projlife.scm.entity.ScmSupplierOnboarding;
import com.projlife.scm.mapper.ScmPurchaseOrderItemMapper;
import com.projlife.scm.mapper.ScmPurchaseOrderMapper;
import com.projlife.scm.mapper.ScmPurchaseRequirementMapper;
import com.projlife.scm.mapper.ScmSupplierOnboardingMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 供应链（07 册 §2）：供应商五阶准入（BR-SCM-01）、采购需求四来源、采购订单（价格脱敏 BR-SCM-03）。
 */
@Service
public class ScmService {

    /** 五阶顺序 */
    private static final List<String> STAGES = List.of(
            "REGISTERED", "QUALIFIED", "VISITED", "SAMPLED", "APPROVED");

    private final ScmSupplierOnboardingMapper onboardingMapper;
    private final MdSupplierMapper supplierMapper;
    private final ScmPurchaseRequirementMapper requirementMapper;
    private final ScmPurchaseOrderMapper orderMapper;
    private final ScmPurchaseOrderItemMapper orderItemMapper;
    private final CodeSequenceService codeSequenceService;

    public ScmService(ScmSupplierOnboardingMapper onboardingMapper, MdSupplierMapper supplierMapper,
                      ScmPurchaseRequirementMapper requirementMapper, ScmPurchaseOrderMapper orderMapper,
                      ScmPurchaseOrderItemMapper orderItemMapper, CodeSequenceService codeSequenceService) {
        this.onboardingMapper = onboardingMapper;
        this.supplierMapper = supplierMapper;
        this.requirementMapper = requirementMapper;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.codeSequenceService = codeSequenceService;
    }

    // ---------- 供应商准入 ----------

    public ScmSupplierOnboarding onboardingOf(Long supplierId) {
        return onboardingMapper.selectOne(new LambdaQueryWrapper<ScmSupplierOnboarding>()
                .eq(ScmSupplierOnboarding::getSupplierId, supplierId)
                .last("LIMIT 1"));
    }

    /**
     * 供应商台账（SPRINT-UID-R20 补列表端点：前端 Supplier.vue 一直调
     * GET /scm/suppliers 但后端从未提供——反向断链修复）。
     */
    public com.projlife.common.api.PageResp<com.projlife.mdm.entity.MdSupplier> suppliers(
            com.projlife.common.api.PageReq pageReq, String status, String keyword) {
        LambdaQueryWrapper<com.projlife.mdm.entity.MdSupplier> wrapper =
                new LambdaQueryWrapper<com.projlife.mdm.entity.MdSupplier>()
                        .orderByDesc(com.projlife.mdm.entity.MdSupplier::getId);
        if (status != null && !status.isEmpty()) {
            wrapper.eq(com.projlife.mdm.entity.MdSupplier::getStatus, status);
        }
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.like(com.projlife.mdm.entity.MdSupplier::getSupplierName, keyword);
        }
        Page<com.projlife.mdm.entity.MdSupplier> page = supplierMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        com.projlife.common.api.PageResp<com.projlife.mdm.entity.MdSupplier> resp =
                new com.projlife.common.api.PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    /** FR-SCM-01：注册（建准入档案） */
    @Audited(module = "scm", action = "register_supplier", targetType = "scm_supplier_onboarding", targetId = "{0.supplierId}")
    @Transactional
    public Long register(Long supplierId) {
        if (onboardingOf(supplierId) != null) {
            throw BizException.badRequest("该供应商已有准入档案");
        }
        ScmSupplierOnboarding onboarding = new ScmSupplierOnboarding();
        onboarding.setSupplierId(supplierId);
        onboarding.setCurrentStage("REGISTERED");
        onboarding.setStageStatus("PASSED");
        onboarding.setApplyBy(UserContextHolder.currentUserId());
        try {
            onboardingMapper.insert(onboarding);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            // SEC-R27：并发注册撞 uniq_onboarding_supplier——回原文案（查后插竞态窗口消除）
            throw BizException.badRequest("该供应商已有准入档案");
        }
        return onboarding.getId();
    }

    /** FR-SCM-02：五阶流转（上一阶通过才能进下一阶；REJECTED 可重新申请） */
    @Audited(module = "scm", action = "advance_stage", targetType = "scm_supplier_onboarding", targetId = "{0.supplierId}")
    @Transactional
    public ScmSupplierOnboarding advanceStage(Long supplierId, boolean passed, String auditResult) {
        ScmSupplierOnboarding onboarding = onboardingOf(supplierId);
        if (onboarding == null) {
            throw BizException.notFound("准入档案不存在，请先注册");
        }
        if (!passed) {
            // SEC-R26：CAS 驳回（仅五阶内可驳回，防驳回与推进并发互相回写）；REJECTED 终态幂等跳过
            int updated = onboardingMapper.update(null, new LambdaUpdateWrapper<ScmSupplierOnboarding>()
                    .eq(ScmSupplierOnboarding::getId, onboarding.getId())
                    .in(ScmSupplierOnboarding::getCurrentStage, STAGES)
                    .set(ScmSupplierOnboarding::getCurrentStage, "REJECTED")
                    .set(ScmSupplierOnboarding::getStageStatus, "FAILED")
                    .set(ScmSupplierOnboarding::getAuditResult, auditResult));
            if (updated == 0) {
                onboardingMapper.updateById(onboarding);
            }
            onboarding.setStageStatus("FAILED");
            onboarding.setCurrentStage("REJECTED");
            onboarding.setAuditResult(auditResult);
            return onboarding;
        }
        int idx = STAGES.indexOf(onboarding.getCurrentStage());
        if (idx < 0 || idx >= STAGES.size() - 1) {
            throw BizException.badRequest("当前阶段不可推进（" + onboarding.getCurrentStage() + "）");
        }
        String nextStage = STAGES.get(idx + 1);
        // SEC-R26：CAS 守卫（当前阶段→下一阶）——并发双推进只放行一次
        LambdaUpdateWrapper<ScmSupplierOnboarding> uw = new LambdaUpdateWrapper<ScmSupplierOnboarding>()
                .eq(ScmSupplierOnboarding::getId, onboarding.getId())
                .eq(ScmSupplierOnboarding::getCurrentStage, onboarding.getCurrentStage())
                .set(ScmSupplierOnboarding::getCurrentStage, nextStage)
                .set(ScmSupplierOnboarding::getStageStatus, "PASSED")
                .set(ScmSupplierOnboarding::getAuditResult, auditResult);
        if ("APPROVED".equals(nextStage)) {
            uw.set(ScmSupplierOnboarding::getFinalLevel, "QUALIFIED");
        }
        int updated = onboardingMapper.update(null, uw);
        if (updated == 0) {
            throw BizException.badRequest("当前阶段不可推进（" + onboarding.getCurrentStage() + "）");
        }
        onboarding.setCurrentStage(nextStage);
        onboarding.setStageStatus("PASSED");
        onboarding.setAuditResult(auditResult);
        if ("APPROVED".equals(nextStage)) {
            onboarding.setFinalLevel("QUALIFIED");
            // 准入完成 → md_supplier 置合格（SEC-R26：条件更新幂等落位，替代读-改-写整行覆盖）
            supplierMapper.update(null, new LambdaUpdateWrapper<MdSupplier>()
                    .eq(MdSupplier::getId, supplierId)
                    .ne(MdSupplier::getStatus, "QUALIFIED")
                    .set(MdSupplier::getStatus, "QUALIFIED"));
        }
        return onboarding;
    }

    /** BR-SCM-01：下单前校验准入 */
    public void assertApproved(Long supplierId) {
        ScmSupplierOnboarding onboarding = onboardingOf(supplierId);
        if (onboarding == null || !"APPROVED".equals(onboarding.getCurrentStage())) {
            throw BizException.of(5001, "供应商未完成准入，不得下单")
                    .with("blockCode", "BR-SCM-01");
        }
    }

    // ---------- 采购需求 ----------

    public PageResp<ScmPurchaseRequirement> requirements(PageReq pageReq, String status) {
        LambdaQueryWrapper<ScmPurchaseRequirement> wrapper = new LambdaQueryWrapper<ScmPurchaseRequirement>()
                .orderByDesc(ScmPurchaseRequirement::getId);
        if (status != null && !status.isEmpty()) {
            wrapper.eq(ScmPurchaseRequirement::getStatus, status);
        }
        Page<ScmPurchaseRequirement> page = requirementMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<ScmPurchaseRequirement> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    /** FR-SCM-11/12：采购需求（四来源；①③来源必挂项目） */
    @Audited(module = "scm", action = "create_requirement", targetType = "scm_purchase_requirement", targetId = "{0.reqNo}")
    @Transactional
    public Long createRequirement(ScmPurchaseRequirement requirement) {
        String sourceType = requirement.getSourceType();
        if (!"BOM_SHORTAGE".equals(sourceType) && !"SAFETY_STOCK".equals(sourceType)
                && !"MANUAL".equals(sourceType) && !"STOCK".equals(sourceType)) {
            throw BizException.badRequest("来源必须为四类之一（FR-SCM-11）");
        }
        if (("BOM_SHORTAGE".equals(sourceType) || "MANUAL".equals(sourceType))
                && requirement.getProjectId() == null) {
            throw BizException.badRequest("来源 " + sourceType + " 必挂项目（FR-SCM-12）");
        }
        if (requirement.getQty() == null || requirement.getQty().signum() <= 0) {
            throw BizException.badRequest("数量必须 >0");
        }
        requirement.setReqNo(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                "PR:" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM")),
                "PR-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM")) + "-", 4)));
        requirement.setStatus("OPEN");
        requirement.setRequesterId(UserContextHolder.currentUserId());
        requirementMapper.insert(requirement);
        return requirement.getId();
    }

    // ---------- 采购订单 ----------

    public PageResp<ScmPurchaseOrder> orders(PageReq pageReq, String status) {
        LambdaQueryWrapper<ScmPurchaseOrder> wrapper = new LambdaQueryWrapper<ScmPurchaseOrder>()
                .orderByDesc(ScmPurchaseOrder::getId);
        if (status != null && !status.isEmpty()) {
            wrapper.eq(ScmPurchaseOrder::getStatus, status);
        }
        Page<ScmPurchaseOrder> page = orderMapper.selectPage(
                new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        PageResp<ScmPurchaseOrder> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    public ScmPurchaseOrder getById(Long id) {
        return orderMapper.selectById(id);
    }

    public List<ScmPurchaseOrderItem> itemsOf(Long poId) {
        return orderItemMapper.selectList(new LambdaQueryWrapper<ScmPurchaseOrderItem>()
                .eq(ScmPurchaseOrderItem::getPoId, poId)
                .orderByAsc(ScmPurchaseOrderItem::getLineNo));
    }

    /** FR-SCM-15：创建 PO（合并需求；供应商必须 APPROVED，BR-SCM-01） */
    @Audited(module = "scm", action = "create_po", targetType = "scm_purchase_order", targetId = "{0.poNo}")
    @Transactional
    public Long createOrder(ScmPurchaseOrder order, List<ScmPurchaseOrderItem> items, List<Long> requirementIds) {
        assertApproved(order.getSupplierId());
        order.setPoNo(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                "PO:" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM")),
                "PO-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM")) + "-", 4)));
        order.setStatus("DRAFT");
        order.setBuyerId(UserContextHolder.currentUserId());
        BigDecimal total = BigDecimal.ZERO;
        int lineNo = 0;
        orderMapper.insert(order);
        for (ScmPurchaseOrderItem item : items) {
            item.setPoId(order.getId());
            item.setLineNo(++lineNo);
            if (item.getUnitPrice() != null && item.getQty() != null) {
                item.setAmount(item.getUnitPrice().multiply(item.getQty()));
                total = total.add(item.getAmount());
            }
            orderItemMapper.insert(item);
        }
        order.setTotalAmount(total);
        orderMapper.updateById(order);
        // 需求合并标记（FR-SCM-13）
        if (requirementIds != null) {
            for (Long reqId : requirementIds) {
                // SEC-R28 合并：dev R-A2 仅 OPEN 可并入 + SEC-R25 CAS 抢占合体——并发创建 PO 同一需求只并入一单
                ScmPurchaseRequirement requirement = requirementMapper.selectById(reqId);
                if (requirement == null) {
                    continue;
                }
                if (!"OPEN".equals(requirement.getStatus())) {
                    throw BizException.badRequest("采购需求 " + reqId + " 状态为 "
                            + requirement.getStatus() + "，仅 OPEN 可并入 PO（防重复采购）");
                }
                int updated = requirementMapper.update(null, new LambdaUpdateWrapper<ScmPurchaseRequirement>()
                        .eq(ScmPurchaseRequirement::getId, reqId)
                        .eq(ScmPurchaseRequirement::getStatus, "OPEN")
                        .set(ScmPurchaseRequirement::getStatus, "MERGED")
                        .set(ScmPurchaseRequirement::getMergePoId, order.getId()));
                if (updated == 0) {
                    throw BizException.badRequest("采购需求 " + reqId + " 已并入其他采购单，不可重复合并");
                }
            }
        }
        return order.getId();
    }

    /** 审计 R-A2 B-P0-3：PO 到货登记（行 receivedQty 累加；全部行齐→RECEIVED，部分→PARTIAL，E-34 生命周期） */
    @Audited(module = "scm", action = "receive_po", targetType = "scm_purchase_order", targetId = "{0}")
    @Transactional
    public Map<String, Object> receive(Long poId, Map<Long, java.math.BigDecimal> lineReceived) {
        ScmPurchaseOrder order = orderMapper.selectById(poId);
        if (order == null) {
            throw BizException.notFound("采购订单不存在");
        }
        if (!"DISPATCHED".equals(order.getStatus()) && !"PARTIAL".equals(order.getStatus())) {
            throw BizException.badRequest("仅已下发（DISPATCHED）/部分到货（PARTIAL）可登记到货（当前 "
                    + order.getStatus() + "，E-34）");
        }
        List<ScmPurchaseOrderItem> items = orderItemMapper.selectList(new LambdaQueryWrapper<ScmPurchaseOrderItem>()
                .eq(ScmPurchaseOrderItem::getPoId, poId).orderByAsc(ScmPurchaseOrderItem::getLineNo));
        if (items.isEmpty()) {
            throw BizException.badRequest("采购订单无明细行");
        }
        boolean allFull = true;
        BigDecimal receivedTotal = java.math.BigDecimal.ZERO;
        for (ScmPurchaseOrderItem item : items) {
            java.math.BigDecimal recv = lineReceived == null ? null : lineReceived.get(item.getId());
            if (recv != null && recv.signum() != 0) {
                if (recv.signum() < 0) {
                    throw BizException.badRequest("到货数量必须 ≥0（行 " + item.getLineNo() + "）");
                }
                java.math.BigDecimal newReceived = nz(item.getReceivedQty()).add(recv);
                if (newReceived.subtract(item.getQty()).signum() > 0) {
                    throw BizException.badRequest("行 " + item.getLineNo() + " 超收：已收 "
                            + nz(item.getReceivedQty()) + " + 本次 " + recv + " > 订单 " + item.getQty());
                }
                item.setReceivedQty(newReceived);
                item.setStatus(newReceived.compareTo(item.getQty()) >= 0 ? "RECEIVED" : "PARTIAL");
                orderItemMapper.updateById(item);
            }
            if (nz(item.getReceivedQty()).compareTo(item.getQty()) < 0) {
                allFull = false;
            }
            receivedTotal = receivedTotal.add(nz(item.getReceivedQty()));
        }
        order.setStatus(allFull ? "RECEIVED" : "PARTIAL");
        orderMapper.updateById(order);
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("poStatus", order.getStatus());
        result.put("receivedTotal", receivedTotal);
        result.put("allFull", allFull);
        return result;
    }

    /** 审计 R-A2 B-P0-3：PO 关闭（到货完成或尾差放弃；入后续闭环由采购入库事务回写 T+） */
    @Audited(module = "scm", action = "close_po", targetType = "scm_purchase_order", targetId = "{0}")
    @Transactional
    public void close(Long poId, String closeReason) {
        ScmPurchaseOrder order = orderMapper.selectById(poId);
        if (order == null) {
            throw BizException.notFound("采购订单不存在");
        }
        if (!"DISPATCHED".equals(order.getStatus()) && !"PARTIAL".equals(order.getStatus())
                && !"RECEIVED".equals(order.getStatus())) {
            throw BizException.badRequest("仅 DISPATCHED/PARTIAL/RECEIVED 可关闭（当前 " + order.getStatus() + "，E-34）");
        }
        if (closeReason == null || closeReason.length() < 4) {
            throw BizException.badRequest("关闭原因必填（≥4 字，尾差/放弃须留痕）");
        }
        order.setStatus("CLOSED");
        orderMapper.updateById(order);
    }

    /** FR-SCM-17 + BR-SCM-02：下发（此后不可改供应商与单价） */
    @Audited(module = "scm", action = "dispatch_po", targetType = "scm_purchase_order", targetId = "{0}")
    @Transactional
    public void dispatch(Long poId) {
        ScmPurchaseOrder order = orderMapper.selectById(poId);
        if (order == null) {
            throw BizException.notFound("采购订单不存在");
        }
        if (!"DRAFT".equals(order.getStatus())) {
            throw BizException.badRequest("仅草稿可下发（BR-SCM-02 下发后不可改）");
        }
        // SEC-R26：CAS 守卫（DRAFT→DISPATCHED）——并发重复下发只放行一次
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<ScmPurchaseOrder>()
                .eq(ScmPurchaseOrder::getId, poId)
                .eq(ScmPurchaseOrder::getStatus, "DRAFT")
                .set(ScmPurchaseOrder::getStatus, "DISPATCHED")
                .set(ScmPurchaseOrder::getDispatchedAt, LocalDateTime.now()));
        if (rows == 0) {
            throw BizException.badRequest("仅草稿可下发（BR-SCM-02 下发后不可改）");
        }
    }

    /** null→ZERO（审计 R-A2 引入：到货累加空安全） */
    private java.math.BigDecimal nz(java.math.BigDecimal v) {
        return v == null ? java.math.BigDecimal.ZERO : v;
    }
}
