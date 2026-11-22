-- V39: 每日对账复合索引（R32 专家评审 DBA A-1：dailyReconcile 每晚 job 在 inv_transaction
-- （增长最快事务表）上因 DATE() 函数破坏 SARGability 全表扫描；查询已改半开范围条件，
-- 本迁移补齐 (legal_entity_id, occurred_at) 复合索引使范围条件命中。
-- 加索引前存量预检：非唯一二级索引无冲突风险，直接创建。
ALTER TABLE inv_transaction
  ADD INDEX idx_txn_entity_time (legal_entity_id, occurred_at);
