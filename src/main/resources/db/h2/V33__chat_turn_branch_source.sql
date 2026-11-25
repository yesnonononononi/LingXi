-- ------------------------------------------------------------
-- V33：会话分叉复制出的轮次带上「来源轮次」
--
-- 为什么需要这一列：分叉要把历史轮次整组复制到新会话，用量列（total/input/output…）必须
--   原样保留，否则分叉会话里的历史轮次就看不到自己花了多少 token。
--   但全库用量对账（TurnUsageReconcileMapper.findPending）是按 chat_turn 逐行扫的：
--   复制行的主键是新的，账本里没有它，于是同一笔消耗会被再算一遍。
--   有这一列，对账只需加一个 branch_source_turn_id IS NULL 的谓词，
--   既保住历史展示，又不让账单翻倍。
--
-- 语义：NULL = 用户真实发生的轮次；非 NULL = 该行由「分叉自 xxx 轮」复制而来。
--   它同时是审计线索：想知道某轮是从哪一轮分出来的，直接看这一列。
-- ------------------------------------------------------------
ALTER TABLE chat_turn ADD COLUMN IF NOT EXISTS branch_source_turn_id BIGINT NULL;

CREATE INDEX IF NOT EXISTS idx_chat_turn_branch_source ON chat_turn (branch_source_turn_id);
