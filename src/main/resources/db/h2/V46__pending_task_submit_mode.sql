-- 待发送任务的发送意图从布尔升级为三态：AUTO（普通）/ PLAN（先出方案）/ ASK（只读问答）。
-- 与 chat_turn.submit_mode 同口径（列类型与默认值一致），旧布尔列的值一次性平移后删除，
-- 不留「两个字段各说一套」的并存状态。
ALTER TABLE pending_task ADD COLUMN IF NOT EXISTS submit_mode VARCHAR(32) NOT NULL DEFAULT 'AUTO';

UPDATE pending_task SET submit_mode = 'PLAN' WHERE require_plan = TRUE AND submit_mode = 'AUTO';

ALTER TABLE pending_task DROP COLUMN IF EXISTS require_plan;
