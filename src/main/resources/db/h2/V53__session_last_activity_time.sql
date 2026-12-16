-- 会话「最后活动时间」：侧栏排序与「多久没动过」标签的唯一口径。
--
-- update_time 承担不了这件事：它是普通技术时间戳 —— 点开未读、置顶、改名、执行终结回写用量
-- 都会把它刷新，而既有会话的后续轮次写消息根本不动 session 行。所以另立一列，
-- 只由「消息落库」这一件真实活动推进。
--
-- 新会话的初值就是创建时刻：走列默认值，插入时不必显式赋值。
-- 不带 ON UPDATE：同一个 UPDATE 语句里 update_time 会被自动刷新，若这列也跟着刷新，
-- 一次置顶/已读又把它污染回原样。
ALTER TABLE session ADD COLUMN IF NOT EXISTS last_activity_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP;

-- 历史数据回填：有消息的取最后一条消息的落库时间，没有消息的取创建时间。
UPDATE session SET last_activity_time = COALESCE(
    (SELECT MAX(m.create_time) FROM session_message m WHERE m.session_id = session.id),
    create_time);
