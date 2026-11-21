-- V34: 财务与幂等唯一约束兜底（SEC-R25 深度整改：服务层竞态修复的 DB 最后一道防线）
-- 背景：R20 已将回款取号收敛到 CodeSequenceService（upsert 行锁），但 DB 层无唯一键兜底——
--       任何绕过服务层或未来回归的写入都能击穿"单号唯一"这一业务不变量。本迁移补齐：
--   ① ct_receipt.receipt_no / ct_invoice.invoice_no / ct_contract_change.change_no 唯一
--     （单号取自编码引擎，天然不重；库级唯一键是取号唯一性的可证明承诺）
--   ② int_outbox.idempotency_key 唯一（列设计即幂等意图，约束缺失使幂等名存实亡；NULL 不参与判重）
--   ③ inv_count_line (count_id, material_id, batch_no) 组合唯一（NULL 批次在 MySQL 下不判重，
--     应用层仍需把关，此处为部分兜底）
-- 加键前存量预检（DbCheck JDBC 实证 2026-11-21）：五处均无重复数据，可安全落约束。
-- 语法口径：ADD CONSTRAINT .. UNIQUE 为 MySQL 8 与 H2(MySQL 模式) 双端兼容写法。
ALTER TABLE ct_receipt ADD CONSTRAINT uniq_receipt_no UNIQUE (receipt_no);
ALTER TABLE ct_invoice ADD CONSTRAINT uniq_invoice_no UNIQUE (invoice_no);
ALTER TABLE ct_contract_change ADD CONSTRAINT uniq_change_no UNIQUE (change_no);
ALTER TABLE int_outbox ADD CONSTRAINT uniq_outbox_idem UNIQUE (idempotency_key);
ALTER TABLE inv_count_line ADD CONSTRAINT uniq_count_line UNIQUE (count_id, material_id, batch_no);
