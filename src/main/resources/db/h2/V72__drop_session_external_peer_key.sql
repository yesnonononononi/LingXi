-- 外部 ACP 智能体已统一收编为 AgentKind.EXTERNAL 并经 agent_id 归属子会话，移除历史 external_peer_key 列及索引。
DROP INDEX IF EXISTS uk_session_root_peer_seq;
DROP INDEX IF EXISTS idx_session_root_external_peer;
ALTER TABLE session DROP COLUMN IF EXISTS external_peer_key;
