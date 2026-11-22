package com.projlife.api;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.projlife.contract.entity.CtContract;
import com.projlife.contract.mapper.CtContractMapper;
import com.projlife.contract.mapper.CtContractPaymentPlanMapper;
import com.projlife.contract.mapper.CtInvoiceMapper;
import com.projlife.contract.mapper.CtReceiptMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S36 资金链 E2E（整改批次 C，专家评审 P1）：合同 → 开票（申请/确认 CAS）→ 回款（录入/确认 CAS）
 * → 收款计划行 actualAmount 累加与 PARTIAL/RECEIVED 状态机。
 *  权限面：biz@demo/R04 持 contract:create+invoice:apply+payment:create（建档/申请侧），
 *          fin@demo/R15 持 invoice:confirm+payment:confirm（财务确认侧）——申请与确认双人分权贯穿全链。
 *  简化说明：评审/用印链（BR-01 需关联项目编码、用印依赖编码引擎取号，均非本用例关注点）
 *          由 mapper 直置 DRAFT→SIGNED（S32 同款进程内直连模式），资金链从 SIGNED 合同起算。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class S36ContractFinanceChainTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private CtContractMapper contractMapper;

    @Autowired
    private CtContractPaymentPlanMapper planMapper;

    @Autowired
    private CtInvoiceMapper invoiceMapper;

    @Autowired
    private CtReceiptMapper receiptMapper;

    private static String token;
    private static Long contractId;
    private static Long paymentPlanId;
    private static Long invoiceId;
    private final List<Long> receiptIds = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static final class Resp {
        final Map<String, Object> body;

        Resp(Map<String, Object> body) { this.body = body; }

        int code() {
            Object code = body.get("code");
            if (code == null) throw new AssertionError("非标准响应: " + body);
            return ((Number) code).intValue();
        }

        @SuppressWarnings("unchecked")
        <T> T data() { return (T) body.get("data"); }

        Long longData() {
            Object d = body.get("data");
            return d == null ? null : Long.valueOf(String.valueOf(d));
        }

        Map<String, Object> body() { return body; }
    }

    private Resp post(String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return new Resp(rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class).getBody());
    }

    private Resp get(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return new Resp(rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), Map.class).getBody());
    }

    private void loginAs(String username) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = Map.of("username", username, "password", "12345678", "client", "web");
        token = (String) ((Map<?, ?>) ((Map<?, ?>) rest
                .postForEntity("/api/v1/auth/login", new HttpEntity<>(body, headers), Map.class)
                .getBody()).get("data")).get("accessToken");
    }

    @Test
    @Order(1)
    @DisplayName("建合同 + 收款计划行（biz@demo/R04，计划合计须等于合同额 BR-CT-06）")
    void createContractWithPlan() {
        loginAs("biz@demo");
        Map<String, Object> contract = new HashMap<>();
        contract.put("contractName", "S36 资金链示范合同");
        contract.put("nature", "XS");
        contract.put("partyA", "远景能源江苏有限公司（demo）");
        contract.put("partyB", "天立达（demo）");
        contract.put("counterpartyId", 6);
        contract.put("legalEntityId", 2);
        contract.put("businessType", "AZFWXF");
        contract.put("amount", 300000);
        contract.put("taxRate", 0.13);
        contract.put("paymentTerms", "预付 100%");
        contract.put("contact", "王工");
        contract.put("phone", "13900000002");
        contract.put("signDate", LocalDate.now().toString());
        contract.put("effectiveDate", LocalDate.now().toString());
        contract.put("warrantyMonths", 24);
        contract.put("currency", "CNY");
        contract.put("paymentPlans", List.of(Map.of(
                "phaseName", "预付款（S36）",
                "amount", 300000,
                "planDate", LocalDate.now().plusDays(30).toString())));
        Resp created = post("/api/v1/contract", contract);
        assertEquals(0, created.code(), created.body().toString());
        contractId = Long.valueOf(String.valueOf((Object) created.data()));

        // 计划行回读：金额 300000 + PENDING 初始态
        Resp plans = get("/api/v1/contract/" + contractId + "/payment-plans");
        assertEquals(0, plans.code(), plans.body().toString());
        List<Map<String, Object>> rows = plans.data();
        assertEquals(1, rows.size(), "应恰好生成 1 条收款计划行");
        Map<String, Object> plan = rows.get(0);
        paymentPlanId = Long.valueOf(String.valueOf(plan.get("id")));
        assertEquals(0, new BigDecimal("300000").compareTo(
                new BigDecimal(String.valueOf(plan.get("amount")))), "计划行金额回读");
        assertEquals("PENDING", plan.get("status"), "计划行初始态 PENDING");
        assertEquals(0, new BigDecimal("0").compareTo(
                toAmount(plan.get("actualAmount"))), "初始实收为 0（未回款时可为 null，按 0 口径）");
    }

    @Test
    @Order(2)
    @DisplayName("置 SIGNED（mapper 直置，简化评审/用印链——见类注释）+ 状态回读")
    void markSigned() {
        int rows = contractMapper.update(null, new LambdaUpdateWrapper<CtContract>()
                .eq(CtContract::getId, contractId)
                .eq(CtContract::getStatus, "DRAFT")
                .set(CtContract::getStatus, "SIGNED"));
        assertEquals(1, rows, "DRAFT→SIGNED CAS 更新必须命中一行");
        loginAs("biz@demo");
        Resp detail = get("/api/v1/contract/" + contractId);
        assertEquals(0, detail.code(), detail.body().toString());
        Map<?, ?> detailData = detail.data();
        assertEquals("SIGNED", detailData.get("status"), "合同状态回读 SIGNED");
    }

    @Test
    @Order(3)
    @DisplayName("开票链：biz@demo 申请（APPLIED）→ fin@demo 确认（CONFIRMED）→ 重复确认被 CAS 拒绝")
    void invoiceApplyAndConfirm() {
        // 申请侧（R04 持 contract:invoice:apply）：BR-CT-07 校验 100000 ≤ 300000 放行
        loginAs("biz@demo");
        Map<String, Object> invoice = Map.of(
                "contractId", contractId,
                "invoiceNo", "INV-S36-" + System.nanoTime(),
                "invoiceType", "TEST",
                "amount", 100000,
                "invoiceDate", LocalDate.now().toString());
        Resp applied = post("/api/v1/contract/invoices", invoice);
        assertEquals(0, applied.code(), applied.body().toString());
        invoiceId = applied.longData();
        assertNotNull(invoiceId, "开票申请必须返回发票 id");

        // 确认侧（R15 持 contract:invoice:confirm）
        loginAs("fin@demo");
        Resp confirmed = post("/api/v1/contract/invoices/" + invoiceId + "/confirm",
                Map.of("tPlusRef", "T+1-S36"));
        assertEquals(0, confirmed.code(), confirmed.body().toString());

        // 重复确认（SEC-R25 CAS：仅 APPLIED 可确认）→ 拒绝
        Resp repeat = post("/api/v1/contract/invoices/" + invoiceId + "/confirm", null);
        assertEquals(1001, repeat.code(), "重复确认必须被 CAS/前置校验拒绝: " + repeat.body());
        assertTrue(String.valueOf(repeat.body().get("message")).contains("仅已申请"),
                "拒绝文案须标明仅 APPLIED 可确认: " + repeat.body().get("message"));
    }

    @Test
    @Order(4)
    @DisplayName("回款链第一笔：录入 100000 → 确认 → 计划行实收 100000/PARTIAL")
    void firstReceiptPartial() {
        loginAs("biz@demo");
        Resp applied = post("/api/v1/contract/receipts", Map.of(
                "contractId", contractId,
                "paymentPlanId", paymentPlanId,
                "amount", 100000,
                "receiptDate", LocalDate.now().toString(),
                "method", "BANK"));
        assertEquals(0, applied.code(), applied.body().toString());
        Long receiptId = applied.longData();
        assertNotNull(receiptId, "收款录入必须返回回款单 id");
        receiptIds.add(receiptId);

        loginAs("fin@demo");
        assertEquals(0, post("/api/v1/contract/receipts/" + receiptId + "/confirm", null).code(),
                "财务确认回款");

        // 业务回读：实收累加 100000，300000 计划收齐前为 PARTIAL
        assertPlan("100000", "PARTIAL");
    }

    @Test
    @Order(5)
    @DisplayName("回款链第二笔：再收 200000 → 计划行实收 300000/RECEIVED；重复确认被拒且不重复累加")
    void secondReceiptReceived() {
        loginAs("biz@demo");
        Resp applied = post("/api/v1/contract/receipts", Map.of(
                "contractId", contractId,
                "paymentPlanId", paymentPlanId,
                "amount", 200000,
                "receiptDate", LocalDate.now().toString(),
                "method", "BANK"));
        assertEquals(0, applied.code(), applied.body().toString());
        Long receiptId = applied.longData();
        receiptIds.add(receiptId);

        loginAs("fin@demo");
        assertEquals(0, post("/api/v1/contract/receipts/" + receiptId + "/confirm", null).code(),
                "财务确认回款");

        // 收齐：100000 + 200000 = 300000 = 计划额 → RECEIVED
        assertPlan("300000", "RECEIVED");

        // SEC-R25 CAS：重复确认拒绝，且实收不得二次累加
        // 注意：assertPlan 内部 loginAs(biz) 切换了类 token——CAS 断言须重取 fin（有 payment:confirm）
        loginAs("fin@demo");
        Resp repeat = post("/api/v1/contract/receipts/" + receiptId + "/confirm", null);
        assertEquals(1001, repeat.code(), "重复确认必须被拒绝: " + repeat.body());
        assertTrue(String.valueOf(repeat.body().get("message")).contains("禁止重复确认"),
                "拒绝文案须标明禁止重复确认: " + repeat.body().get("message"));
        assertPlan("300000", "RECEIVED", "重复确认后实收不得再次累加");
    }

    @Test
    @Order(6)
    @DisplayName("F9 关联单据链：开票 CONFIRMED + 计划行 RECEIVED 全链可追溯")
    void relatedChainEndState() {
        loginAs("biz@demo");
        Resp related = get("/api/v1/contract/" + contractId + "/related");
        assertEquals(0, related.code(), related.body().toString());
        Map<?, ?> data = related.data();
        List<?> invoices = (List<?>) data.get("invoices");
        assertTrue(invoices.stream().anyMatch(i -> String.valueOf(((Map<?, ?>) i).get("id"))
                        .equals(String.valueOf(invoiceId))
                        && "CONFIRMED".equals(((Map<?, ?>) i).get("status"))),
                "关联链发票段须含 CONFIRMED 状态的本笔发票: " + invoices);
        List<?> plans = (List<?>) data.get("paymentPlans");
        assertTrue(plans.stream().anyMatch(p -> String.valueOf(((Map<?, ?>) p).get("id"))
                        .equals(String.valueOf(paymentPlanId))
                        && "RECEIVED".equals(((Map<?, ?>) p).get("status"))
                        && new BigDecimal("300000").compareTo(
                                toAmount(((Map<?, ?>) p).get("actualAmount") != null ? ((Map<?, ?>) p).get("actualAmount") : ((Map<?, ?>) p).get("actualamount"))) == 0),
                "关联链计划行段须为 RECEIVED 且实收 300000: " + plans);
    }

    private void assertPlan(String expectedActual, String expectedStatus) {
        assertPlan(expectedActual, expectedStatus, null);
    }

    private void assertPlan(String expectedActual, String expectedStatus, String extraMsg) {
        loginAs("biz@demo");
        Resp plans = get("/api/v1/contract/" + contractId + "/payment-plans");
        assertEquals(0, plans.code(), plans.body().toString());
        List<Map<String, Object>> rows = plans.data();
        Map<String, Object> plan = rows.stream()
                .filter(p -> String.valueOf(p.get("id")).equals(String.valueOf(paymentPlanId)))
                .findFirst()
                .orElseThrow(() -> new AssertionError("计划行 id=" + paymentPlanId + " 不存在"));
        assertEquals(expectedStatus, plan.get("status"),
                (extraMsg == null ? "" : extraMsg + "：") + "计划行状态回读");
        assertEquals(0, new BigDecimal(expectedActual).compareTo(toAmount(plan.get("actualAmount"))),
                (extraMsg == null ? "" : extraMsg + "：") + "计划行实收金额回读");
    }

    /** 实收金额读取：未回款时 DB 为 null，按 0 口径比较 */
    private static BigDecimal toAmount(Object raw) {
        return raw == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(raw));
    }

    /** 清理回归数据（回款→发票→计划→合同，S32 同款顺序删除） */
    @AfterAll
    void cleanup() {
        for (Long id : receiptIds) {
            receiptMapper.deleteById(id);
        }
        if (invoiceId != null) {
            invoiceMapper.deleteById(invoiceId);
        }
        if (paymentPlanId != null) {
            planMapper.deleteById(paymentPlanId);
        }
        if (contractId != null) {
            contractMapper.deleteById(contractId);
        }
    }
}
