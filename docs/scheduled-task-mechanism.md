# Agent 定时任务机制

本文件描述 `LingXi` 当前 Agent 定时任务的持久化模型、调度与结算链路、无人值守防暂停拦截、无沙箱权限放宽、应用级全局 SSE 通知及审计会话生命周期。
所有结论均对应 `src/main/resources/db/h2/V38__scheduled_task.sql`、`src/main/java/com/summit/dp/workflow/`、`src/main/java/com/summit/dp/session/` 与 `frontend/src/` 的现有实现。

## 一、设计边界（先看这四条不变量）

1. **进程内单扫调度，不另起 CLI 进程**。`lingxi-h2` 使用 `FILE_LOCK=FS;AUTO_SERVER=FALSE` 单进程独占文件锁，定时调度直接运行在 Spring Boot 主进程内（独立 daemon `ScheduledExecutorService` + 虚拟线程派发），天然复用模型、MCP、Skill、工具集与 `ChatTurn` 状态机。
2. **无人值守绝不人工审批挂起**。定时任务携带 `lingxi.unattended = true` 属性：源头禁用交互、协作委派与定时任务自身工具（`create_plan` / `require_choice` / `call_sub_agent` / `create_scheduled_task` / `list_scheduled_tasks`），命令与越界写文件审批自动降级为直接拒绝（不落审批卡片、不返 `promise`），任何漏网挂起由兜底监听器立即取消。
3. **默认只读 + 显式放宽 + 无沙箱隔离**。默认权限档位为 `READ_ONLY_REVIEW`（放宽自全局 Plan 限定），支持单任务调整为 `DELEGATED_APPROVAL` 或 `FULL_ACCESS`（不允许 `APPROVAL_REQUIRED`）；工作空间强制使用 `WorkspaceType.LOCAL`（未绑定工作空间时为 `WorkspaceType.NONE`），不触发 Windows 专属沙箱。
4. **每次触发独立成会话，任务删除即连带清理**。每次执行通过 `SessionService#createScheduledSession` 新建 `source = SCHEDULED`、`draft_key = NULL` 的正式根会话（不碰草稿复用），普通聊天侧栏默认屏蔽它们；删除定时任务时先经 `SessionService#deleteByScheduledTask` 删掉该任务派生的全部审计会话（连同分叉子会话走会话删除主链路），再删任务定义与持久化附件 —— 审计会话只挂在这个任务上，任务一消失就再没有入口能打开它们，留着只会变成孤儿行。

## 二、持久化结构（V38 + V40）

### 1. `scheduled_task`（调度真源）

| 字段分组 | 关键列 | 语义 |
| --- | --- | --- |
| 任务载荷 | `id`、`title`、`input_text`（CLOB）、`attachments`（CLOB JSON）、`model_id`、`agent_id`、`workspace_id` | 对应 `ChatCommand` 持久化子集；图片附件持久化在 `${lingxi.data.dir}/scheduled-attachments/<taskId>/` |
| 权限与调度 | `permission_mode`、`schedule_type`、`interval_ms`、`cron_expression`、`timezone`、`retry_interval_percent` | 权限默认 `READ_ONLY_REVIEW`；`schedule_type` 为 `FIXED_INTERVAL`（看 `interval_ms`）或 `CRON`（看 `cron_expression` + `timezone`，此时 `interval_ms` 为空） |
| 成功与重试预算 | `target_success_count`、`success_count`、`max_consecutive_retries`、`consecutive_retry_count` | `target_success_count` 为空表示无限循环；连续重试达上限后**归零**并等下一正常周期 |
| 状态与防重入 | `status`、`current_execution_id`、`current_session_id`、`last_run_status`、`last_session_id`、`last_error` | `status` 取值 `ACTIVE` / `RUNNING` / `PAUSED` / `COMPLETED`；单飞抢占索引 `(status, next_run_at)` |
| 时间线（UTC） | `next_run_at`、`last_started_at`、`last_finished_at`、`created_at`、`updated_at` | `next_run_at` 一律由调度规范 `ScheduleSpec#nextAfter(reference)` 给出 |

### 1.1 调度规范（`ScheduleSpec`）

聚合根不认 `interval_ms`，只认两个实现（`com.summit.dp.workflow.domain.scheduled.model`）：

| 实现 | 下次触发点 | 失败重试延迟 |
| --- | --- | --- |
| `FixedIntervalSchedule(intervalMs)` | 参考时刻 `+ intervalMs`（最小 10s） | `max(5000ms, round(intervalMs * retry_interval_percent%))` |
| `CronSchedule(expression, zone)` | 参考时刻之后的第一个日历格点（5 段：分 时 日 月 周） | 固定 60s，且不越过下一个格点（下限 5s） |

- **只收 5 段**：调度器 5 秒一轮扫表，含秒位的 6 段表达式会稳定漂移甚至跳点；解析交给 Spring `CronExpression`（内部补秒位 `0`），不引第三方库。
- **时区随表达式落库**：时间列按 UTC 存，`timezone` 记业务时区，创建时固化；用户之后改系统时区不会让「每天 9 点」漂到别的时刻。
- **无后续格点即收口**：`nextAfter` 返回 `null`（如 `0 0 30 2 *`）时任务直接置 `COMPLETED`，不留「等待中但永不触发」的 `ACTIVE` 任务。
- **停机期间错过的格点最多补跑一次**：`findDue` 用 `next_run_at <= now`，应用重启后立刻触发一次，结算后重算下一格，不做批量追补。
- **历史行无需迁移**：V40 之前写入的行没有 `schedule_type`，判别码缺省即 `FIXED_INTERVAL`，与这些行的实际语义一致。

### 2. `session` 增量列

- `source VARCHAR(16) NOT NULL DEFAULT 'USER'`（`USER` / `SCHEDULED`）。
- `scheduled_task_id BIGINT NULL` + 索引 `idx_session_scheduled_task (scheduled_task_id, create_time)`。
- 两者在 `SessionPO` 上均标注 `FieldStrategy.NEVER`，防止旁路 `updateById` 误覆写。
- `SessionMapper#selectRootPage` 与 `countRoot` 过滤 `source <> 'SCHEDULED'`，普通交互分页与计数不包含定时审计会话。

## 三、调度、结算与启动收口链路

```mermaid
flowchart TD
    Boot["ApplicationReadyEvent"] --> R1["ExecutionStartupReaper @Order(100)"]
    R1 --> R2["ChatTurnStartupReaper @Order(200)"]
    R2 --> R3["ScheduledTaskStartupReaper @Order(250)<br/>扫描 RUNNING → settleFailure(中断) → 恢复 ACTIVE"]
    R3 --> Start["ScheduledTaskDispatcher.startScheduler()<br/>每 5s 扫 ACTIVE & next_run_at <= now"]
    Start --> Claim["createScheduledSession → 预占 executionId<br/>→ claimForRun CAS 置 RUNNING"]
    Claim -->|抢占失败| Cleanup["删除刚才创建的空会话并返回"]
    Claim -->|抢占成功| Prep["tracker.register + 推 STARTED 通知<br/>→ prepareForScheduled(LOCAL/NONE) → admit → submitAsync"]
    Prep -->|受理/提交前异常| FailPre["finishRoot(若已占) + settleFailure"]
    Prep -->|正常异步执行| End["ScheduledTaskTurnPostEndListener (@Order -850)<br/>在执行锁外按 executionId 幂等结算"]
    End -->|completed| S1["successCount+1, retry=0<br/>达标置 COMPLETED, 否则 ScheduleSpec.nextAfter(lastFinishedAt)"]
    End -->|cancelled| S2["retry=0, 保持非 PAUSED 则 ScheduleSpec.nextAfter(lastFinishedAt)"]
    End -->|failed| S3{"consecutiveRetryCount < max?"}
    S3 -->|是| S4["retry+1, next = lastFinishedAt + ScheduleSpec.retryDelayMs<br/>推 RETRY_SCHEDULED"]
    S3 -->|否| S5["retry 归零, status=ACTIVE<br/>next = ScheduleSpec.nextAfter(lastFinishedAt)，推 FAILED"]
```

- **抢占与空会话清理**：`ScheduledTaskRepositoryImpl#claimForRun` 以 `WHERE id = ? AND status = 'ACTIVE' AND next_run_at <= ?` 原子置为 `RUNNING`；若抢占落空，立即删除刚建出的空会话，不留空壳。
- **启动顺序硬约束**：`ScheduledTaskDispatcher` 不在 `@PostConstruct` 中启动，由 `ScheduledTaskStartupReaper`（`@Order(250)`）在 `finally` 中拉起，确保崩在 `RUNNING` 的任务先被收口恢复后再开始扫表，且单条收口异常绝不拖停整个调度器。
- **运行中暂停语义**：用户在任务 `RUNNING` 期间点「暂停」仅将 `status` 置为 `PAUSED` 与 `next_run_at = NULL`，允许本轮跑完；`ScheduledTask#settleSuccess` / `settleFailure` / `settleCancelled` 见当前已是 `PAUSED` 时保留 `PAUSED` 与 `next_run_at = NULL`，不会擅自切回 `ACTIVE`。

## 四、无人值守防暂停与权限放宽落点

| 层次 | 落点 | 作用 |
| --- | --- | --- |
| 属性注入 | `ExecutionOverrides` + `RequestPreparer#prepareForScheduled` | 写入 `ExecutionAttributes.UNATTENDED = true` 与 `SCHEDULED_TASK_ID`；绕开全局沙箱设置改为 `LOCAL` / `NONE` |
| 权限放宽 | `AgentPermissionMode#parseForScheduledTask` | 开放 `READ_ONLY_REVIEW`（默认）/`DELEGATED_APPROVAL`/`FULL_ACCESS`，拒绝 `APPROVAL_REQUIRED` |
| 工具裁剪 | `ToolProcessingContext.unattended` + `ToolListProcessor` | 禁用 `create_plan`、`require_choice` 及所有协作工具（`call_sub_agent` / `peek_teammate_state` / `send_mail_to_agent`） |
| 审批降级 | `CommandPolicyConfig`、`FileWriteApprovalPolicy` | 在 `approvalRegistrar.register` 前截断 `UNATTENDED`，直接返回 `ToolExecuteResult.err(...)`，不写 `tool_call` 卡片、不返 `promise` |
| 工具/Loop 兜底 | `CreatePlanTool`、`RequireChoiceToolExecutor`、`GoalVerifierInterceptor` | `UNATTENDED` 时直接拒绝交互或跳过目标挂起（`InterceptorResult.NONE`） |
| 外部暂停拦截 | `ExecutionLifecycleOrchestratorImpl#pauseSessionExecution` | 对 `Session#isScheduled()` 拒绝暂停，只允许停止（`cancel`） |
| 挂起兜底取消 | `ScheduledTaskSuspensionGuardListener`（`order = -500`） | 监听 `ExecutionSuspendedEvent`，命中 `UNATTENDED` 或 `tracker` 即调 `ExecutionControl#cancel` |
| 旁路隔离 | `MemoryDistillationContextLoader` | 见 `session.isScheduled()` 直接返回空，跳过自动记忆沉淀（防止周期刷写记忆与消耗压缩模型预算） |

## 五、应用级通知与前端审计链路

1. **后端推送**：`ScheduledTaskSettlementService` 发布共享事件 `com.summit.dp.shared.event.ScheduledTaskNotificationEvent`（避免 `session` 模块反向依赖 `workflow`），由 `ApplicationEventStream#onScheduledTaskNotification` 在事务提交后经 `/application/events`（事件名 `SCHEDULED_TASK`）推向所有活跃客户端。
   **定义变更另走一条**：`ScheduledTaskService` 的 create / update / pause / resume / delete 都发布 `ScheduledTaskChangedEvent`（动作 `CREATED` / `UPDATED` / `PAUSED` / `RESUMED` / `DELETED`），由 `ApplicationEventStream#onScheduledTaskChanged` 以事件名 `SCHEDULED_TASK_CHANGED` 推送。两者分开：执行进度由通知事件负责，定义变更不会被 5 秒扫表刷成噪音。
2. **前端订阅与浮层**：`useApplicationSessionStore` 接收 `SCHEDULED_TASK` 并分发给 `useScheduledTaskNotifications`；纯逻辑队列 `ScheduledTaskNoticeFeed` 按 `eventId` 去重、最多保留 3 条、20 秒自动过期，渲染为左上角 `ScheduledTaskNoticeCard`，点击直达对应 `sessionId` 审计。同一个 store 另分发 `SCHEDULED_TASK_CHANGED`，`ScheduledTasksModal` 只在打开期间订阅「定义变更 + 执行通知」两类事件并重取列表 —— 于是 Agent 用 `create_scheduled_task` 建出来的任务会在已打开的面板里自己出现，执行结算后的状态与进度也会跟上。
3. **侧栏隔离与入口**：`useSessionGrouping` 过滤 `source === 'SCHEDULED'`，普通交互侧栏不显示定时审计会话；`ChatView` 的输入栏快捷指令 `/scheduled-tasks` 打开 `ScheduledTasksModal`（组件只派发 `openScheduledTasks`，弹窗开合归宿主），支持新建/编辑（含持久化图片附件）、启停、立即执行、查看该任务下所有审计会话并跳转查看或手动删除。

## 六、Agent 工具入口（`create_scheduled_task` / `list_scheduled_tasks`）

1. **两个工具同属 `DEFAULT_AGENT_TOOLS`**：`create_scheduled_task`（`ISOLATED_MUTATION`）按用户明确要求建任务，`list_scheduled_tasks`（`READ_ONLY`）先看已有任务避免重复建。名字常量在 `ToolCatalog`，执行器在 `workflow.infrastructure.tools.scheduled`。
2. **参数只给业务字段**：`scheduleType` 判别码 + `interval {value, unit}`（`MINUTE/HOUR/DAY`）或 `cronExpression` + `timezone`。判别码缺省时按「给了 cron 表达式就是 CRON」推断。权限档位、模型、Agent、工作区<b>一律不进 schema</b> —— 让模型自选无人值守任务的权限等于让它给自己提权。
3. **身份继承当前会话**：`agentId` / `workspaceId` 取自 `SessionVO`；`modelId` 传 null，沿用全局默认（会话不记录本轮模型）。权限档位取 `AgentPermissionMode.from(attributes)`，若为 `APPROVAL_REQUIRED` 则降级为 `DELEGATED_APPROVAL` 并在回执里要求模型转告用户 —— 逐条命令审批在无人值守下无人应答。
4. **无人值守下两个工具都被剔除**：`ToolListProcessor.collectForbiddenTools` 的 `unattended` 分支同时禁用它们，否则定时任务能自我繁殖。只读审阅档不额外处理：`create` 是写副作用，按注册表只读标记自动进黑名单。
5. **业务校验不复制第二份**：指令非空、间隔下限、cron 语法、目标次数仍由 `ScheduledTaskService#validate` 权威判定，工具只做调度参数换算与回执渲染。
6. **已知边界**：v1 不支持图片附件、秒级 cron、pause/resume/delete 工具；建任务通过 `SCHEDULED_TASK_CHANGED` 让已打开的面板自动刷新，但快捷指令入口本身没有任务数角标。

## 七、HTTP 接口一览（`/scheduled-tasks`）

- `GET /scheduled-tasks` / `GET /scheduled-tasks/{id}`：列表与详情。
- `POST /scheduled-tasks` / `PUT /scheduled-tasks/{id}`：创建与编辑（`RUNNING` 态拒绝编辑）。
- `POST /scheduled-tasks/{id}/pause` / `POST /scheduled-tasks/{id}/resume?runImmediately=`：暂停与恢复。
- `DELETE /scheduled-tasks/{id}`：删除任务、磁盘附件及该任务派生的全部审计会话（`RUNNING` 态拒绝）。
- `GET /scheduled-tasks/{id}/sessions`：查询该任务关联的全部审计会话。
- `POST / DELETE / GET /scheduled-tasks/{id}/attachments`：持久化图片附件管理与读取。

## 八、验证方式

- **后端**：`H2SchemaPoConsistencyTest`（表/PO/CLOB/时间列守卫）、`WorkflowDependencyTest`（模块依赖方向守卫）、`ScheduledTaskSettlementTest`（推进/百分比重试/耗尽归零/达标完结/暂停/崩溃恢复）、`CronScheduleTest`（格点/时区/表达式校验/重试窗口/无后续格点收口/不随时间漂移）、`ScheduledTaskUnattendedGuardTest`（权限解析/工具禁用/审批降级/交互工具与目标和记忆沉淀隔离）、`CreateScheduledTaskToolTest`（间隔换算/cron 透传/身份与权限只从会话继承/审批降级/无人值守拒绝）、`ListScheduledTasksToolTest`（状态过滤/上限截断/无人值守拒绝）、`ToolListProcessorTest`（无人值守剔除建与查、只读档只拦建）、`ScheduledTaskChangeEventTest`（create/update/pause/resume/delete 五个入口各推一次变更事件）、`ScheduledTaskDeletionCascadeTest`（删除先级联清理审计会话再删任务行、执行中拒绝删除）、`SessionScheduledTaskCleanupTest`（按任务删除该任务派生的每条根会话）、`ApplicationSessionStateTest`（`SCHEDULED_TASK_CHANGED` 经应用事件流到达线路，事件名即前端契约）。
- **前端**：`vue-tsc --noEmit`、`tests/scheduledTaskNotifications.test.ts`（通知卡转换、去重限长过期、侧栏过滤）、`tests/devProxyPrefixes.test.ts`（`/scheduled-tasks` 代理前缀守卫）、`tests/noNativeAlert.test.cjs`。
