-- V63：用户消息与待发送任务的结构化输入 Schema（CLOB JSON，承载代码行评论与图片截取评论语义数据）

ALTER TABLE session_message ADD COLUMN IF NOT EXISTS input_schemas CLOB NULL;
ALTER TABLE pending_task    ADD COLUMN IF NOT EXISTS input_schemas CLOB NULL;
