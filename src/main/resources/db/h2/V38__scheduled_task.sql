-- ------------------------------------------------------------
-- V38：Agent 定时任务调度表（scheduled_task）与会话来源标识（session.source）
--
-- 时间列统一按 UTC 读写（TIMESTAMP(3)）；大文本需求与持久化附件列表走 CLOB，
-- 避免 H2 上 TEXT/VARCHAR 扩容问题。
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS scheduled_task (
    id                      BIGINT       NOT NULL PRIMARY KEY,
    title                   VARCHAR(128) NULL,
    input_text              CLOB         NOT NULL,
    attachments             CLOB         NOT NULL DEFAULT '[]',
    model_id                BIGINT       NULL,
    agent_id                BIGINT       NULL,
    workspace_id            BIGINT       NULL,
    permission_mode         VARCHAR(64)  NOT NULL DEFAULT 'READ_ONLY_REVIEW',
    interval_ms             BIGINT       NOT NULL,
    retry_interval_percent  INT          NOT NULL DEFAULT 10,
    target_success_count    INT          NULL,
    success_count           INT          NOT NULL DEFAULT 0,
    max_consecutive_retries INT          NOT NULL DEFAULT 0,
    consecutive_retry_count INT          NOT NULL DEFAULT 0,
    status                  VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    current_execution_id    BIGINT       NULL,
    current_session_id      BIGINT       NULL,
    last_run_status         VARCHAR(16)  NULL,
    last_session_id         BIGINT       NULL,
    last_error              VARCHAR(512) NULL,
    next_run_at             TIMESTAMP(3) NULL,
    last_started_at         TIMESTAMP(3) NULL,
    last_finished_at        TIMESTAMP(3) NULL,
    created_at              TIMESTAMP(3) NOT NULL,
    updated_at              TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_scheduled_task_due ON scheduled_task (status, next_run_at);

ALTER TABLE session ADD COLUMN IF NOT EXISTS source VARCHAR(16) NOT NULL DEFAULT 'USER';
ALTER TABLE session ADD COLUMN IF NOT EXISTS scheduled_task_id BIGINT NULL;

CREATE INDEX IF NOT EXISTS idx_session_scheduled_task ON session (scheduled_task_id, create_time);
