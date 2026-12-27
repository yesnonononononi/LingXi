-- ------------------------------------------------------------
-- 会话纯用户消息检索投影表（只追加、无 CLOB 跳读）
--
-- 只收录主列表可见根会话的纯用户提问文本（已剥离 JSON 壳与 base64 图片、转小写、截断至 2048 字符），
-- 随 session_message 同事务增删，避免直接对 session_message.content(CLOB JSON) 做 LIKE 全表扫描。
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS session_user_text (
    message_id  BIGINT PRIMARY KEY,
    session_id  BIGINT NOT NULL,
    turn_id     BIGINT NULL,
    plain_text  VARCHAR(2048) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_session_user_text_session_turn ON session_user_text (session_id, turn_id);
