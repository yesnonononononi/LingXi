-- ------------------------------------------------------------
-- V43：指令预测的度量口径
--
-- 为什么需要 prompt_version：预测提示词与投喂的上下文一旦变化，历史结果就不再是同口径的样本。
--   统计接受率必须按版本分桶，否则新旧口径混算，数字好看但等于自欺。
--   存量行一律视为 BASELINE(1) —— 那时只投喂「本轮提问 + 本轮 Agent 正文」，没有任何历史上下文。
--
-- 为什么用 accepted_at 而不是布尔列：时间戳能留下「第一次被采纳的时刻」，
--   也让重复上报天然幂等（UPDATE 条件 accepted_at IS NULL，第二次命中 0 行）。
--
-- update_time 仍然不带 ON UPDATE：本表以「一轮一行、插入为主」，
--   接受上报由仓储显式写 update_time，与 H2SchemaPoConsistencyTest 的豁免清单一致。
-- ------------------------------------------------------------
ALTER TABLE instruction_predict ADD COLUMN IF NOT EXISTS prompt_version INT DEFAULT 1;
ALTER TABLE instruction_predict ADD COLUMN IF NOT EXISTS accepted_at TIMESTAMP(3) DEFAULT NULL;

-- 存量行（本脚本之前生成的）没有版本标记，按基线口径补齐。
UPDATE instruction_predict SET prompt_version = 1 WHERE prompt_version IS NULL;
