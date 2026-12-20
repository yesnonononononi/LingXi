-- 邮箱归属从「收件 Agent」升级为「收件会话」：同一根会话下同一 Agent 可以有多路并行子会话
-- （见 V67 的 session.seq），各自需要一个邮箱，否则第 1 路与第 2 路的协作文书会互相抢读。
-- 旧唯一索引必须先撤：它建在 (workflow_execution_id, recipient_agent_id) 上，不让位就挡住同根同 Agent 的第二把邮箱。
DROP INDEX IF EXISTS uk_email_workflow_recipient;

ALTER TABLE email ADD COLUMN IF NOT EXISTS recipient_session_id BIGINT NULL;

-- 升级前旧的收件归属只有「收件 Agent」：它是哪个会话的邮箱，只能从会话归属反推，
-- 否则旧邮箱在新键下永远查不到，升级瞬间未读的协作邮件会被静默丢掉。
-- ① 同根同 Agent 的子会话（升级前同根同 Agent 至多一路）；
-- ② 主理人邮箱 = 根会话自身（根会话的 executor_agent_id 即主理人角色）；
-- ③ 裸模型根的哨兵角色 0（无 Agent 绑定）→ 根会话本身。
UPDATE email e
SET recipient_session_id = COALESCE(
        (SELECT s.id FROM session s
          WHERE s.root_session_id = e.workflow_execution_id
            AND s.agent_id = e.recipient_agent_id
          ORDER BY COALESCE(s.seq, 0) DESC, s.id DESC LIMIT 1),
        (SELECT r.id FROM session r
          WHERE r.id = e.workflow_execution_id
            AND r.executor_agent_id = e.recipient_agent_id),
        CASE WHEN e.recipient_agent_id = 0 THEN e.workflow_execution_id END)
WHERE e.recipient_session_id IS NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_email_workflow_session ON email (workflow_execution_id, recipient_session_id);

-- 发信方会话：回应判定按会话比对（回信落在等待者的邮箱、来自主理人所在会话），不再按 Agent 比对。
ALTER TABLE email_message ADD COLUMN IF NOT EXISTS sender_session_id BIGINT NULL;
