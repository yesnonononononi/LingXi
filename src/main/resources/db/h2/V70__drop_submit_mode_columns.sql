-- ------------------------------------------------------------
-- V69：把「只读 / 问答 / Plan 模式」拆成 4 档权限 + 单轮 /plan（发送模式三列退场）
--
-- 为什么删：发送模式这个维度被拆开了 —— 权限档位挂在 Agent 记录上（只读访问 / 审批模式 /
--   危险审批 / 完全访问 四档全可选，全局权限就是默认智能体那一档），/plan 只剩单轮指令开关，
--   既不落会话状态也不落轮次。三列已没有读侧与写侧。
--   待发送队列需要记住排队中的 /plan 意图，用布尔列 plan 替代；旧 submit_mode 数据不做迁移
--   （列与取值一并退场）。
-- ------------------------------------------------------------
ALTER TABLE session DROP COLUMN IF EXISTS submit_mode;
ALTER TABLE chat_turn DROP COLUMN IF EXISTS submit_mode;

ALTER TABLE pending_task ADD COLUMN IF NOT EXISTS plan BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE pending_task DROP COLUMN IF EXISTS submit_mode;
