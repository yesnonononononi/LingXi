-- ------------------------------------------------------------
-- V65：会话与工作区书签解耦（cwd 直存 + 会话级模型/权限覆写）
--
-- 1. session.workspace_id 退场，改由 session.cwd 直接持有规范化宿主目录路径，
--    同时增加会话级 permission_mode / model_id 覆写列（NULL 表示继承全局默认），
--    使多 worktree 并发会话天然隔离，互不污染。
-- 2. pending_task / scheduled_task 同步由 workspace_id 切换为 cwd。
-- 3. 不兼容旧会话数据，脚本可重入。
-- ------------------------------------------------------------
ALTER TABLE session ADD COLUMN IF NOT EXISTS cwd VARCHAR(1024) NULL;
CREATE INDEX IF NOT EXISTS idx_session_cwd ON session (cwd);
ALTER TABLE session ADD COLUMN IF NOT EXISTS permission_mode VARCHAR(32) NULL;
ALTER TABLE session ADD COLUMN IF NOT EXISTS model_id BIGINT NULL;
ALTER TABLE session DROP COLUMN IF EXISTS workspace_id;

ALTER TABLE pending_task ADD COLUMN IF NOT EXISTS cwd VARCHAR(1024) NULL;
ALTER TABLE pending_task DROP COLUMN IF EXISTS workspace_id;

ALTER TABLE scheduled_task ADD COLUMN IF NOT EXISTS cwd VARCHAR(1024) NULL;
ALTER TABLE scheduled_task DROP COLUMN IF EXISTS workspace_id;
