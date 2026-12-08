-- V48：用户消息附件元数据（CLOB JSON，统一承载图片与文件附件引用）

ALTER TABLE session_message ADD COLUMN IF NOT EXISTS attachments CLOB NULL;
