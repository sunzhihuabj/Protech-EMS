-- V36（原 dev 线 V26，SEC-R28 合并重编号）: AI 对话工作台菜单（Hermes 迁移后的对话式 AI 入口）
-- menu:ai → /ai/chat（AiChat.vue）；全员可访问（AI 问答为 Ask 级能力，无写操作）

INSERT IGNORE INTO sys_permission (id, perm_code, perm_name, module, perm_type, parent_id, sort_no, status, created_by) VALUES
 (155, 'menu:ai', 'AI 助手', 'ai', 'MENU', NULL, 2, 'ACTIVE', 'V26');

-- 授权：全部启用角色（对话式问答不涉数据写，Ask 级）
INSERT INTO sys_role_permission (role_id, perm_id, created_by)
SELECT r.id, 155, 'V26' FROM sys_role r WHERE r.status = 'ACTIVE'
 AND NOT EXISTS (SELECT 1 FROM sys_role_permission x WHERE x.role_id = r.id AND x.perm_id = 155);
