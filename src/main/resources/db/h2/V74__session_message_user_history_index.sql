-- ------------------------------------------------------------
-- 会话内完整用户消息历史游标分页索引
--
-- 按 (session_id, type, id) 复合索引直接定位单会话的 USER 消息分片：
-- 既支撑游标倒序分页（WHERE session_id = ? AND type = 'USER' AND id < ? ORDER BY id DESC LIMIT ?），
-- 也支撑覆盖计数（COUNT(*)），避免扫描同会话内的海量 AI / TOOL 行。
-- ------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_session_msg_session_type_id ON session_message (session_id, type, id);
