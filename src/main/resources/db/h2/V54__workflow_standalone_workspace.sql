-- ------------------------------------------------------------
-- 工作流独立建模：运行实例直接归属工作区，不再寄生于聊天主会话。
--
-- 1. workflow_runtime 增加可空 workspace_id（允许无工作区运行），并从历史绑定的会话回填；
-- 2. 放宽旧 session_id 列为可空：历史列保留用于只读审计，新运行不再写入聊天 session_id；
-- 3. 只有「名下没有任何聊天记录的空壳工作流主会话」保持 source = 'WORKFLOW'（新口径下自动隐藏），
--    真正聊过天的会话恢复为 USER，避免它们从侧栏消失。
-- ------------------------------------------------------------
ALTER TABLE workflow_runtime ADD COLUMN IF NOT EXISTS workspace_id BIGINT NULL;

CREATE INDEX IF NOT EXISTS idx_workflow_runtime_workspace ON workflow_runtime (workspace_id, create_at);
CREATE INDEX IF NOT EXISTS idx_workflow_runtime_status ON workflow_runtime (status, create_at);

UPDATE workflow_runtime r
SET workspace_id = (
    SELECT s.workspace_id
    FROM session s
    WHERE s.id = r.session_id
)
WHERE r.workspace_id IS NULL
  AND r.session_id IS NOT NULL;

ALTER TABLE workflow_runtime ALTER COLUMN session_id SET NULL;
ALTER TABLE workflow_node_runtime ALTER COLUMN session_id SET NULL;

UPDATE session s
SET source = 'USER'
WHERE s.root_session_id = 0
  AND s.source = 'WORKFLOW'
  AND (
      EXISTS (SELECT 1 FROM chat_turn t WHERE t.session_id = s.id)
      OR EXISTS (SELECT 1 FROM session_message m WHERE m.session_id = s.id)
  );
