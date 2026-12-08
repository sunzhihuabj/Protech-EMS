-- =====================================================================
-- V42：九板红灯预警模块升级（R45）
--  1) kb_card 增列：关联业务单据（biz_type/biz_no）+ 跟进提醒（next_followup_at）
--  2) 新表 kb_cooperation：跨部门协同申请（发起/受理/婉拒状态机）
--  3) 字典 E-52 kb_card_light 补 ESCALATED（升级灯）——NOT EXISTS 幂等
-- 口径见 docs/KB-REDLIGHT-ROLES.md（预警分级/可见范围/交互端点）
-- =====================================================================

-- ---------- 1. kb_card 增列（Flyway 版本化执行一次；历史数据三列均为 NULL 即"未关联/未设置"） ----------
ALTER TABLE kb_card ADD COLUMN biz_type VARCHAR(16) NULL COMMENT '关联单据类型（CONTRACT/PO/MO/…，可后补）';
ALTER TABLE kb_card ADD COLUMN biz_no VARCHAR(64) NULL COMMENT '关联单据编号';
ALTER TABLE kb_card ADD COLUMN next_followup_at DATETIME NULL COMMENT '下次跟进提醒时间（job 到期提醒一次后清空）';

-- ---------- 2. 跨部门协同申请（T-KB-08） ----------
CREATE TABLE kb_cooperation (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    card_id         BIGINT       NOT NULL COMMENT '关联红灯卡',
    from_dept_id    BIGINT       NOT NULL COMMENT '发起方部门',
    to_dept_id      BIGINT       NOT NULL COMMENT '目标部门',
    request_type    VARCHAR(16)  NOT NULL COMMENT 'SUPPORT 协助 / RESOURCE 资源 / DECISION 决策',
    message         VARCHAR(500) NOT NULL COMMENT '申请说明',
    status          VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING 待响应 / ACCEPTED 已受理 / REJECTED 已婉拒',
    respond_message VARCHAR(500) NULL COMMENT '受理/婉拒回执说明',
    responded_by    BIGINT       NULL COMMENT '处理人',
    responded_at    DATETIME     NULL COMMENT '处理时间',
    deleted         TINYINT      NOT NULL DEFAULT 0,
    created_by      VARCHAR(64)  NULL,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by      VARCHAR(64)  NULL,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uniq_coop_card_uk UNIQUE (card_id, created_at)
) COMMENT '跨部门协同申请';
CREATE INDEX idx_coop_card ON kb_cooperation (card_id);
CREATE INDEX idx_coop_to ON kb_cooperation (to_dept_id, status);

-- ---------- 3. 字典补项（幂等：H2/MySQL 双库可重放） ----------
INSERT INTO sys_dict_item (type_id, item_code, item_label, sort_no, status, created_by)
SELECT 52, 'ESCALATED', '升级灯', 5, 'ACTIVE', 'seed' FROM DUAL WHERE NOT EXISTS
  (SELECT 1 FROM sys_dict_item WHERE type_id = 52 AND item_code = 'ESCALATED');
