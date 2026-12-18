-- ------------------------------------------------------------
-- V61：执行绑定状态（团队 / 单 Agent / 权限档位 / 发送意图）落到会话行
--
-- 为什么落到 session 行：这四项回答的是「这一次执行按什么身份、什么档位、什么意图跑」，
--   它们的真源就是会话本身。放在全局设置里意味着改一次设置打穿全部会话（且切会话残留），
--   拆独立表又与会话 1:1、无多版本需求（历史已在 chat_turn / 执行快照里）。
--   team_id 本就在本表，新列与它同处一行，一起读写。
--
-- executor_agent_id：单 Agent 执行体，NULL = 本会话不是单 Agent 会话（按无 Agent 运行）。
-- permission_mode ：会话档位，只取可选档位（不含只随只读意图生效的 READ_ONLY_REVIEW）；
--                   非空列 + 默认值，档位没有「空」这一态。
-- submit_mode     ：会话当前发送意图（AUTO / PLAN / ASK），与 chat_turn.submit_mode 同口径。
-- ------------------------------------------------------------
ALTER TABLE session ADD COLUMN IF NOT EXISTS executor_agent_id BIGINT;
ALTER TABLE session ADD COLUMN IF NOT EXISTS permission_mode VARCHAR(32) NOT NULL DEFAULT 'APPROVAL_REQUIRED';
ALTER TABLE session ADD COLUMN IF NOT EXISTS submit_mode VARCHAR(32) NOT NULL DEFAULT 'AUTO';
