-- Agent / 工作空间 / 团队三张配置表退休（V45）
--
-- agent / workspace / team 已全部转为 JSON 文件存储，库内只剩历史影子记录，
-- 没有任何读写路径。数据位置：config/agents.json、config/workspaces.json、config/teams.json。
--
-- 为什么 V1 仍保留建表：与 V44 同理，历史脚本一律不改，由本脚本在最后统一删除。
--
-- 为什么这里允许 DROP：本文件名登记在 H2SchemaInitializer 的退休契约里，只能删清单内的表；
-- 其它脚本中的 DROP / TRUNCATE 仍然一律拒绝（见 SchemaScriptLoader#requireNonDestructive）。
DROP TABLE IF EXISTS agent, workspace, team;
