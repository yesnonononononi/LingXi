-- ------------------------------------------------------------
-- V40：定时任务支持 cron 日历调度（scheduled_task 调度方式三列 + interval_ms 放开可空）
--
-- 判别码 schedule_type 决定其余两列的语义：
--   FIXED_INTERVAL → interval_ms 必填，cron_expression/timezone 为空；
--   CRON           → cron_expression/timezone 必填，interval_ms 为空。
-- 时间列口径不变（TIMESTAMP(3)、UTC 读写）；cron 的业务时区在 expression 解析时使用。
-- ------------------------------------------------------------
ALTER TABLE scheduled_task ADD COLUMN IF NOT EXISTS schedule_type VARCHAR(16) NOT NULL DEFAULT 'FIXED_INTERVAL';
ALTER TABLE scheduled_task ADD COLUMN IF NOT EXISTS cron_expression VARCHAR(128) NULL;
ALTER TABLE scheduled_task ADD COLUMN IF NOT EXISTS timezone VARCHAR(64) NULL;

-- cron 任务没有固定间隔，这一列必须允许为空；历史行仍是固定间隔，值不变。
ALTER TABLE scheduled_task ALTER COLUMN interval_ms SET NULL;
