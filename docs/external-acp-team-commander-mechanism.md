# 外部 ACP 智能体组建团队与担任指挥者机制

本文说明 LingXi 如何让**标准 ACP 外部智能体**（`AgentKind.EXTERNAL`）不仅作为团队成员被委派，还能组建团队（本地/外部混合或全员外部）并担任**团队指挥者**（`team.commanderAgentId`）。

---

## 1. 准入前提与能力持久化

外部 ACP 进程独立运行于子进程中，无法直接调用 JVM 内的 Java 工具对象，必须依赖标准 ACP `session/new` 的 `mcpServers` 注入能力。

1. **握手探测与持久化**：
   - `StdioAcpClient#probe` 在执行 ACP `initialize` 时读取 `agentCapabilities.mcpCapabilities.http()`，返回 `supportsMcpHttp`。
   - `AcpPeerRegistryService#probeNow` 探测成功后将 `supportsImage` 与 `supportsMcpHttp` 持久化写入 `acp-peers.json`（修改启动命令/参数/环境时清空旧声明，强制重新探测），避免应用重启后已保存的外部指挥者团队失效。
2. **后端准入门禁**：
   - 团队保存校验（`TeamValidator#checkMembers`）与聊天受理校验（`RequestPreparer#prepare`）统一调用 `AcpPeerRegistryService#supportsMcpHttp(peerKey)`（优先读运行期快照，未探测时回落持久化声明）。
3. **前端准入联动**：
   - 团队编辑入口只剩设置页（`TeamsTab.vue`），它不再拉 `AcpPeerAPI` 置灰外部智能体：能否担任指挥者由后端 `TeamValidator#checkMembers` 判定，未通过时保存报错并指向「外部连接」探测。
   - `ChatInputArea.vue` 对「外部指挥者团队」与「直连外部智能体」采用同一套外部能力口径（展示 `指挥者名 · ACP` 驱动徽标，开放本轮手选通用技能，禁用本地 `/plan`、`/browser`、`browser-control` 技能、`/goal`、`/compact`、本地 MCP 与本地权限档位）。

---

## 2. 会话级 HTTP MCP 回调桥

当外部指挥者执行团队会话时，LingXi 通过本机回环 HTTP MCP 端点把现有的 4 个团队协调工具反向暴露给外部 ACP 进程：

```mermaid
sequenceDiagram
    participant U as 用户 / 队员来信
    participant ERE as ExternalRootExecutor
    participant Reg as ExternalTeamMcpRegistry
    participant ACP as StdioAcpClient
    participant Peer as 外部 ACP 进程
    participant Ctrl as ExternalTeamMcpController
    participant Tools as 4 个既有 ToolExecutor

    U->>ERE: 执行团队根轮次
    ERE->>Reg: registerOrUpdate(rootSessionId, teamId, agentId, executionId, historyRevision)
    Reg-->>ERE: 会话级随机 256-bit Bearer Token
    ERE->>ACP: prompt(command, SessionBootstrap(mcpServers, initialSystemPrefix))
    ACP->>Peer: session/new(cwd, [McpServerHttp("lingxi-collab", url, Bearer)])
    ACP->>Peer: session/prompt(首轮前置 渲染语法 + 角色话术，后接正文)
    Peer->>Ctrl: POST /internal/acp-collab-mcp (server/discover / initialize / tools/list / tools/call)
    Ctrl->>Reg: 校验回环地址 + Bearer Token 还原根执行上下文
    Ctrl->>Tools: 构造根执行 ToolExecution 委托执行
    Tools-->>Peer: 异步委派回执 / 邮件 / 窥探 / 终止结果
```

### 2.1 协议与安全边界
- **通用内置 MCP 服务基座**：后端内置 HTTP MCP 协议层沉淀在 `com.summit.lx.mcp.infrastructure.server`（`McpServerProvider` 业务契约、`McpHttpProtocolHandler` 通用协议处理、`AbstractMcpHttpController` 抽象路由基座）；`ExternalTeamMcpController` 仅继承抽象控制器声明统一端点 `/internal/acp-collab-mcp`，业务下沉到 `ExternalTeamMcpService`。
- **双档位同端点授权（`CollaborationScope`）**：
  - `TEAM_COMMANDER`（团队指挥者）：暴露 4 个团队协调工具（`call_sub_agent`、`send_mail_to_agent`、`peek_teammate_state`、`terminate_sub_agent`），首轮前置 `TeamPromptComposer.commanderPrompt(...)`；
  - `GENERAL_DELEGATION`（外部单聊通用委派，需同时满足 `teamId == null`、全局 `subAgentMode == true`、节点 `supportsMcpHttp == true` 且存在排除自身后的可委派目录）：同样暴露 4 个协作工具（`call_sub_agent`、`send_mail_to_agent`、`peek_teammate_state`、`terminate_sub_agent`），首轮前置 `TeamPromptComposer.soloPrompt(...)`，执行属性不写 `TEAM_ID`，调用非白名单工具返回 `-32602`；节点不支持 `mcpHttp` 时显式记录 `WARN` 降级并撤销旧令牌。两档的 MCP Server 名统一为 `lingxi-collab`（端点也是同一个 `/internal/acp-collab-mcp`），`TeamMcpBinding#scope()` 由 `teamId` 唯一派生。
- **支持边界**：`McpHttpProtocolHandler` 同时兼容 **MCP `2026-07-28` 无状态协议**（`server/discover`、`resultType: "complete"`、`MCP-Protocol-Version: 2026-07-28`）与 **旧版 JSON-RPC 2.0 握手**（`initialize` 仅协商服务端受支持版本、`notifications/initialized` 与 `notifications/cancelled` 返回 `202`、未支持无 `id` 通知告警忽略、`ping`、`tools/list`、`tools/call`）；受支持版本由单一清单派生（无状态版本 + 旧版有状态版本），`initialize` 只在旧版有状态版本里协商，即使请求头声明 `2026-07-28`，响应也不回写无状态协议头；`GET` / `DELETE` 显式返回 `405` 并携带 `Allow: POST`，不包含 `Mcp-Session-Id` 状态表或 SSE 长连接。协议响应使用独立 `ObjectMapper` 直接输出 JSON 字符串，隔离宿主全局 `Long -> String` 序列化配置，保证数值型 JSON-RPC `id` 与 `ttlMs` 原样以数字返回。
- **独立鉴权**：`RemoteAuthFilter` 放行 `/internal/acp-collab-mcp`，由该控制器独占校验：
  - 仅接受本机回环地址（`127.0.0.1` / `::1`），非回环返回 `403`；
  - 校验 `Authorization: Bearer <token>`，无效或已撤销返回 `401`。
- **令牌生命周期**：
  - 同一 `(rootSessionId, teamId, commanderAgentId)` 多轮复用同一令牌，仅原地刷新 `executionId`/`turnId`/`historyRevision`；
  - 更换团队时旧令牌被撤销并签发新令牌，同时 `SessionBootstrap#mcpSignature` 包含请求头摘要，自动触发 `StdioAcpClient` 淘汰旧远端会话并以新令牌与新团队名册重建；
  - 会话退出团队模式（`ExternalRootExecutor`）或被清理删除（`SessionDataPurger` 发布 `SessionsPurgedEvent`）时自动撤销对应令牌。

### 2.2 单一真源 Schema 与根执行属性契约
- `tools/list` 的描述符由 `ExternalTeamMcpService` 按当前令牌的 `CollaborationScope` 白名单，按需从框架 `ToolRegistry` 读取 `ToolDefinition.parametersJsonSchema()`，通过 `McpServerProvider.toToolDescriptor` 直接透传，与模型请求及 `ToolArgumentsContract` 严格同源。
- `tools/call` 构造的 `ToolExecution` 严格遵循根执行契约：**只写 `SESSION_ID`、`AGENT_ID`、`PERMISSION_MODE`（团队模式附加 `TEAM_ID`，通用委派不写 `TEAM_ID`），不写 `ROOT_SESSION_ID`**（避免被 `SubAgentToolScope#isSubExecution` 误判为子成员）。
- `tools/call` 在委托执行前按 `ToolDefinition.argumentViolations(argsJson)` 做与模型链路同口径的参数契约校验（`required`、`type`、`enum`、`const`、长度与数值边界、数组项类型、`additionalProperties: false` 下的未声明字段），违约项直接以 JSON-RPC `-32602` 返回且不触达执行器。
- 工具注册时序取舍：注解工具由框架 `ToolRegister`（`ApplicationRunner`、`@Order(-1000)`）在启动阶段入表，`ExternalTeamMcpService` 在请求期才从 `ToolRegistry` 读取，因此“团队工具是否已注册”的缺失检查发生在首个 `tools/list` 或 `tools/call` 请求，而不是阻塞应用启动，也不另造启动期门禁；白名单外的工具名同样以 `-32602` 拒绝。

---

## 3. 首轮提示词前缀注入与会话重建

- 外部 ACP 链路没有系统消息通道（`session/new` 只有 `cwd` 与 `mcpServers`），首轮前缀走 `AcpClient.SessionBootstrap#initialSystemPrefix`。
- 前缀由 `ExternalAcpPromptComposer` 拼装，**只有两段**：当前渲染语法（`RenderSyntaxPrompt.SECTION`）+ 该 Agent 的角色话术（人设与职责）。本地的全局规则、用户偏好、项目记忆、产品文档、后端构建环境、随包 Python 一律不下发：外部智能体自带自己的系统提示词与工作规范，这些本地口径只会和对方 harness 的调教打架。
- 角色话术按链路分工：
  - 外部根会话团队指挥者：`TeamPromptComposer.commanderPrompt(指挥者人设 + 链路说明, TeamContext)`；
  - 外部根会话单聊通用委派：门禁全过 → `TeamPromptComposer.soloPrompt(执行体人设 + 链路说明, targets)`；门禁未过 → 只发人设；
  - 外部委派子代理：只发 `Agent.prompt` 人设（不新造话术；外部子会话没有本地邮箱，`soloWorkerPrompt` 那类话术不成立）。
- 前缀由 `ExternalCollaborationBootstrapFactory#buildBootstrap` 装配：MCP 注入与首轮前缀是两件事——门禁不过就不注入 MCP、照旧撤销旧令牌，但「渲染语法 + 人设」前缀照发；只有执行者（或团队档的团队）解析不到时才返回 `SessionBootstrap.NONE`。
- `StdioAcpClient#prompt(command, bootstrap)` 仅在**新建远端会话**（首次建连、换团队重建或子进程意外退出后重建）时将前缀拼到本轮提示正文前；复用既有远端会话时不重复拼接。外部委派子代理同样走这条机制（`ExternalAsyncDelegationSubmitter` 传 `SessionBootstrap(空 MCP 列表, 前缀)`）。
- 提示词拼装的契约是 `SystemPromptComposer` 接口，一条链路一份实现：`LocalRootPromptComposer`（全局规则 → 产品事实段 → 用户偏好 → 角色话术 → 项目记忆）、`LocalMemberPromptComposer`（成员角色话术 → 项目记忆）、`ExternalAcpPromptComposer`（渲染语法 + 角色话术）。没有按 `AgentKind` 的动态路由器：调用点静态知道自己在哪条链路。

---

## 4. 统一根归属解析与异步邮件唤醒闭环

外部 ACP 指挥者不落框架检查点文件（`LocalExecutionRepository.findById` 返回空），全链路统一收敛为两处核心机制：

1. **单一根归属解析入口**（`CommanderMailWakeService#resolveRoot`）：
   - 先查本地框架检查点；查不到时用业务仓储只读单列 `findSessionId(rootExecutionId)` → `Session` → `Team` 还原 `(sessionId, commanderRoleId, teamId)`；
   - `CommanderMailWakeService#rootSessionId`、`CommanderMailWakeService#commanderRoleId`（供 `SendMailToAgentTool` 使用）以及 `SubAgentCompleteNotifier#sendCommanderNotification`（供本地/外部子成员完工通知使用）三处共用同一入口。
2. **统一续跑、同事务回执与门禁**（`InputWakeupService` → `InputTurnContinuation#continueExternalTurn` → `InputTurnAdmission#admitExternal`）：
   - `InputWakeupService` 在退出 `execution:<id>` 锁**之后**再调用 `continueExternalTurn`，与本地分支保持相同的锁获取顺序（先退出旧执行锁，再取 `session:` → `control:` 锁）；
   - `InputTurnContinuation#continueExternalTurn` 先以只读投影 `findCheckpointSummary` 校验上一轮终态为 `COMPLETED`、且目标会话确为协作根会话（团队根会话或开启 `subAgentMode` 的单聊外部根会话），随后与本地 `continueTurn` 走**同一套参数化续跑骨架**（`ContinuationSpec` 记录类入参，共享阻断检查、幂等 `commandId` 摘要、`MailInputChannel.continuationText`、`tryBeginAutomaticRoot` 与失败回滚）；
   - **同事务回执一致性**：认领返回 `MailInputChannel.ClaimedMail`（批次 + 归属执行 ID），`InputTurnAdmission#admitExternal` 直接从批次上取归属（上一轮根执行 ID）写回执，不再接受第二个可传错的 ID，在同一事务内创建新轮、确认 `email_message_receipt.delivered_at` 并尽力将邮件展示态置为 `CONSUMED`；
   - **自动续跑上限（`ExternalAutoRoundPolicy`，`MAX_AUTO_ROUNDS = 3`）**：每次自动续跑受理成功递增 `autoRoundsBySession[sessionId]`，达到上限即停止自动唤醒；用户发起新一轮人工对话时由 `ExternalRootExecutor` 清零，会话清理时随 `SessionsPurgedEvent` 清除；**计数仅驻留内存，进程重启后自动归零**；
   - **暂停交互边界**：外部 ACP 协议不支持运行中挂起（`SUSPENDED` / `USER_PAUSED`），前端输入区靠 `useChatExecutionControls#canPause` 对外部指挥者隐藏暂停按钮（该判据含 `!isExternalAgent`，另需 `runStatus === 'RUNNING'` 且 `source !== 'SCHEDULED'`），仅保留停止/取消（`session/cancel`）；被取消的外部执行终态为 `CANCELLED`，不会触发自动续跑。

---

## 5. 关键源码索引

- 能力探测与持久化：`src/main/java/com/summit/lx/acp/domain/AcpPeer.java`、`src/main/java/com/summit/lx/acp/infrastructure/AcpPeerPO.java`、`src/main/java/com/summit/lx/acp/infrastructure/JsonAcpPeerRepository.java`、`src/main/java/com/summit/lx/acp/application/AcpPeerRegistryService.java`
- ACP 出站注入：`src/main/java/com/summit/lx/acp/application/port/AcpClient.java`、`src/main/java/com/summit/lx/workflow/infrastructure/acp/StdioAcpClient.java`
- 回调 HTTP MCP 桥与通用基座：`src/main/java/com/summit/lx/mcp/infrastructure/server/McpServerProvider.java`、`src/main/java/com/summit/lx/mcp/infrastructure/server/McpHttpProtocolHandler.java`、`src/main/java/com/summit/lx/mcp/infrastructure/server/AbstractMcpHttpController.java`、`src/main/java/com/summit/lx/workflow/application/acp/ExternalTeamMcpRegistry.java`、`src/main/java/com/summit/lx/workflow/application/acp/ExternalTeamMcpService.java`、`src/main/java/com/summit/lx/workflow/application/acp/ExternalCollaborationBootstrapFactory.java`、`src/main/java/com/summit/lx/workflow/application/acp/ExternalCollaborationPolicy.java`、`src/main/java/com/summit/lx/workflow/api/controller/ExternalTeamMcpController.java`、`src/main/java/com/summit/lx/remote/infrastructure/security/RemoteAuthFilter.java`
- 外部指挥者执行、归属解析与唤醒：`src/main/java/com/summit/lx/workflow/application/chat/ExternalRootExecutor.java`、`src/main/java/com/summit/lx/workflow/application/chat/PreparedChatExecutor.java`、`src/main/java/com/summit/lx/workflow/application/input/CommanderMailWakeService.java`、`src/main/java/com/summit/lx/workflow/application/input/ExternalAutoRoundPolicy.java`、`src/main/java/com/summit/lx/workflow/application/input/InputTurnAdmission.java`、`src/main/java/com/summit/lx/workflow/application/input/InputWakeupService.java`、`src/main/java/com/summit/lx/workflow/application/input/InputTurnContinuation.java`、`src/main/java/com/summit/lx/workflow/infrastructure/lifecycle/SubAgentCompleteNotifier.java`
- 会话清理事件：`src/main/java/com/summit/lx/session/application/event/SessionsPurgedEvent.java`、`src/main/java/com/summit/lx/session/application/service/SessionDataPurger.java`
- 准入校验与前端联动：`src/main/java/com/summit/lx/team/application/service/impl/TeamValidator.java`、`src/main/java/com/summit/lx/workflow/application/chat/RequestPreparer.java`、`src/main/java/com/summit/lx/workflow/application/runtime/ExternalRootAgentPreparationStrategy.java`、`frontend/src/services/acpPeers.ts`、`frontend/src/views/settings/tabs/TeamsTab.vue`、`frontend/src/components/chat/ChatInputArea.vue`
