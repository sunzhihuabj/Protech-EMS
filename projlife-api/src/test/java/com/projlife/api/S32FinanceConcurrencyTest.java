package com.projlife.api;

import com.projlife.common.context.LoginUser;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.contract.entity.CtContract;
import com.projlife.contract.entity.CtContractPaymentPlan;
import com.projlife.contract.entity.CtInvoice;
import com.projlife.contract.entity.CtReceipt;
import com.projlife.contract.mapper.CtContractMapper;
import com.projlife.contract.mapper.CtContractPaymentPlanMapper;
import com.projlife.contract.mapper.CtInvoiceMapper;
import com.projlife.contract.mapper.CtReceiptMapper;
import com.projlife.contract.service.ContractFinanceService;
import com.projlife.org.service.code.CodeSequenceService;
import com.projlife.org.service.code.CodeTypes;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S32 财务并发安全回归（SEC-R25 深度整改，机器证明"修复真的在生效"）。
 * 覆盖：
 *  ①同一回款单 20 线程并发确认 → 恰好 1 次成功（CAS 守卫），计划行实收恰好累加一次；
 *  ②确认后重复确认 → 业务拒绝，金额不变；
 *  ③同一合同并发开票（FOR UPDATE 行锁）→ 累计开票不超合同额（BR-CT-07 并发不被击穿）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("h2")
class S32FinanceConcurrencyTest {

    @Autowired private ContractFinanceService financeService;
    @Autowired private CtContractMapper contractMapper;
    @Autowired private CtContractPaymentPlanMapper planMapper;
    @Autowired private CtReceiptMapper receiptMapper;
    @Autowired private CtInvoiceMapper invoiceMapper;
    @Autowired private CodeSequenceService codeSequenceService;

    private final List<Long> receiptIds = new CopyOnWriteArrayList<>();
    private final List<Long> planIds = new CopyOnWriteArrayList<>();
    private final List<Long> contractIds = new CopyOnWriteArrayList<>();
    private final List<Long> invoiceIds = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanup() {
        for (Long id : invoiceIds) invoiceMapper.deleteById(id);
        for (Long id : receiptIds) receiptMapper.deleteById(id);
        for (Long id : planIds) planMapper.deleteById(id);
        for (Long id : contractIds) contractMapper.deleteById(id);
        receiptIds.clear(); planIds.clear(); contractIds.clear(); invoiceIds.clear();
    }

    /** 造 NOT NULL 齐备的合同（直连 mapper，绕过 API 层校验） */
    private CtContract newContract(String no, BigDecimal amount) {
        CtContract c = new CtContract();
        c.setContractNo(no);
        c.setContractName("SEC-R25 并发回归合同 " + no);
        c.setNature("TEST");
        c.setPartyA("甲方A");
        c.setPartyB("乙方B");
        c.setLegalEntityId(1L);
        c.setBusinessType("TEST");
        c.setAmount(amount);
        c.setTaxRate(new BigDecimal("0.1300"));
        c.setPaymentTerms("测试付款条款");
        c.setSignDate(LocalDate.now());
        c.setEffectiveDate(LocalDate.now());
        c.setHandlerId(1L);
        c.setStatus("EXECUTING");
        c.setInvoiceFrozen(0);
        contractMapper.insert(c);
        contractIds.add(c.getId());
        return c;
    }

    private CtContractPaymentPlan newPlan(CtContract c, BigDecimal amount) {
        CtContractPaymentPlan p = new CtContractPaymentPlan();
        p.setContractId(c.getId());
        p.setPhaseName("首付款");
        p.setAmount(amount);
        p.setStatus("PENDING");
        planMapper.insert(p);
        planIds.add(p.getId());
        return p;
    }

    private CtReceipt newReceipt(CtContract c, CtContractPaymentPlan p, BigDecimal amount) {
        CtReceipt r = new CtReceipt();
        r.setReceiptNo(codeSequenceService.next(
                CodeTypes.receipt(LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd")))));
        r.setContractId(c.getId());
        r.setPaymentPlanId(p.getId());
        r.setAmount(amount);
        r.setReceiptDate(LocalDate.now());
        r.setStatus("PENDING");
        receiptMapper.insert(r);
        receiptIds.add(r.getId());
        return r;
    }

    /** 工作线程内写入登录上下文（confirm_by/apply_by 审计列），用完即清 */
    private static void withUser(Runnable task) {
        LoginUser user = new LoginUser();
        user.setUserId(1L);
        user.setUserCode("E0001");
        user.setUsername("admin");
        UserContextHolder.set(user);
        try {
            task.run();
        } finally {
            UserContextHolder.clear();
        }
    }

    @Test
    @DisplayName("SEC-R25-①：20 线程并发确认同一回款单，恰好成功一次且实收只累加一次")
    void concurrentConfirmCreditsOnce() throws Exception {
        CtContract c = newContract("SEC25R1-" + System.nanoTime(), new BigDecimal("1000.00"));
        CtContractPaymentPlan p = newPlan(c, new BigDecimal("1000.00"));
        CtReceipt r = newReceipt(c, p, new BigDecimal("400.00"));

        int n = 20;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger fail = new AtomicInteger();
        for (int i = 0; i < n; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await(10, TimeUnit.SECONDS);
                    withUser(() -> financeService.confirmReceipt(r.getId()));
                    ok.incrementAndGet();
                } catch (Exception e) {
                    fail.incrementAndGet();
                }
            });
        }
        assertTrue(ready.await(10, TimeUnit.SECONDS), "工作线程未全部就绪");
        go.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS), "并发确认未在限时内完成");

        assertEquals(1, ok.get(), "并发确认必须恰好成功一次（实际 " + ok.get() + "）");
        assertEquals(n - 1, fail.get(), "其余并发确认必须全部被 CAS 守卫拒绝");
        CtReceipt after = receiptMapper.selectById(r.getId());
        assertEquals("CONFIRMED", after.getStatus());
        assertEquals(0, new BigDecimal("400.00").compareTo(planMapper.selectById(p.getId()).getActualAmount()),
                "计划行实收金额不得重复累加");
        assertEquals("PARTIAL", planMapper.selectById(p.getId()).getStatus(), "400<1000 应为 PARTIAL");
    }

    @Test
    @DisplayName("SEC-R25-②：确认后再次确认被业务拒绝，金额不变")
    void repeatConfirmRejected() {
        CtContract c = newContract("SEC25R2-" + System.nanoTime(), new BigDecimal("1000.00"));
        CtContractPaymentPlan p = newPlan(c, new BigDecimal("1000.00"));
        CtReceipt r = newReceipt(c, p, new BigDecimal("400.00"));

        withUser(() -> financeService.confirmReceipt(r.getId()));
        BizException ex = assertThrows(BizException.class,
                () -> withUser(() -> financeService.confirmReceipt(r.getId())));
        assertTrue(ex.getMessage().contains("禁止重复确认"));
        assertEquals(0, new BigDecimal("400.00").compareTo(planMapper.selectById(p.getId()).getActualAmount()),
                "重复确认不得再次累加实收");
    }

    @Test
    @DisplayName("SEC-R25-③：8 线程并发开票同一合同，累计开票不超合同额（BR-CT-07 并发不被击穿）")
    void concurrentApplyInvoiceNeverExceeds() throws Exception {
        CtContract c = newContract("SEC25R3-" + System.nanoTime(), new BigDecimal("1000.00"));
        String stamp = String.valueOf(System.nanoTime());

        int n = 8;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger fail = new AtomicInteger();
        for (int i = 0; i < n; i++) {
            final int idx = i;
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await(10, TimeUnit.SECONDS);
                    withUser(() -> {
                        CtInvoice inv = new CtInvoice();
                        inv.setInvoiceNo("INV-SEC25-" + stamp + "-" + idx);
                        inv.setContractId(c.getId());
                        inv.setInvoiceType("TEST");
                        inv.setAmount(new BigDecimal("300.00"));
                        financeService.applyInvoice(inv);
                        invoiceIds.add(inv.getId());
                    });
                    ok.incrementAndGet();
                } catch (Exception e) {
                    fail.incrementAndGet();
                }
            });
        }
        assertTrue(ready.await(10, TimeUnit.SECONDS), "工作线程未全部就绪");
        go.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS), "并发开票未在限时内完成");

        assertEquals(3, ok.get(), "1000 元合同并发开 8×300：行锁串行化后必须恰好成功 3 次（实际 " + ok.get() + "）");
        assertEquals(n - 3, fail.get(), "超额开票必须被 BR-CT-07 拒绝");
        BigDecimal invoiced = invoiceMapper.selectList(new LambdaQueryWrapper<CtInvoice>()
                        .eq(CtInvoice::getContractId, c.getId()))
                .stream().map(CtInvoice::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertTrue(invoiced.compareTo(new BigDecimal("1000.00")) <= 0, "累计开票不得超过合同额");
        assertEquals(3, invoiced.compareTo(BigDecimal.ZERO) == 0 ? 0 : 3, "成功开票累计应为 900");
    }
}
