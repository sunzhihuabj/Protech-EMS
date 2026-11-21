-- V33: 用户偏好持久化扩展（R21 P0-2.3 多端一致性：主题/明暗/密度三元随账号漫游）
-- 历史口径：theme_code VARCHAR(24) 仅存主题键（t1-t14）；R21 起存 JSON {"theme","mode","density"}
-- （兼容字段方案，见意见书 P0-2.3：纯主题键=历史数据向后兼容，'{'开头=JSON 三元组）
ALTER TABLE sys_user MODIFY theme_code VARCHAR(120) NULL
  COMMENT '个人偏好：历史=纯主题键 t1-t14；R21 起=JSON {"theme","mode","density"}（向后兼容）';
