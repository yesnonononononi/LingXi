-- ------------------------------------------------------------
-- V64：撤掉会话级权限档位（session.permission_mode 退场）
--
-- 为什么删：审批档位不再按会话隔离 —— 它是全局设置（settings.json 的 permissionMode），
--   改一次对全部会话生效。会话行上这一列已没有读侧与写侧，留着只会让「档位到底在哪」
--   出现第二个答案（一个永不被读的默认值）。
--   会话级执行绑定仍保留 team_id 与 executor_agent_id 两列。
-- ------------------------------------------------------------
ALTER TABLE session DROP COLUMN IF EXISTS permission_mode;
