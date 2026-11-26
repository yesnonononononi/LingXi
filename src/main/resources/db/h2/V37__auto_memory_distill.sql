-- ------------------------------------------------------------
-- V37：执行收口后自动旁路沉淀记忆开关
--
-- user_configs.auto_memory_distill —— 执行正常收口后是否旁路提取
-- 客观事实、用户纠偏并沉淀到工作记忆、项目 wiki 与用户长期记忆。
-- 默认 FALSE：避免未配压缩模型或升级后在后台静默发起额外模型调用。
-- ------------------------------------------------------------
ALTER TABLE user_configs ADD COLUMN IF NOT EXISTS auto_memory_distill BOOLEAN DEFAULT FALSE;
