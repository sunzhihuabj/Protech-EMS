-- V40: 操作日志查询索引（R32 专家评审 DBA A-3：AuditLogController 三类过滤
-- target_type/target_id/created_at 此前无独立索引，EXPLAIN type=index 全索引扫；
-- sys_operation_log 为 @Audited 全量写端点落库表，增长最快之一）。
-- 非唯一二级索引，直接创建无冲突风险。
ALTER TABLE sys_operation_log ADD INDEX idx_oplog_target (target_type, target_id);
ALTER TABLE sys_operation_log ADD INDEX idx_oplog_created (created_at);
