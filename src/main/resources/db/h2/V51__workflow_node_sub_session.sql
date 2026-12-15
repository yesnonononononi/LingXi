-- 为节点运行实例补充绑定子会话标识，使前端在节点执行中与刷新后都能直达其过程轨迹。
ALTER TABLE workflow_node_runtime ADD COLUMN IF NOT EXISTS sub_session_id BIGINT NULL;
