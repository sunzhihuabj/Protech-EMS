package com.projlife.inventory.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.projlife.common.context.UserContextHolder;
import com.projlife.common.exception.BizException;
import com.projlife.common.exception.ErrorCode;
import com.projlife.inventory.api.TPlusAdapter;
import com.projlife.inventory.entity.InvStockCache;
import com.projlife.inventory.entity.InvTransaction;
import com.projlife.inventory.mapper.InvStockCacheMapper;
import com.projlife.inventory.mapper.InvTransactionMapper;
import com.projlife.org.service.audit.Audited;
import com.projlife.org.service.code.CodeSequenceService;
import com.projlife.common.util.BusinessLogHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 库存事务服务（00 册 C-04 + 07 册 §1：T+ 权威 + 本地流水 + 缓存 + 对账）。
 * BR-INV-01 不建权威数量表；BR-INV-02 出库校验可用量；BR-INV-03 幂等键唯一。
 */
@Service
public class InventoryService {

    /** 缓存行聚合粒度哨兵（审计 R-A2 P1-2：uniq 键含 batch_no，NULL 不去重且按批次分行会双扣） */
    public static final String AGGREGATE_BATCH = "AGG";


    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final InvTransactionMapper transactionMapper;
    private final InvStockCacheMapper stockCacheMapper;
    private final TPlusAdapter tPlusAdapter;
    private final CodeSequenceService codeSequenceService;

    private final org.springframework.transaction.support.TransactionTemplate txTemplate;

    public InventoryService(InvTransactionMapper transactionMapper, InvStockCacheMapper stockCacheMapper,
                            TPlusAdapter tPlusAdapter, CodeSequenceService codeSequenceService,
                            org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.transactionMapper = transactionMapper;
        this.stockCacheMapper = stockCacheMapper;
        this.tPlusAdapter = tPlusAdapter;
        this.codeSequenceService = codeSequenceService;
        // SEC-R26：T+ 推送移出事务——落库/回写改编程式短事务（适配器切真实 API 后 HTTP 不占连接池）
        this.txTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
    }

    public InvTransaction byIdempotencyKey(String idempotencyKey) {
        return transactionMapper.selectOne(new LambdaQueryWrapper<InvTransaction>()
                .eq(InvTransaction::getIdempotencyKey, idempotencyKey)
                .last("LIMIT 1"));
    }

    /**
     * 提交库存事务（核心链路）：
     * ① 幂等检查（重复提交返回首次结果，BR-INV-03）
     * ② 出库校验可用量（BR-INV-02，缓存口径）
     * ③ 写本地事务（PENDING_SYNC，只增）
     * ④ 推 T+（MOCK 恒成功）→ 回写凭证号 SYNCED / 失败 EXCEPTION
     */
    @Audited(module = "inv", action = "submit_transaction", targetType = "inv_transaction", targetId = "{0.txnNo}")
    public InvTransaction submit(InvTransaction txn) {
        if (txn.getIdempotencyKey() == null || txn.getIdempotencyKey().isEmpty()) {
            throw BizException.badRequest("幂等键必填（来源单号+行号+动作，BR-INV-03）");
        }
        InvTransaction existing = byIdempotencyKey(txn.getIdempotencyKey());
        if (existing != null) {
            log.info("幂等命中 key={} 返回首次事务 {}", txn.getIdempotencyKey(), existing.getTxnNo());
            return existing;
        }
        if (txn.getQty() == null || txn.getQty().signum() == 0) {
            throw BizException.badRequest("数量不能为 0");
        }
        // 审计 R-A2 P2-10：方向与符号绑定（ISSUE 入库为负/RECEIPT 为正），防"预扣负数台账记正"背离
        if ("ISSUE".equals(txn.getTxnType()) && txn.getQty().signum() > 0) {
            throw BizException.badRequest("ISSUE 出库数量必须为负（符号即方向）");
        }
        if ("RECEIPT".equals(txn.getTxnType()) && txn.getQty().signum() < 0) {
            throw BizException.badRequest("RECEIPT 入库数量必须为正（符号即方向）");
        }
        if (txn.getWarehouseCode() == null || txn.getMaterialId() == null) {
            throw BizException.badRequest("仓库与物料必填");
        }
        // MySQL strict（TEST-REPORT F3）：unit/source_type 为 NOT NULL 无默认列，缺省应 400 而非 500
        if (txn.getUnit() == null || txn.getUnit().isEmpty()) {
            throw BizException.badRequest("计量单位必填（E-20 受控 8 种）");
        }
        if (txn.getSourceType() == null || txn.getSourceType().isEmpty()) {
            throw BizException.badRequest("来源类型必填（PO/MO/MANUAL 等）");
        }
        // BR-INV-02：出库校验可用量——SPRINT-SEC1 F4 原子条件扣减根除 TOCTOU：
        // 先 UPDATE ... WHERE qty_available >= ? 原子预扣（并发两笔出库不可能同时通过）；
        // 无行时回退台账推算校验（冷键首笔，refreshCache 将建行）。
        // SEC-R26：短事务①=预扣+落库+缓存联动（异常整体回滚）；T+ 推送在事务外；短事务②=同步状态定向回写
        // SEC-R28 合并：dev R-A2 ⑤ 聚合哨兵——回退查询只认 batch_no=AGG 聚合行（消批次双扣+NULL 绕唯一键）
        Boolean preDeductedFlag = txTemplate.execute(tx -> {
            boolean preDeducted = false;
            if ("ISSUE".equals(txn.getTxnType()) || (txn.getQty().signum() < 0
                    && !"COUNT_ADJ".equals(txn.getTxnType()) && !"ADJUST".equals(txn.getTxnType()))) {
                BigDecimal need = txn.getQty().abs();
                int deducted = stockCacheMapper.deductIfAvailable(
                        txn.getLegalEntityId(), txn.getWarehouseCode(), txn.getMaterialId(), need);
                if (deducted == 1) {
                    preDeducted = true;
                } else {
                    InvStockCache row = stockCacheMapper.selectOne(new LambdaQueryWrapper<InvStockCache>()
                            .eq(InvStockCache::getLegalEntityId, txn.getLegalEntityId())
                            .eq(InvStockCache::getWarehouseCode, txn.getWarehouseCode())
                            .eq(InvStockCache::getMaterialId, txn.getMaterialId())
                            .eq(InvStockCache::getBatchNo, AGGREGATE_BATCH)
                            .last("LIMIT 1"));
                    if (row != null) {
                        throw BizException.badRequest("可用量不足：当前可用 " + row.getQtyAvailable()
                                + "，本次出库 " + need + "（BR-INV-02 不允许负库存）");
                    }
                    BigDecimal available = availableQty(txn.getLegalEntityId(), txn.getWarehouseCode(), txn.getMaterialId());
                    if (available.add(txn.getQty()).signum() < 0) {
                        throw BizException.badRequest("可用量不足：当前可用 " + available + "，本次出库 " + need
                                + "（BR-INV-02 不允许负库存）");
                    }
                }
            }
            txn.setTxnNo(codeSequenceService.next(new com.projlife.org.service.code.CodeTypes.CodeRequest(
                    "TX:" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")),
                    "TX-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")) + "-", 6)));
            if (txn.getSyncStatus() == null) {
                txn.setSyncStatus("PENDING_SYNC");
            }
            if (txn.getOccurredAt() == null) {
                txn.setOccurredAt(LocalDateTime.now());
            }
            txn.setOperatorId(UserContextHolder.currentUserId() == null ? 0L : UserContextHolder.currentUserId());
            transactionMapper.insert(txn);
            refreshCache(txn, preDeducted);
            return preDeducted;
        });

        // 推 T+（业务不中断：失败置 EXCEPTION 留待重试，07 册异常处理表）——SEC-R26 移出事务
        boolean pushOk = false;
        String voucherNo = null;
        String pushError = null;
        try {
            Map<String, Object> push = tPlusAdapter.pushTransaction(txnOf(txn));
            if (Boolean.TRUE.equals(push.get("success"))) {
                pushOk = true;
                voucherNo = String.valueOf(push.get("voucherNo"));
            } else {
                pushError = String.valueOf(push.get("error"));
            }
        } catch (Exception ex) {
            log.warn("T+ 推送异常，事务转 EXCEPTION txnNo={}", txn.getTxnNo(), ex);
            pushError = ex.getMessage() == null ? "未知异常" : ex.getMessage();
        }
        final boolean ok = pushOk;
        final String voucher = voucherNo;
        final String error = pushError;
        txTemplate.executeWithoutResult(tx -> {
            if (ok) {
                txn.setSyncStatus("SYNCED");
                txn.setTPlusVoucherNo(voucher);
            } else {
                txn.setSyncStatus("EXCEPTION");
                txn.setSyncError(error);
            }
            transactionMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<InvTransaction>()
                    .eq(InvTransaction::getId, txn.getId())
                    .set(InvTransaction::getSyncStatus, txn.getSyncStatus())
                    .set(InvTransaction::getTPlusVoucherNo, txn.getTPlusVoucherNo())
                    .set(InvTransaction::getSyncError, txn.getSyncError()));
        });
        if (ok) {
            BusinessLogHelper.transition("库存事务", txn.getTxnNo(), "PENDING_SYNC", "SYNCED", "system");
        }
        return txn;
    }

    /** 重试 EXCEPTION 事务（接口监控页批量重试入口）。
     * SEC-R26：T+ 推送移出事务——逐条"事务外推送 + 定向 CAS 回写"（并发重试防双推）。 */
    public int retryExceptions() {
        List<InvTransaction> exceptions = transactionMapper.selectList(new LambdaQueryWrapper<InvTransaction>()
                .eq(InvTransaction::getSyncStatus, "EXCEPTION"));
        int recovered = 0;
        for (InvTransaction txn : exceptions) {
            try {
                Map<String, Object> push = tPlusAdapter.pushTransaction(txnOf(txn));
                if (Boolean.TRUE.equals(push.get("success"))) {
                    transactionMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<InvTransaction>()
                            .eq(InvTransaction::getId, txn.getId())
                            .eq(InvTransaction::getSyncStatus, "EXCEPTION")
                            .set(InvTransaction::getSyncStatus, "SYNCED")
                            .set(InvTransaction::getTPlusVoucherNo, String.valueOf(push.get("voucherNo"))));
                    recovered++;
                }
            } catch (Exception ex) {
                // 仍失败，保留 EXCEPTION
            }
        }
        return recovered;
    }

    /** 可用量（缓存口径 BR-INV-02；缓存无记录按 0——T+ 拉取在 S9 集成批次） */
    public BigDecimal availableQty(Long legalEntityId, String warehouseCode, Long materialId) {
        InvStockCache cache = stockCacheMapper.selectOne(new LambdaQueryWrapper<InvStockCache>()
                .eq(InvStockCache::getLegalEntityId, legalEntityId)
                .eq(InvStockCache::getWarehouseCode, warehouseCode)
                .eq(InvStockCache::getMaterialId, materialId)
                .eq(InvStockCache::getBatchNo, AGGREGATE_BATCH)
                .last("LIMIT 1"));
        if (cache == null) {
            // 缓存无记录：台账 DB 端 SUM 聚合（SPRINT-OPS1 F15：替代全量加载实体）
            return transactionMapper.sumQtyBy(legalEntityId, warehouseCode, materialId);
        }
        return cache.getQtyAvailable();
    }

    /** 审计 R-A2 B-P0-2：物料全域可用量（跨仓库聚合；排产齐套口径——工单不绑定仓库） */
    public BigDecimal availableQtyAnyWarehouse(Long materialId) {
        List<InvStockCache> rows = stockCacheMapper.selectList(new LambdaQueryWrapper<InvStockCache>()
                .eq(InvStockCache::getMaterialId, materialId)
                .eq(InvStockCache::getBatchNo, AGGREGATE_BATCH));
        BigDecimal total = BigDecimal.ZERO;
        for (InvStockCache row : rows) {
            if (row.getQtyAvailable() != null) {
                total = total.add(row.getQtyAvailable());
            }
        }
        return total;
    }

    /**
     * 缓存刷新（事务驱动；TTL 5 分钟口径 00 册 C-04）。
     * SPRINT-SEC1 F4：有行时改原子增量（并发安全）；出库已预扣时跳过（避免双重扣减）。
     * 审计 R-A2 P1-1/P1-2：缓存行统一聚合粒度（batch_no=AGG 哨兵，规避 uniq 键 NULL 不去重与批次双扣）；
     * 冷键建行初值=台账合计（原"当前单笔 qty"导致缓存与台账永久背离）。
     */
    private void refreshCache(InvTransaction txn, boolean preDeducted) {
        if (preDeducted) {
            return; // 扣减已在条件 UPDATE 中原子完成
        }
        InvStockCache cache = stockCacheMapper.selectOne(new LambdaQueryWrapper<InvStockCache>()
                .eq(InvStockCache::getLegalEntityId, txn.getLegalEntityId())
                .eq(InvStockCache::getWarehouseCode, txn.getWarehouseCode())
                .eq(InvStockCache::getMaterialId, txn.getMaterialId())
                .eq(InvStockCache::getBatchNo, AGGREGATE_BATCH)
                .last("LIMIT 1"));
        if (cache == null) {
            cache = new InvStockCache();
            cache.setLegalEntityId(txn.getLegalEntityId());
            cache.setWarehouseCode(txn.getWarehouseCode());
            cache.setMaterialId(txn.getMaterialId());
            BigDecimal ledgerSum = transactionMapper.sumQtyBy(txn.getLegalEntityId(),
                    txn.getWarehouseCode(), txn.getMaterialId()); // 含本事务刚插入的台账行
            cache.setQtyOnHand(ledgerSum);
            cache.setQtyAllocated(BigDecimal.ZERO);
            cache.setQtyAvailable(ledgerSum);
            cache.setBatchNo(AGGREGATE_BATCH);
            cache.setCachedAt(LocalDateTime.now());
            cache.setTtlSeconds(300);
            stockCacheMapper.insert(cache);
        } else {
            stockCacheMapper.addQty(cache.getId(), txn.getQty());
        }
    }

    private Map<String, Object> txnOf(InvTransaction txn) {
        Map<String, Object> map = new HashMap<>();
        map.put("txnNo", txn.getTxnNo());
        map.put("txnType", txn.getTxnType());
        map.put("materialId", txn.getMaterialId());
        map.put("qty", txn.getQty());
        map.put("warehouseCode", txn.getWarehouseCode());
        return map;
    }

    /** FR-INV-41：每日对账（23:00 job 入口；MOCK 模式下 T+ 笔数=SYNCED 笔数） */
    @Transactional
    public com.projlife.inventory.entity.InvReconcile dailyReconcile(LocalDate date, Long legalEntityId) {
        com.projlife.inventory.entity.InvReconcile reconcile = new com.projlife.inventory.entity.InvReconcile();
        reconcile.setReconcileDate(date);
        reconcile.setLegalEntityId(legalEntityId);
        List<InvTransaction> dayTxns = transactionMapper.selectList(new LambdaQueryWrapper<InvTransaction>()
                .apply("DATE(occurred_at) = {0}", date)
                .eq(InvTransaction::getLegalEntityId, legalEntityId));
        reconcile.setLocalTxnCount(dayTxns.size());
        long synced = dayTxns.stream().filter(t -> "SYNCED".equals(t.getSyncStatus())).count();
        reconcile.setTPlusTxnCount((int) synced);
        long exceptions = dayTxns.size() - synced;
        reconcile.setDiffCount((int) exceptions);
        reconcile.setDiffAmount(dayTxns.stream()
                .filter(t -> !"SYNCED".equals(t.getSyncStatus()))
                .map(t -> t.getAmount() == null ? java.math.BigDecimal.ZERO : t.getAmount())
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add));
        reconcile.setStatus(exceptions == 0 ? "CLOSED" : "OPEN");
        return reconcile;
    }
}
