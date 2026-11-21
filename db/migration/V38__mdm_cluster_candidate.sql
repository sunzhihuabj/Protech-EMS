-- V38（原 dev 线 V28，SEC-R28 合并重编号）: 物料查重聚类候选（AGT-03 主数据查重，设计方案 §9.2 物料归一 Step1/Step2）
-- AI 批处理产出候选合并组 → 工艺部/MDM 确认 → 确认后的合并动作走既有旧码映射流程（人工）

CREATE TABLE IF NOT EXISTS mdm_cluster_candidate (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    batch_no      VARCHAR(32)  NOT NULL COMMENT '聚类批次（时间戳）',
    member_ids    VARCHAR(1000) NOT NULL COMMENT '候选组成员物料 id JSON 数组',
    member_names  VARCHAR(2000) NOT NULL COMMENT '成员名称+规格 JSON 数组',
    reason        VARCHAR(500) NULL COMMENT 'AI 聚类依据',
    confidence    DECIMAL(5,2) NULL,
    status        VARCHAR(16)  NOT NULL DEFAULT 'NEW' COMMENT 'NEW/CONFIRMED/REJECTED',
    decided_by    VARCHAR(64)  NULL,
    decided_at    DATETIME NULL,
    remark        VARCHAR(300) NULL,
    deleted       TINYINT      NOT NULL DEFAULT 0,
    created_by    VARCHAR(64)  NULL,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by    VARCHAR(64)  NULL,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
) COMMENT '物料查重聚类候选（AI 产出，人工确认）';
CREATE INDEX idx_cluster_batch ON mdm_cluster_candidate (batch_no, status);
