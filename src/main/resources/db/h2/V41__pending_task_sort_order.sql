-- ------------------------------------------------------------
-- V41：待发送队列的显式排序键（pending_task.sort_order）
--
-- 为什么需要：V23 用雪花 id 兼作同会话内的派发顺序（order by id），于是「顺序」不是一个可写的
--   事实 —— 用户没办法把第 3 条挪到第 1 条前面。改 id 不可行：id 还是主键，也是
--   command_id 为空时「一行只受理一次」的幂等键兜底值（String.valueOf(id)）。
--
-- 为什么回填 = id：老队列的顺序与 id 顺序完全一致，回填后行为零变化，不需要额外运维动作；
--   新行也仍以雪花 id 作初值，天然落在队尾。
--
-- 为什么先允许 NULL 再回填：H2 不能给已有数据的表直接加 NOT NULL 列（除非配常量默认值），
--   而「默认值 = 自身 id」没有常量写法。新行由 PO 显式写入，读取只按该列排序。
--
-- 为什么换索引：所有查询都是「某会话按顺序取」，旧索引 (session_id, id) 已不再等于结果顺序。
-- ------------------------------------------------------------
ALTER TABLE pending_task ADD COLUMN IF NOT EXISTS sort_order BIGINT NULL;

UPDATE pending_task SET sort_order = id WHERE sort_order IS NULL;

DROP INDEX IF EXISTS idx_pending_task_session;

CREATE INDEX IF NOT EXISTS idx_pending_task_session_order ON pending_task (session_id, sort_order);
