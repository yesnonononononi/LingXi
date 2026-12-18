-- ------------------------------------------------------------
-- V62：请求邮件上的「等待主理人回信」登记（send_mail_to_agent 的 wait 参数）
--
-- 等待态 = 「存在一封由本次执行发出、登记了等待、且尚未被回应的请求邮件」，
-- 唯一存储位就是这一列：非空即表示该执行本轮收尾时要挂起等主理人回信。
-- 它与邮件行同一次 INSERT 写入，等待事实与投递事实不会分离。
--
-- 不需要显式清除：回信一旦由本执行认领并交付、或在本轮已注入，等待判据立刻为假。
-- 残留的旧值只对「同一个执行 id」有效，新执行的 id 不命中，不会挡住同一 Agent 的新一轮委派，
-- 也不参与取信、回执、唤醒等任何其它判据。
--
-- 用普通索引（不用唯一索引）：一次执行可以登记多封请求，判据按执行 id 等值查。
-- ------------------------------------------------------------
ALTER TABLE email_message ADD COLUMN IF NOT EXISTS await_reply_execution_id BIGINT NULL;

CREATE INDEX IF NOT EXISTS idx_email_message_await_reply ON email_message (await_reply_execution_id);
