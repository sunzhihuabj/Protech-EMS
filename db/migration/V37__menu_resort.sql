-- V37（原 dev 线 V27，SEC-R28 合并重编号）: 侧栏菜单梳理排序（按 订单全生命周期主线 + 治理支撑 + 平台收尾 分组）
-- 旧序问题：4 处 sort 冲突（notification/ai=2、system/inv=9、cost/bid=14、kb/agt=15）顺序不可控；
-- 主数据(5) 插在合同(4)与项目(6)之间打断生命周期；审批待办(17)沉底。
-- 新分组：个人事务(10-40) → 业务主线·订单生命周期(50-160) → 治理支撑(170-190) → 接入与平台(200/900)。

UPDATE sys_permission SET sort_no = 10  WHERE perm_code = 'menu:workbench';   -- 个人事务
UPDATE sys_permission SET sort_no = 20  WHERE perm_code = 'menu:ai';          -- AI 助手
UPDATE sys_permission SET sort_no = 30  WHERE perm_code = 'menu:notification';-- 消息中心
UPDATE sys_permission SET sort_no = 40  WHERE perm_code = 'menu:approval';    -- 审批待办
UPDATE sys_permission SET sort_no = 50  WHERE perm_code = 'menu:crm';         -- 商机管理（链首）
UPDATE sys_permission SET sort_no = 60  WHERE perm_code = 'menu:contract';    -- 合同管理
UPDATE sys_permission SET sort_no = 70  WHERE perm_code = 'menu:project';     -- 项目管理
UPDATE sys_permission SET sort_no = 80  WHERE perm_code = 'menu:plm';         -- 研发与BOM
UPDATE sys_permission SET sort_no = 90  WHERE perm_code = 'menu:scm';         -- 采购与供应商
UPDATE sys_permission SET sort_no = 100 WHERE perm_code = 'menu:inv';         -- 库房
UPDATE sys_permission SET sort_no = 110 WHERE perm_code = 'menu:mes';         -- 生产管理
UPDATE sys_permission SET sort_no = 120 WHERE perm_code = 'menu:qms';         -- 质量管理
UPDATE sys_permission SET sort_no = 130 WHERE perm_code = 'menu:eam';         -- 设备管理
UPDATE sys_permission SET sort_no = 140 WHERE perm_code = 'menu:eng';         -- 工程交付
UPDATE sys_permission SET sort_no = 150 WHERE perm_code = 'menu:cost';        -- 成本管理
UPDATE sys_permission SET sort_no = 160 WHERE perm_code = 'menu:kb';          -- 经营看板
UPDATE sys_permission SET sort_no = 170 WHERE perm_code = 'menu:mdm';         -- 主数据（治理支撑）
UPDATE sys_permission SET sort_no = 180 WHERE perm_code = 'menu:arc';         -- 档案管理
UPDATE sys_permission SET sort_no = 190 WHERE perm_code = 'menu:bid';         -- 招标情报
UPDATE sys_permission SET sort_no = 200 WHERE perm_code = 'menu:agt';         -- Agent 接入
UPDATE sys_permission SET sort_no = 900 WHERE perm_code = 'menu:system';      -- 系统管理（平台收尾）
-- system 子菜单 1-8（用户/角色/部门/字典/参数/日志/监控/Hermes Agent）顺序合理，不动
