-- ------------------------------------------------------------
-- V36：通用子代理委派
--
-- 两处标记，各管一件事：
--   ① user_configs.sub_agent_mode —— 非团队会话是否允许委派子代理（全局开关，
--      落在设置页「团队协同」的高级配置里）。
--   ② agent.delegatable           —— 该 Agent 是否可作为委派目标；只有为真的才进可选目录。
--
-- 为什么不复用 team_id：团队是组织容器，委派是执行期能力。把「能不能委派」写成
-- 「属于哪个团队」，正是此前必须先建团队才能用子代理的根因 —— 两个语义正交，
-- 修在一列上迟早再漂移。
--
-- 默认 FALSE 保持既有行为：升级后不开开关，工具清单与提示词逐字不变。
-- ------------------------------------------------------------
ALTER TABLE user_configs ADD COLUMN IF NOT EXISTS sub_agent_mode BOOLEAN DEFAULT FALSE;
ALTER TABLE agent ADD COLUMN IF NOT EXISTS delegatable BOOLEAN DEFAULT FALSE;
