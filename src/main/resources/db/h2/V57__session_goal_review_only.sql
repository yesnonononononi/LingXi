-- ------------------------------------------------------------
-- V57：会话目标只保留只读审查一档验收（/goal）
--
-- 命令型（按固定命令退出码判定）与人工验收已从目标机制删除，验收方式不再是可变字段：
-- accept_kind / accept_command 两列不再有任何读写方，留在表里只会让「目标怎么验收」
-- 出现两个各说一套的来源。
-- ------------------------------------------------------------
ALTER TABLE session_goal DROP COLUMN IF EXISTS accept_kind;
ALTER TABLE session_goal DROP COLUMN IF EXISTS accept_command;
