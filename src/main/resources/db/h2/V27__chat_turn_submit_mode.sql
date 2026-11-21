-- 轮次的「发送意图」快照：这条消息当初是以什么模式发出去的、在哪个会话目标下执行。
--
-- 为什么必须落库：require_plan 只活在当轮运行配置里，刷新页面后连后端都不知道
--   那条用户消息当初是不是计划模式，界面只能靠猜 —— 而猜就是造假。
-- 为什么放 chat_turn 不放 session_message：意图是「这一轮发送」的属性，与轮次同生命周期；
--   消息表一轮有多条（user/assistant/tool），塞进去等于重复存 N 份还要保证一致。
-- 为什么 submit_mode 是字符串而非布尔：发送意图还会长（计划/普通/将来的其他模式），
--   布尔意味着每加一种就再加一列，属打补丁。
-- 老数据：默认 AUTO，历史轮次不显示模式标签 —— 没有这个事实就不许猜。
ALTER TABLE chat_turn ADD COLUMN IF NOT EXISTS submit_mode VARCHAR(32) NOT NULL DEFAULT 'AUTO';

-- 本轮受理时生效的会话目标（session_goal.id）；NULL = 本轮没有目标。
-- 目标正文会随重设覆盖，所以只记 id 不记正文：要正文时按 id 回查，避免同一段
-- 2000 字文本在每轮里重复存一份。
ALTER TABLE chat_turn ADD COLUMN IF NOT EXISTS goal_id BIGINT NULL;
