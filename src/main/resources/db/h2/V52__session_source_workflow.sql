-- 将工作流节点子会话与历史触发过工作流的普通主会话统一归口为 source = 'WORKFLOW'
-- （root_session_id = 0 表示工作流主会话，root_session_id != 0 表示工作流节点子会话）。
UPDATE session SET source = 'WORKFLOW' WHERE source = 'WORKFLOW_NODE';
UPDATE session SET source = 'WORKFLOW'
WHERE root_session_id = 0
  AND source = 'USER'
  AND id IN (SELECT DISTINCT session_id FROM workflow_runtime);
