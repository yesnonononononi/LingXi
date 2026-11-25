-- 模型调用重试策略：空值表示未设置（读取归一为 3 次 / 10 秒，与框架 RetryConfig 缺省一致）。
-- 次数 0 等价于关闭重试，不再单独存开关，避免「开关关了但次数还在」的两套真源。
ALTER TABLE user_configs ADD COLUMN IF NOT EXISTS model_max_retries INT;
ALTER TABLE user_configs ADD COLUMN IF NOT EXISTS model_max_retry_delay_ms INT;
