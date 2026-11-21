-- V35（原 dev 线 V25，SEC-R28 合并重编号）: Hermes Agent 迁移（AI 全量切换 Hermes 引擎）
-- 1) 配置面板权限：菜单 menu:system:agent + 操作 ai:agent:config
-- 2) 授权 R01 总经理 / R03 系统管理员 / R20 Administrator
-- 3) sys_config 种子：ai.agent.hermes（网关唯一引擎 HermesAgentEngine 的运行参数，面板可改，热生效）

INSERT IGNORE INTO sys_permission (id, perm_code, perm_name, module, perm_type, parent_id, sort_no, status, created_by) VALUES
 (153, 'menu:system:agent', 'Hermes Agent 配置', 'system', 'MENU',   3,    8,   'ACTIVE', 'V25'),
 (154, 'ai:agent:config',   'Agent 配置管理',   'system', 'ACTION', NULL, 206, 'ACTIVE', 'V25');

-- 授权：R01 总经理 / R03 系统管理员 / R20 Administrator（与 V24 口径一致）
INSERT INTO sys_role_permission (role_id, perm_id, created_by)
SELECT r.id, 153, 'V25' FROM sys_role r WHERE r.id IN (1, 3, 20)
 AND NOT EXISTS (SELECT 1 FROM sys_role_permission x WHERE x.role_id = r.id AND x.perm_id = 153);

INSERT INTO sys_role_permission (role_id, perm_id, created_by)
SELECT r.id, 154, 'V25' FROM sys_role r WHERE r.id IN (1, 3, 20)
 AND NOT EXISTS (SELECT 1 FROM sys_role_permission x WHERE x.role_id = r.id AND x.perm_id = 154);

-- R20 全权限兜底（对齐 V19 口径：R20 恒持全部权限）
INSERT IGNORE INTO sys_role_permission (role_id, perm_id, created_by)
SELECT 20, p.id, 'V25' FROM sys_permission p
WHERE NOT EXISTS (SELECT 1 FROM sys_role_permission rp WHERE rp.role_id = 20 AND rp.perm_id = p.id);

-- 配置种子（config_group='ai'；面板改写此行，网关 30s 缓存热加载）
INSERT INTO sys_config (id, config_key, config_value, config_group, remark, created_by)
SELECT 900, 'ai.agent.hermes',
       '{"enabled":true,"model":"google/gemma-4-e2b","reasoning":"minimal","toolsets":"memory","maxTurns":3,"timeoutMs":180000,"outputRules":"","wslDistro":"Ubuntu","hermesBinary":"/home/sunzhihua/.hermes-web-ui/desktop-runtime/hermes/0.22.5/linux-x64/python/venv/bin/hermes"}',
       'ai', 'Hermes Agent 引擎参数（AI 面板可改）', 'V25'
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'ai.agent.hermes' AND deleted = 0);
