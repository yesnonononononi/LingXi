-- ------------------------------------------------------------
-- V77：会话归属项目目录（project_dir）
--
-- cwd 持有会话实际运行的物理工作目录（工作树会话指向工作树路径）；
-- project_dir 持有逻辑归属的项目目录（普通会话默认同 cwd，工作树会话指向发起时的项目主目录），
-- 供侧栏项目分组与工作区级联清理使用，删掉工作树后历史会话归属不丢失。
-- ------------------------------------------------------------
ALTER TABLE session ADD COLUMN IF NOT EXISTS project_dir VARCHAR(1024) NULL;
CREATE INDEX IF NOT EXISTS idx_session_project_dir ON session (project_dir);
