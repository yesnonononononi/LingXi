-- ------------------------------------------------------------
-- V42：侧栏聊天（Side Chat）的会话维度
--
-- 侧栏会话 = 以某个会话（根或子）的已提交上下文为基架、独立执行的旁路对话。
-- 三条不变式（改表前先读）：
--   1) root_session_id 恒为 0：侧栏要独立根执行资格，才能与主会话并存执行。
--      填成来源会话 id 就会被 Session#isSubSession() 认成子代理会话，
--      进而进入根视图槽位与唤醒链路，污染主会话的挂起/唤醒语义。
--   2) 会话种类复用 session.source（扩 SIDE），不新增 kind 列：
--      「不混进主列表」与定时任务审计会话是同一类判据，一个谓词两处受益。
--   3) side_source_session_id 写一次即定，之后不改，语义是「依附」而非分叉的「平等副本」。
--
-- 为什么 side_source_session_id 要独立成列而不是复用 branch_source_session_id：
--   分叉出来的会话是用户的平等副本，删原会话不删它；侧栏是依附关系，
--   删来源会话必须连带删除（SessionDataPurger）。两者生命周期不同，不能共用一列。
-- ------------------------------------------------------------
ALTER TABLE session ADD COLUMN IF NOT EXISTS side_source_session_id BIGINT NULL;

-- 删除级联要按「整棵会话树的 id 集合」反查依附其上的侧栏会话，逐值等值查找走这条索引。
CREATE INDEX IF NOT EXISTS idx_session_side_source ON session (side_source_session_id);

-- 会话列表分页与计数共用 (root_session_id, source)：
-- 侧栏会话与主会话共用 root_session_id = 0 这个桶，列表要按 source 把侧栏筛掉。
-- 不替换 idx_root_session_id —— 会话树查询（id = ? OR root_session_id = ?）仍要它。
-- 不给 source 单独建索引：0 桶里 USER 占绝对多数，单列选择性极差。
CREATE INDEX IF NOT EXISTS idx_session_root_source ON session (root_session_id, source);
