-- ------------------------------------------------------------
-- 活动热力图：按天聚合的覆盖索引
--
-- V1 只给 session_message 建了 (session_id, id)，时间维度没有索引。
-- 热力图要「按 type 等值 + 按 create_time 切年范围」再 GROUP BY，缺索引会退化成全表扫描。
--
-- 列顺序不能反：type 选择性强，放前面才能把扫描量限死在要统计的那一类消息上；
-- 反过来 (create_time, type) 会先扫满一年的全部消息再逐行过滤。
-- ------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_session_msg_type_time ON session_message (type, create_time);
