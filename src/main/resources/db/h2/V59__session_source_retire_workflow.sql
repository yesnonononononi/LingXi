-- V59：工作流下线后 source = 'WORKFLOW' 已不再是合法来源，存量行统一回落为普通会话行。
UPDATE session SET source = 'USER' WHERE source = 'WORKFLOW';
