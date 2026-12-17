-- V58：Agent 工作流功能下线，运行实例两张表退场（模板本就存 JSON 文件，不在库里）。
DROP TABLE IF EXISTS workflow_node_runtime, workflow_runtime;
