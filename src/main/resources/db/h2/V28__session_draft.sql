-- ------------------------------------------------------------
-- V28：空会话预建（草稿会话）+ 会话名是否仍由系统自动生成
--
-- 为什么 draft_key 是**单列可空唯一索引**：
--   草稿会话在用户点「新会话」时就入库，同一工作空间只应该有一个待发草稿。
--   唯一键必须只落在 draft_key 一列上：取值 'cwd:<hash>' 或 'cwd:none'（未选工作目录），
--   由 WorkspaceDirResolver#draftKeyForCwd 算出 —— 去重粒度是工作目录，不是 workspaceId。
--   一旦首条消息落库就把 draft_key 置 NULL 让位。
--
--   绝对不要换成 (workspace_id, is_draft) 组合唯一索引：
--   首条消息之后 draft_key 变成 NULL，组合键退化为 (workspace_id, FALSE)，
--   同一 workspace 的第二个真实会话立刻撞唯一键 —— 等于「一个 folder 只能有一个会话」。
--
-- 为什么可空：唯一索引对多行 NULL 不冲突（H2 与 MySQL 同语义），这正是本方案能
--   「首条消息后置 NULL 让位、且不限制同工作空间多个真实会话」的前提。
--   历史行不回填：历史会话都不是草稿，NULL 即「非草稿」，语义天然成立。
--
-- 为什么 name_auto 单独一列：首条消息受理时要用提问内容改名，
--   但用户手动改过名的会话不能覆盖。是否「还是自动名」必须能被判出来，
--   不能靠「名字 == 新会话」这种猜法（用户完全可以自己起名叫「新会话」）。
--
-- 脚本可重入：沿用 V22 的 IF NOT EXISTS 写法（H2 的 DDL 隐式提交，半途失败回滚不掉）。
-- ------------------------------------------------------------
ALTER TABLE session ADD COLUMN IF NOT EXISTS draft_key VARCHAR(64) NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_session_draft ON session (draft_key);

ALTER TABLE session ADD COLUMN IF NOT EXISTS name_auto BOOLEAN NOT NULL DEFAULT TRUE;
