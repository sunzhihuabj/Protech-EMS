-- 测试环境最小表结构：T-AI-01 调用日志（生产由主应用 Flyway 建）
CREATE TABLE IF NOT EXISTS ai_call_log (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    call_no        VARCHAR(40)  NOT NULL,
    ai_code        VARCHAR(16)  NOT NULL,
    model_type     VARCHAR(8)   NOT NULL,
    biz_type       VARCHAR(32)  NOT NULL,
    biz_id         BIGINT       NULL,
    request_json   JSON         NULL,
    response_json  JSON         NULL,
    status         VARCHAR(16)  NOT NULL,
    confidence     DECIMAL(5,2) NULL,
    elapsed_ms     INT          NULL,
    model_version  VARCHAR(40)  NULL,
    prompt_version VARCHAR(20)  NULL,
    is_mock        TINYINT      NOT NULL,
    operator_id    BIGINT       NOT NULL,
    created_by     VARCHAR(64)  NULL,
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by     VARCHAR(64)  NULL,
    updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uniq_ai_call_no UNIQUE (call_no)
);

-- V25 Hermes 迁移：网关运行参数存主库 sys_config（H2 测试最小结构 + 种子）
CREATE TABLE IF NOT EXISTS sys_config (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    config_key   VARCHAR(100) NOT NULL,
    config_value VARCHAR(1000) NULL,
    config_group VARCHAR(32)  NOT NULL DEFAULT 'app',
    is_encrypted TINYINT      NOT NULL DEFAULT 0,
    remark       VARCHAR(200) NULL,
    deleted      TINYINT      NOT NULL DEFAULT 0,
    created_by   VARCHAR(64)  NULL,
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by   VARCHAR(64)  NULL,
    updated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uniq_sys_config_key UNIQUE (config_key)
);
INSERT INTO sys_config (config_key, config_value, config_group, remark, created_by)
SELECT 'ai.agent.hermes',
       '{"model":"stub-model","reasoning":"minimal","toolsets":"memory","maxTurns":2,"runBudgetSeconds":60,"timeoutMs":20000,"safeMode":true,"outputRules":"","wslDistro":"Ubuntu","hermesBinary":"/tmp/fake-hermes"}',
       'ai', 'H2 测试种子', 'test'
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'ai.agent.hermes');
