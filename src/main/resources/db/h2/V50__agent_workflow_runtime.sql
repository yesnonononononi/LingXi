-- ------------------------------------------------------------
-- V50：Agent 工作流运行实例（workflow_runtime / workflow_node_runtime）
--
-- 存储分工：模板（workflow / workflow_node）是「标题 + 节点图」的整份聚合，落
-- config/workflows.json，一次原子写；运行实例是随执行不断推进的行，落 H2 由库侧保证顺序与索引。
--
-- 为什么节点运行要冻结配置：模板随时会被改，运行中的实例必须按启动那一刻的 agent / task /
-- 跳转指针跑完，否则用户改一次标题就能让在跑的任务跑到别的分支。
--
-- 指针口径：workflow_runtime.entry_node_id / current_node_id 指向 workflow_node_runtime.id；
-- workflow_node_runtime.next_id_if_* 保留模板节点 id（见 template_node_id），
-- 跳转时按 template_node_id 反查同一运行实例里的行。
--
-- 时间列统一 TIMESTAMP(3)（UTC 墙钟）；task / output / err_msg 都是无上界文本，走 CLOB。
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS workflow_runtime (
    id               BIGINT       NOT NULL PRIMARY KEY,
    workflow_id      BIGINT       NOT NULL,
    workflow_title   VARCHAR(200) NOT NULL,
    workflow_version INT          NOT NULL,
    session_id       BIGINT       NOT NULL,
    turn_id          BIGINT       NULL,
    entry_node_id    BIGINT       NULL,
    current_node_id  BIGINT       NULL,
    status           VARCHAR(32)  NOT NULL DEFAULT 'PREPARED',
    input_tokens     BIGINT       NOT NULL DEFAULT 0,
    output_tokens    BIGINT       NOT NULL DEFAULT 0,
    duration_ms      BIGINT       NULL,
    version          INT          NOT NULL DEFAULT 1,
    start_at         TIMESTAMP(3) NULL,
    end_at           TIMESTAMP(3) NULL,
    create_at        TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_at        TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_workflow_runtime_session ON workflow_runtime (session_id, create_at);
CREATE INDEX IF NOT EXISTS idx_workflow_runtime_workflow ON workflow_runtime (workflow_id, create_at);

CREATE TABLE IF NOT EXISTS workflow_node_runtime (
    id                  BIGINT       NOT NULL PRIMARY KEY,
    workflow_runtime_id BIGINT       NOT NULL,
    session_id          BIGINT       NOT NULL,
    turn_id             BIGINT       NULL,
    template_node_id    BIGINT       NOT NULL,
    agent_id            BIGINT       NOT NULL,
    agent_name          VARCHAR(128) NULL,
    title               VARCHAR(200) NOT NULL,
    task                CLOB         NOT NULL,
    next_id_if_success  BIGINT       NULL,
    next_id_if_fail     BIGINT       NULL,
    sort_order          INT          NOT NULL DEFAULT 0,
    pos_x               INT          NOT NULL DEFAULT 0,
    pos_y               INT          NOT NULL DEFAULT 0,
    status              VARCHAR(32)  NOT NULL DEFAULT 'PREPARED',
    exec_count          INT          NOT NULL DEFAULT 0,
    output              CLOB         NULL,
    err_msg             CLOB         NULL,
    input_tokens        BIGINT       NOT NULL DEFAULT 0,
    output_tokens       BIGINT       NOT NULL DEFAULT 0,
    duration_ms         BIGINT       NULL,
    version             INT          NOT NULL DEFAULT 1,
    start_at            TIMESTAMP(3) NULL,
    end_at              TIMESTAMP(3) NULL,
    create_at           TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_at           TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_wf_node_rt_run_order ON workflow_node_runtime (workflow_runtime_id, sort_order);
CREATE INDEX IF NOT EXISTS idx_wf_node_rt_session_turn ON workflow_node_runtime (session_id, turn_id);
