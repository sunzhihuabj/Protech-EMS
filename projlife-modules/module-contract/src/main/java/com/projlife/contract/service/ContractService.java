package com.projlife.contract.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.projlife.common.api.PageReq;
import com.projlife.common.api.PageResp;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import com.projlife.contract.entity.CtContract;
import com.projlife.contract.entity.CtContractPaymentPlan;
import com.projlife.contract.mapper.CtContractMapper;
import com.projlife.contract.mapper.CtContractPaymentPlanMapper;
import com.projlife.mdm.api.MdmApi;
import com.projlife.mdm.entity.MdLegalEntity;
import com.projlife.mdm.mapper.MdLegalEntityMapper;
import com.projlife.org.service.audit.Audited;
import com.projlife.org.service.code.CodeSequenceService;
import com.projlife.common.util.BusinessLogHelper;
import com.projlife.org.service.code.CodeTypes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 合同全生命周期（04 册 §3：FR-CT-01~04、12~20、21~23）。
 * 状态机按 02 册 §7.1：DRAFT→REVIEWED(BR-01)→SIGNED(用印)→PERFORMING(建档)。
 * 卡点：BR-01 评审必须带项目编码；BR-02 超期未建档冻结开票。
 */
@Service
public class ContractService {

    /** 26 要素（FR-CT-21/22）：A 基本信息 7 / B 商务 6 / C 履约 6 / D 管理 7 */
    private static final String[] FILING_ELEMENTS = {
            "contractName", "counterpartyId", "amount", "nature", "businessType", "taxRate", "legalEntityId",
            "paymentTerms", "signDate", "effectiveDate", "warrantyMonths", "copyCount", "currency",
            "deliveryAddr", "contact", "phone", "acceptanceClause", "deliveryDate", "performStart",
            "performEnd", "handlerId", "reviewerId", "originalFileId", "partyA", "partyB", "legacyNo"
    };

    private final CtContractMapper contractMapper;
    private final CtContractPaymentPlanMapper planMapper;
    private final com.projlife.contract.mapper.CtInvoiceMapper invoiceMapper;
    private final com.projlife.contract.mapper.CtReceiptMapper receiptMapper;
    private final MdLegalEntityMapper legalEntityMapper;
    private final CodeSequenceService codeSequenceService;
    private final MdmApi mdmApi;
    private final com.projlife.project.api.PrjApi prjApi;
    private final com.projlife.org.service.ApprovalService approvalService;
    private final ContractRelatedService contractRelatedService;
    private final com.projlife.security.auth.DataScopeGuard dataScopeGuard;
    @org.springframework.beans.factory.annotation.Value("${projlife.approval.enabled:false}")
    private boolean approvalEnabled;

    public ContractService(CtContractMapper contractMapper, CtContractPaymentPlanMapper planMapper,
                           com.projlife.contract.mapper.CtInvoiceMapper invoiceMapper,
                           com.projlife.contract.mapper.CtReceiptMapper receiptMapper,
                           MdLegalEntityMapper legalEntityMapper, CodeSequenceService codeSequenceService,
                           MdmApi mdmApi, com.projlife.project.api.PrjApi prjApi,
                           com.projlife.org.service.ApprovalService approvalService,
                           ContractRelatedService contractRelatedService,
                           com.projlife.security.auth.DataScopeGuard dataScopeGuard) {
        this.contractMapper = contractMapper;
        this.planMapper = planMapper;
        this.invoiceMapper = invoiceMapper;
        this.receiptMapper = receiptMapper;
        this.legalEntityMapper = legalEntityMapper;
        this.codeSequenceService = codeSequenceService;
        this.mdmApi = mdmApi;
        this.prjApi = prjApi;
        this.approvalService = approvalService;
        this.contractRelatedService = contractRelatedService;
        this.dataScopeGuard = dataScopeGuard;
    }

    public PageResp<CtContract> page(PageReq pageReq, String keyword, String status) {
        LambdaQueryWrapper<CtContract> wrapper = new LambdaQueryWrapper<CtContract>()
                .orderByDesc(CtContract::getId);
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.and(w -> w.like(CtContract::getContractName, keyword)
                    .or().like(CtContract::getContractNo, keyword));
        }
        if (status != null && !status.isEmpty()) {
            wrapper.eq(CtContract::getStatus, status);
        }
        Page<CtContract> page = contractMapper.selectPage(new Page<>(pageReq.getPageNum(), pageReq.getPageSize()), wrapper);
        // R32 P0-1：列表金额脱敏（无 view_price 逐行置 null，前端 maskedCols 渲染 ***）
        for (CtContract c : page.getRecords()) {
            maskPriceIfNoPerm(c);
        }
        PageResp<CtContract> resp = new PageResp<>();
        resp.setTotal(page.getTotal());
        resp.setPages(page.getPages());
        resp.setRecords(page.getRecords());
        return resp;
    }

    /** 按 ID 直查数据范围校验（SPRINT-SEC3：SELF/DEPT 档只能看自己/本部门的单据） */
    public CtContract detail(Long id) {
        CtContract contract = mustGet(id);
        dataScopeGuard.checkByOwner(contract.getCreatedBy());
        maskPriceIfNoPerm(contract);
        return contract;
    }

    /**
     * R32 P0-1（专家评审）：金额字段级脱敏在列表/详情存量端点收口——BR-06/A-07 唯一形态。
     * 无 contract:view_price 的调用方：amount/taxRate/paymentTerms 置 null（前端统一渲染 ***）。
     * 无登录态按 fail-safe 处理为脱敏（端点均 @RequirePermission，理论不达）。
     */
    private void maskPriceIfNoPerm(CtContract c) {
        com.projlife.common.context.LoginUser lu = UserContextHolder.get();
        boolean canViewPrice = lu != null && lu.getPermissions() != null
                && lu.getPermissions().contains("contract:view_price");
        if (!canViewPrice) {
            c.setAmount(null);
            c.setTaxRate(null);
            c.setPaymentTerms(null);
        }
    }

    /** 合同可见性断言（SPRINT-C）：子资源端点（risks/changes/dispatches/related/payment-plans）
     *  此前按合同 ID 直查子表绕过 detail 的守卫，统一先过本断言 */
    public void assertVisible(Long id) {
        dataScopeGuard.checkByOwner(mustGet(id).getCreatedBy());
    }

    /**
     * 合同摘要（R30：列表"摘要"按钮 → 一屏概述；字段级脱敏服务端收口）。
     * 脱敏口径（BR-06/A-07 唯一形态）：无 contract:view_price 的调用方，金额/税率/付款条款/
     * 累计开票/累计回款一律置 null + 顶层 masked=true，前端统一渲染 ***——不出现"有值但前端藏"的第二形态。
     * 履约/关联统计来自 ContractRelatedService 同源口径；审批态来自 ApprovalService。
     */
    public Map<String, Object> contractSummary(Long id) {
        CtContract c = mustGet(id);
        dataScopeGuard.checkByOwner(c.getCreatedBy());
        com.projlife.common.context.LoginUser lu = UserContextHolder.get();
        boolean canViewPrice = lu != null && lu.getPermissions() != null
                && lu.getPermissions().contains("contract:view_price");

        Map<String, Object> m = new java.util.LinkedHashMap<>();
        // A 基本信息（非敏感）
        m.put("contractNo", c.getContractNo());
        m.put("contractName", c.getContractName());
        m.put("nature", c.getNature());
        m.put("status", c.getStatus());
        m.put("partyA", c.getPartyA());
        m.put("partyB", c.getPartyB());
        m.put("currency", c.getCurrency());
        m.put("signDate", c.getSignDate());
        m.put("performStart", c.getPerformStart());
        m.put("performEnd", c.getPerformEnd());
        m.put("warrantyMonths", c.getWarrantyMonths());
        m.put("deliveryAddr", c.getDeliveryAddr());
        m.put("invoiceFrozen", c.getInvoiceFrozen());
        // B 商务条款（脱敏组：无权限全 null + masked）
        m.put("masked", !canViewPrice);
        if (canViewPrice) {
            m.put("amount", c.getAmount());
            m.put("taxRate", c.getTaxRate());
            m.put("paymentTerms", c.getPaymentTerms());
            java.math.BigDecimal invoiced = invoiceMapper.selectList(new LambdaQueryWrapper<com.projlife.contract.entity.CtInvoice>()
                            .eq(com.projlife.contract.entity.CtInvoice::getContractId, id)
                            .ne(com.projlife.contract.entity.CtInvoice::getStatus, "REJECTED"))
                    .stream().map(com.projlife.contract.entity.CtInvoice::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            java.math.BigDecimal received = receiptMapper.selectList(new LambdaQueryWrapper<com.projlife.contract.entity.CtReceipt>()
                            .eq(com.projlife.contract.entity.CtReceipt::getContractId, id)
                            .eq(com.projlife.contract.entity.CtReceipt::getStatus, "CONFIRMED"))
                    .stream().map(com.projlife.contract.entity.CtReceipt::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            m.put("invoicedSum", invoiced);
            m.put("receivedSum", received);
        } else {
            m.put("amount", null);
            m.put("taxRate", null);
            m.put("paymentTerms", null);
            m.put("invoicedSum", null);
            m.put("receivedSum", null);
        }
        // C 履约/关联统计（数量类非敏感，金额类随脱敏组）
        Map<String, Object> related = contractRelatedService.related(id);
        m.put("related", related);
        // D 审批态
        com.projlife.org.entity.SysApproval approval = approvalService.findByTarget("CONTRACT_REVIEW", id);
        if (approval != null) {
            Map<String, Object> ap = new java.util.LinkedHashMap<>();
            ap.put("approvalNo", approval.getApprovalNo());
            ap.put("status", approval.getStatus());
            ap.put("currentNode", approval.getCurrentNode());
            ap.put("totalNodes", approval.getTotalNodes());
            m.put("approval", ap);
        }
        return m;
    }

    /** 关联项目编码（评审提交前至少 1 个，BR-01） */
    public List<Long> linkedProjectIds(Long contractId) {
        return mdmApi.linkedProjectIds(contractId);
    }

    /** FR-CT-01/02/03/04：起草（性质联动校验 + 付款计划多条 + 关联项目） */
    @Audited(module = "contract", action = "create_contract", targetType = "ct_contract", targetId = "{0.contractName}")
    @Transactional
    public Long create(CtContract contract, List<CtContractPaymentPlan> plans, List<Long> projectIds) {
        validateDraft(contract);
        if (contract.getStatus() == null) {
            contract.setStatus("DRAFT");
        }
        contract.setHandlerId(UserContextHolder.currentUserId());
        contract.setInvoiceFrozen(0);
        contract.setAiExtracted(0);
        contractMapper.insert(contract);
        if (plans != null) {
            savePlans(contract.getId(), contract.getAmount(), plans);
        }
        linkProjects(contract.getId(), projectIds);
        return contract.getId();
    }

    private void validateDraft(CtContract contract) {
        if (contract.getContractName() == null || contract.getAmount() == null
                || contract.getSignDate() == null || contract.getEffectiveDate() == null
                || contract.getPaymentTerms() == null || contract.getTaxRate() == null) {
            throw BizException.badRequest("名称/金额/税率/付款条件/签订日/生效日为必填（FR-CT-01）");
        }
        if (contract.getAmount().signum() < 0) {
            throw BizException.badRequest("合同金额须 ≥0");
        }
        // MySQL strict（TEST-REPORT F3）：party_a/party_b/business_type 为 NOT NULL 无默认列
        if (contract.getPartyA() == null || contract.getPartyA().isEmpty()
                || contract.getPartyB() == null || contract.getPartyB().isEmpty()) {
            throw BizException.badRequest("甲乙方主体必填（partyA/partyB）");
        }
        if (contract.getBusinessType() == null || contract.getBusinessType().isEmpty()) {
            throw BizException.badRequest("业务类型必填（businessType：NEW/RENEW/...）");
        }
        if (!"XS".equals(contract.getNature()) && !"CG".equals(contract.getNature())
                && !"KJ".equals(contract.getNature())) {
            throw BizException.badRequest("合同性质必须为 XS/CG/KJ（FR-CT-02）");
        }
        if (contract.getLegalEntityId() == null) {
            throw BizException.badRequest("我方主体必填");
        }
    }

    @Transactional
    public void linkProjects(Long contractId, List<Long> projectIds) {
        if (projectIds == null) {
            return;
        }
        for (Long projectId : projectIds) {
            if (!mdmApi.projectActive(projectId)) {
                throw BizException.badRequest("项目档案不存在或已关闭：" + projectId + "（FR-CT-03 下拉选择，禁止手输）");
            }
            mdmApi.linkContract(projectId, contractId, "OTHER");
        }
    }

    /** 评审提交：BR-01 硬卡点——必须已关联至少 1 个项目编码（422 + blockCode）；审批流分支置 REVIEWING 防重复提交 */
    @Audited(module = "contract", action = "submit_review", targetType = "ct_contract", targetId = "{0}")
    @Transactional
    public void submitReview(Long id) {
        CtContract contract = mustGet(id);
        if (!"DRAFT".equals(contract.getStatus())) {
            throw BizException.badRequest("仅编辑中的合同可提交评审（02 册 §7.1）");
        }
        List<Long> projectIds = linkedProjectIds(id);
        if (projectIds.isEmpty()) {
            throw BizException.of(ErrorCode.BLOCKED, "合同评审必须关联项目编码")
                    .with("blockCode", "BR-01")
                    .with("suggestion", "请先建档取码")
                    .with("link", "/mdm/project/new");
        }
        if (approvalEnabled) {
            // R8 审批流：两级（工程主管 → 总经理），置 REVIEWING 中间态防重复提交（dev R-A1），末节点回调置 REVIEWED
            // SEC-R28 合并：SEC-R26 CAS 守卫保留——仅 DRAFT 可提交，并发提交只放行一次
            int rows = contractMapper.update(null, new LambdaUpdateWrapper<CtContract>()
                    .eq(CtContract::getId, id)
                    .eq(CtContract::getStatus, "DRAFT")
                    .set(CtContract::getStatus, "REVIEWING")
                    .set(CtContract::getReviewerId, UserContextHolder.currentUserId()));
            if (rows == 0) {
                throw BizException.badRequest("仅编辑中的合同可提交评审（02 册 §7.1）");
            }
            BusinessLogHelper.transition("合同", contract.getContractName(), "DRAFT", "REVIEWING", "R8 审批流");
            approvalService.submit("CONTRACT_REVIEW", id, contract.getContractName(),
                    List.of(new long[]{0, 4}, new long[]{0, 1}));
        } else {
            // 旧流程直达（测试兼容开关，生产置 projlife.approval.enabled=true）
            int rows = contractMapper.update(null, new LambdaUpdateWrapper<CtContract>()
                    .eq(CtContract::getId, id)
                    .eq(CtContract::getStatus, "DRAFT")
                    .set(CtContract::getStatus, "REVIEWED")
                    .set(CtContract::getReviewerId, UserContextHolder.currentUserId()));
            if (rows == 0) {
                throw BizException.badRequest("仅编辑中的合同可提交评审（02 册 §7.1）");
            }
            BusinessLogHelper.transition("合同", contract.getContractName(), "DRAFT", "REVIEWED", "旧直达流程");
        }
    }

    /** 审批流回调：监听 ApprovalCompletedEvent（Spring 事件解耦；通过 REVIEWING→REVIEWED / 驳回回 DRAFT 可重提） */
    @org.springframework.context.event.EventListener
    @Transactional
    public void onApprovalComplete(com.projlife.org.service.ApprovalCompletedEvent event) {
        if (!"CONTRACT_REVIEW".equals(event.getApprovalType())) return;
        CtContract contract = mustGet(event.getTargetId());
        if (!"REVIEWING".equals(contract.getStatus())) {
            return; // 审批期间单据被手工干预（如旧流程直达已 REVIEWED），以先到者为准
        }
        contract.setStatus(event.isApproved() ? "REVIEWED" : "DRAFT");
        if (!event.isApproved()) {
            contract.setReviewerId(null);
        }
        contractMapper.updateById(contract);
    }

    /** FR-CT-17/18：编号预览（不占号） */
    public String previewNo(CtContract contract) {
        MdLegalEntity entity = legalEntityMapper.selectById(contract.getLegalEntityId());
        String entityCode = entity == null ? "TLD" : entity.getEntityCode();
        CodeTypes.CodeRequest request = CodeTypes.contract(entityCode,
                String.valueOf(contract.getSignDate().getYear()), contract.getNature(), contract.getBusinessType());
        return request.getDisplayPrefix() + String.format("%04d", nextPreview(request));
    }

    private Long nextPreview(CodeTypes.CodeRequest request) {
        // 预览只读当前值（不加 1 也可能未初始化），展示"下一个将是"即可，占号只在用印时发生
        return codeSequenceService.peek(request) + 1;
    }

    /** FR-CT-17/19/20：用印登记——生成合同号（唯一取号点）、正本、建档时限 */
    @Audited(module = "contract", action = "seal_contract", targetType = "ct_contract", targetId = "{0}")
    @Transactional
    public CtContract seal(Long id, Integer copyCount) {
        CtContract contract = mustGet(id);
        if (!"REVIEWED".equals(contract.getStatus())) {
            throw BizException.badRequest("仅已评审合同可用印（02 册 §7.1）");
        }
        if (copyCount == null || copyCount < 1) {
            throw BizException.badRequest("正本份数 ≥1（FR-CT-19）");
        }
        MdLegalEntity entity = legalEntityMapper.selectById(contract.getLegalEntityId());
        String entityCode = entity == null ? "TLD" : entity.getEntityCode();
        String contractNo = codeSequenceService.next(CodeTypes.contract(entityCode,
                String.valueOf(contract.getSignDate().getYear()), contract.getNature(), contract.getBusinessType()));
        LocalDate filingDeadline = addBusinessDays(contract.getSignDate(), 3);
        // SEC-R26：CAS 守卫（REVIEWED→SIGNED，唯一取号点）——并发双用印只放行一次（落败方事务回滚，号段留空档可接受）
        int rows = contractMapper.update(null, new LambdaUpdateWrapper<CtContract>()
                .eq(CtContract::getId, id)
                .eq(CtContract::getStatus, "REVIEWED")
                .set(CtContract::getContractNo, contractNo)
                .set(CtContract::getCopyCount, copyCount)
                .set(CtContract::getStatus, "SIGNED")
                .set(CtContract::getFilingDeadline, filingDeadline));
        if (rows == 0) {
            throw BizException.badRequest("仅已评审合同可用印（02 册 §7.1）");
        }
        contract.setContractNo(contractNo);
        contract.setCopyCount(copyCount);
        contract.setStatus("SIGNED");
        contract.setFilingDeadline(filingDeadline);
        return contract;
    }

    /** 工作日顺延（跳过周六日；法定节假日表未建，记 A-12） */
    public static LocalDate addBusinessDays(LocalDate start, int days) {
        LocalDate date = start;
        int added = 0;
        while (added < days) {
            date = date.plusDays(1);
            if (date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY) {
                added++;
            }
        }
        return date;
    }

    /** FR-CT-21/22/23：建档备案——26 要素完整度必须 100%，完成后 filed_at + PERFORMING + 自动解冻 */
    @Audited(module = "contract", action = "filing_contract", targetType = "ct_contract", targetId = "{0}")
    @Transactional
    public Map<String, Object> filing(Long id, Map<String, Object> elements) {
        CtContract contract = mustGet(id);
        if (!"SIGNED".equals(contract.getStatus())) {
            throw BizException.badRequest("仅已签署合同可建档（02 册 §7.1）");
        }
        applyElements(contract, elements);
        List<String> missing = missingElements(contract);
        if (!missing.isEmpty()) {
            throw BizException.badRequest("档案完整度不足（FR-CT-22），缺失 " + missing.size() + " 项：" + String.join("、", missing));
        }
        // 26 要素回填先落库（状态字段不动，经下方 CAS 落位）
        contractMapper.updateById(contract);
        // SEC-R26：CAS 守卫（SIGNED→PERFORMING + filed_at + 自动解冻）——并发重复建档只放行一次
        java.time.LocalDateTime filedAt = java.time.LocalDateTime.now();
        int rows = contractMapper.update(null, new LambdaUpdateWrapper<CtContract>()
                .eq(CtContract::getId, id)
                .eq(CtContract::getStatus, "SIGNED")
                .set(CtContract::getFiledAt, filedAt)
                .set(CtContract::getStatus, "PERFORMING")
                .set(CtContract::getInvoiceFrozen, 0));
        if (rows == 0) {
            throw BizException.badRequest("仅已签署合同可建档（02 册 §7.1）");
        }
        contract.setFiledAt(filedAt);
        contract.setStatus("PERFORMING");
        contract.setInvoiceFrozen(0);

        // FR-PRJ-01 自动立项：合同建档即生成执行项目（120 天默认工期，A-15）
        Long prjId = null;
        try {
            List<Long> linkedProjects = mdmApi.linkedProjectIds(contract.getId());
            if (!linkedProjects.isEmpty()) {
                prjId = prjApi.autoCreateFromContract(linkedProjects.get(0), contract.getId(),
                        contract.getContractName(), contract.getSignDate(), 120);
            }
        } catch (Exception ex) {
            // 立项失败不阻断建档（可由 PMO 手工立项补齐），记日志追踪
            org.slf4j.LoggerFactory.getLogger(ContractService.class)
                    .warn("自动立项失败 contractId={}", contract.getId(), ex);
        }

        Map<String, Object> result = new java.util.HashMap<>();
        result.put("filedAt", contract.getFiledAt());
        result.put("completeness", "100%");
        result.put("autoProjectId", prjId);
        return result;
    }

    /** 完整度计算（FR-CT-22）：已填必填 ÷ 26 */
    public Map<String, Object> completeness(CtContract contract) {
        List<String> missing = missingElements(contract);
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("total", FILING_ELEMENTS.length);
        result.put("filled", FILING_ELEMENTS.length - missing.size());
        result.put("missing", missing);
        result.put("ratio", (double) (FILING_ELEMENTS.length - missing.size()) / FILING_ELEMENTS.length);
        return result;
    }

    private List<String> missingElements(CtContract c) {
        List<String> missing = new ArrayList<>();
        for (String key : FILING_ELEMENTS) {
            if (valueOf(c, key) == null || (valueOf(c, key) instanceof String && ((String) valueOf(c, key)).isEmpty())) {
                missing.add(key);
            }
        }
        return missing;
    }

    private Object valueOf(CtContract c, String field) {
        try {
            java.lang.reflect.Method getter = CtContract.class.getMethod(
                    "get" + Character.toUpperCase(field.charAt(0)) + field.substring(1));
            return getter.invoke(c);
        } catch (ReflectiveOperationException ex) {
            // getter 不存在/不可访问/内部异常 → 视为该要素缺失（SEC-R25：原 catch(Exception) 过宽，SpotBugs REC）
            return null;
        }
    }

    private void applyElements(CtContract contract, Map<String, Object> elements) {
        // 仅允许 26 要素白名单字段回填（防止越权改状态等字段）
        for (String key : FILING_ELEMENTS) {
            Object value = elements.get(key);
            if (value == null) {
                continue;
            }
            try {
                java.lang.reflect.Method setter = CtContract.class.getMethod(
                        "set" + Character.toUpperCase(key.charAt(0)) + key.substring(1), setterType(key));
                setter.invoke(contract, coerce(value, setter.getParameterTypes()[0]));
            } catch (NoSuchMethodException ignored) {
                // 非实体直接承载的要素（如项目关联）由其他途径补齐
            } catch (Exception ex) {
                throw BizException.badRequest("要素 " + key + " 类型不合法");
            }
        }
    }

    private Class<?> setterType(String field) {
        for (java.lang.reflect.Method m : CtContract.class.getMethods()) {
            if (m.getName().equals("set" + Character.toUpperCase(field.charAt(0)) + field.substring(1))
                    && m.getParameterTypes().length == 1) {
                return m.getParameterTypes()[0];
            }
        }
        return Object.class;
    }

    private Object coerce(Object value, Class<?> type) {
        if (type == String.class) {
            return String.valueOf(value);
        }
        if (type == Long.class) {
            return Long.valueOf(String.valueOf(value));
        }
        if (type == Integer.class) {
            return Integer.valueOf(String.valueOf(value));
        }
        if (type == BigDecimal.class) {
            return new BigDecimal(String.valueOf(value));
        }
        if (type == LocalDate.class) {
            return LocalDate.parse(String.valueOf(value).substring(0, 10));
        }
        return value;
    }

    /** 付款计划（FR-CT-04/34）：金额 = 合同额 × 比例；合计须等于合同额（BR-CT-06 口径） */
    private void savePlans(Long contractId, BigDecimal amount, List<CtContractPaymentPlan> plans) {
        BigDecimal total = BigDecimal.ZERO;
        for (CtContractPaymentPlan plan : plans) {
            plan.setContractId(contractId);
            if (plan.getAmount() == null && plan.getPercentage() != null) {
                plan.setAmount(amount.multiply(plan.getPercentage()));
            }
            if (plan.getAmount() == null) {
                throw BizException.badRequest("收款计划行缺少金额/比例");
            }
            total = total.add(plan.getAmount());
            if (plan.getStatus() == null) {
                plan.setStatus("PENDING");
            }
            planMapper.insert(plan);
        }
        if (total.compareTo(amount) != 0) {
            throw BizException.badRequest("付款计划合计须等于合同金额（差异 " + total.subtract(amount) + " 元，BR-CT-06 口径）");
        }
    }

    private CtContract mustGet(Long id) {
        CtContract contract = contractMapper.selectById(id);
        if (contract == null) {
            throw BizException.notFound("合同不存在");
        }
        return contract;
    }
}
