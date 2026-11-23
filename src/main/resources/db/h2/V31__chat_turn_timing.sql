-- ------------------------------------------------------------
-- V31：轮次级模型时序（模型用时 / 首 token / 轮数）
--
-- 为什么需要：会话统计的「模型用时、首 token 平均、输出速度」是会话级 SUM/AVG，
--   但必须从每轮 raw 值聚合，不能拿 started_at→completed_at 反推 —— 那段包含挂起与
--   等待审批的时间，会把一次等审批的轮次算成几分钟的「模型用时」。
--
-- 数据来源（框架终态事件 ExecutionTiming）：
--   model_ms     各 loop round 模型墙钟之和（含工具前后的多次模型调用）；
--   ttft_ms      仅首个 loop round 的首 token 延迟（用户等首字），非流式为 NULL；
--   model_round_count  参与计时的 loop round 数。
--   输出速度 TPS = SUM(output_token_count) / SUM(model_ms - COALESCE(ttft_ms,0))，读时现算，不落库。
--
-- 为什么可空：历史行无此信息；NULL = 未知（≠ 0），聚合时跳过，绝不当 0 参与平均。
-- ------------------------------------------------------------
ALTER TABLE chat_turn ADD COLUMN IF NOT EXISTS model_ms BIGINT NULL;
ALTER TABLE chat_turn ADD COLUMN IF NOT EXISTS ttft_ms BIGINT NULL;
ALTER TABLE chat_turn ADD COLUMN IF NOT EXISTS model_round_count INT NULL;
