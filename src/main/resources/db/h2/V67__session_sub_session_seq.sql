-- 同根会话下同 Agent（或同外部 ACP peer）的「第几路」子会话编号。
-- 只负责同根同目标内的展示编号与唯一，不承担历史身份：真身永远是 session.id。
-- 根会话、侧栏会话与其它非子会话行恒为 NULL（唯一索引对 NULL 不互斥，因此互不占号）。
ALTER TABLE session ADD COLUMN IF NOT EXISTS seq INTEGER NULL;

-- 本地子代理：同一根会话下同一 Agent 最多一路 seq；root_session_id 与 agent_id 任一为 NULL 时不互相占号。
CREATE UNIQUE INDEX IF NOT EXISTS uk_session_root_agent_seq ON session (root_session_id, agent_id, seq);

-- 外部标准 ACP 子会话的孪生索引：本地行的 external_peer_key 为 NULL，两者互不干扰。
CREATE UNIQUE INDEX IF NOT EXISTS uk_session_root_peer_seq ON session (root_session_id, external_peer_key, seq);
