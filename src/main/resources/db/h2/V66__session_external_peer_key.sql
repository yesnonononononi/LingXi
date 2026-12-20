-- 外部标准 ACP Agent 委派子会话标识（与本地子会话的 agent_id 正交，不污染 SessionSource / agent_id）
ALTER TABLE session ADD COLUMN external_peer_key VARCHAR(128) DEFAULT NULL;
CREATE INDEX idx_session_root_external_peer ON session(root_session_id, external_peer_key);
