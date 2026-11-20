-- ------------------------------------------------------------
-- V25：Token 累计用量（单行 JSON 快照 + 只增账本）
--
-- 为什么不能只 SUM(chat_turn)：
--   删会话会连带删掉 chat_turn（SessionDataPurger#purge → ChatTurnRepository#deleteBySessionIds），
--   而「累计用了多少 token」是账单口径 —— 用户删掉一个会话语义上只是不看了，不该把已经
--   花掉的额度从历史上抹掉。只靠 chat_turn 求和，每删一次会话累计数就往下掉。
--
-- 为什么是两张表：
--   1. token_usage_ledger —— 只增账本，与会话生命周期解耦：一轮（turn）一行，
--      记「这一轮已经计入累计的用量」。删会话不动它，所以历史永不回退。
--      主键是 turn_id 而不是 execution_id：resume 之后框架会带着该执行的**最终**用量
--      再次收口，同一轮的值可能变大；用 turn_id 覆盖写 + 取差值，既能补上增量，
--      又不会把同一轮算两遍。
--   2. token_usage_summary —— 单行 JSON 快照，只给界面读。读它就是读一行、解析一次，
--      不存在 V8 里说的「明细写成 JSON 每行一个大字段」的读放大。
--
-- 为什么账本不按会话/按天切：本需求只要一个总量（用户原话「我只需要看最新的就行」），
--   分组维度一旦落库就变成要长期维护的口径；峰值与连续天数在快照里由标量状态机维护，
--   不需要额外落每日明细。
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS token_usage_ledger (
    -- 一轮一行；turn_id 就是 chat_turn.id，删会话后本行仍然保留。
    turn_id          BIGINT NOT NULL PRIMARY KEY,
    -- 归属会话，仅供排查（不改统计口径；会话删掉后这里会指向一个不存在的 id）。
    session_id       BIGINT NULL,
    -- 该轮收口时的本地日（yyyy-MM-dd）切片，供按天对账与排查。
    stat_day         VARCHAR(10) NULL,
    input_tokens     BIGINT NOT NULL DEFAULT 0,
    output_tokens    BIGINT NOT NULL DEFAULT 0,
    total_tokens     BIGINT NOT NULL DEFAULT 0,
    cache_tokens     BIGINT NOT NULL DEFAULT 0,
    reasoning_tokens BIGINT NOT NULL DEFAULT 0,
    -- 该轮任务用时（毫秒）；任一端缺失时为 NULL，不猜 0。
    task_millis      BIGINT NULL,
    create_time      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_token_usage_ledger_day ON token_usage_ledger (stat_day);

-- 单行快照：主键固定 1（同 user_configs 的单例先例），JSON 正文在 payload。
CREATE TABLE IF NOT EXISTS token_usage_summary (
    id           BIGINT NOT NULL PRIMARY KEY,
    -- 乐观锁列：并发收尾时靠它判定「读到的那一版还是不是最新」。
    version      BIGINT NOT NULL DEFAULT 1,
    -- JSON 正文。大小恒定（只存标量，几百字节），不做每日明细，因此不存在写放大。
    payload      CLOB NOT NULL,
    refreshed_at TIMESTAMP(3) NULL,
    create_time  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);
