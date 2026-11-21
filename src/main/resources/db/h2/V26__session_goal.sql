-- ------------------------------------------------------------
-- V26：会话级目标（/goal）
--
-- 为什么挂在会话上：根执行每轮 beginRoot 都会换新 id，按执行 id 存的会话级事实
-- 下一轮就查不到（邮箱业务键已经踩过同一个坑）。目标必须跨轮、跨重启存活。
--
-- 为什么每会话只有一行：目标被重设时覆盖写，不堆历史行。轮次与停滞痕迹必须跟着
-- 新目标清零，否则「上个目标跑了 19 轮」会让新目标第一轮就被判超预算。
--
-- 状态口径：ACTIVE 参与注入与判定；ACHIEVED / BLOCKED / ABANDONED 都只保留回看事实，
-- 不再进模型上下文。BLOCKED 表示「卡住等人工」，不是失败——记成失败会让排障的人
-- 去查一个不存在的故障。
--
-- 列类型：正文与失败摘要都有上界（领域模型里逐列约束），所以用有界 VARCHAR，
-- 不放进 CLOB 大文本清单（附录 A.2 的 CLBO 集合必须与脚本逐列相等）。
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS session_goal (
    id                   BIGINT        NOT NULL PRIMARY KEY,
    session_id           BIGINT        NOT NULL,
    goal_text            VARCHAR(2000) NOT NULL,
    accept_kind          VARCHAR(16)   NOT NULL,
    accept_command       VARCHAR(1000) NULL,
    status               VARCHAR(16)   NOT NULL,
    goal_rounds          INTEGER       NOT NULL DEFAULT 0,
    stall_count          INTEGER       NOT NULL DEFAULT 0,
    last_gap             VARCHAR(800)  NULL,
    last_gap_fingerprint VARCHAR(64)   NULL,
    create_at            TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_at            TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

-- 每会话至多一行：库侧保证，重设目标不会变成两行并行生效。
CREATE UNIQUE INDEX IF NOT EXISTS uk_session_goal_session ON session_goal (session_id);
