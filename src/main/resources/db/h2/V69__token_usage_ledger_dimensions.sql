-- ------------------------------------------------------------
-- V69：账本补「维度快照」+ 单日超限提醒去重列
--
-- 1. token_usage_ledger 加 completed_at / model_name / workspace_cwd / session_source /
--    is_sub_agent：账本与会话生命周期解耦（删会话不回退），所以维度必须**随用量一起抄下来**。
--    运行期再从 chat_turn / session 反查是拿不到的 —— 那些行已经随会话删掉了。
--    completed_at 存 UTC 终态时刻，切天挪到读侧（按业务时区），不再只靠结算时写死的 stat_day。
--    stat_day 保留：它是历史行的切天兜底，也是旧索引的载体，没有理由删。
--
-- 2. token_usage_summary 加 last_alert_day / last_alert_threshold：单日超限提醒的去重状态。
--    同一 (本地日, 阈值) 只推一次，用户当天调高阈值再次越线允许再提醒一次。
--    累计读数改由账本聚合得出后，payload（原标量快照 JSON）已无消费者；V69 把它放开为可空，
--    不再写入 —— 脚本门禁禁 DROP，列就留作历史遗迹。
-- ------------------------------------------------------------
ALTER TABLE token_usage_ledger ADD COLUMN IF NOT EXISTS completed_at TIMESTAMP(3) NULL;
ALTER TABLE token_usage_ledger ADD COLUMN IF NOT EXISTS model_name VARCHAR(255) NULL;
ALTER TABLE token_usage_ledger ADD COLUMN IF NOT EXISTS workspace_cwd VARCHAR(1024) NULL;
ALTER TABLE token_usage_ledger ADD COLUMN IF NOT EXISTS session_source VARCHAR(16) NOT NULL DEFAULT 'USER';
ALTER TABLE token_usage_ledger ADD COLUMN IF NOT EXISTS is_sub_agent BOOLEAN NOT NULL DEFAULT FALSE;

-- 按 UTC 终态时刻扫窗口（近 7 天 / 近 30 天分布统计走它）。
CREATE INDEX IF NOT EXISTS idx_token_usage_ledger_completed_at ON token_usage_ledger (completed_at);
-- 关闭自动化口径时「排除定时任务与子代理」的过滤列组合。
CREATE INDEX IF NOT EXISTS idx_token_usage_ledger_scope_day ON token_usage_ledger (session_source, is_sub_agent, stat_day);

-- 一次性回填：早期账本行还指得回 chat_turn（会话没被删）时补齐维度；
-- 会话已经物理删除的行保持 NULL / 默认值，读侧按「未绑定工作区 / USER」归类。
UPDATE token_usage_ledger l
SET completed_at = (SELECT c.completed_at FROM chat_turn c WHERE c.id = l.turn_id),
    model_name = (SELECT c.model_name FROM chat_turn c WHERE c.id = l.turn_id),
    workspace_cwd = (SELECT s.cwd FROM chat_turn c JOIN session s ON s.id = c.session_id WHERE c.id = l.turn_id),
    session_source = COALESCE((SELECT s.source FROM chat_turn c JOIN session s ON s.id = c.session_id
                               WHERE c.id = l.turn_id), 'USER'),
    is_sub_agent = COALESCE((SELECT CASE WHEN s.root_session_id <> 0 THEN TRUE ELSE FALSE END
                             FROM chat_turn c JOIN session s ON s.id = c.session_id WHERE c.id = l.turn_id), FALSE)
WHERE EXISTS (SELECT 1 FROM chat_turn c WHERE c.id = l.turn_id);

ALTER TABLE token_usage_summary ADD COLUMN IF NOT EXISTS last_alert_day VARCHAR(10) NULL;
ALTER TABLE token_usage_summary ADD COLUMN IF NOT EXISTS last_alert_threshold BIGINT NULL;
ALTER TABLE token_usage_summary ALTER COLUMN payload SET NULL;
