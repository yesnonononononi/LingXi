# 外部 ACP 智能体组建团队与担任指挥者机制

本文说明 LingXi 如何让**标准 ACP 外部智能体**（`AgentKind.EXTERNAL`）不仅作为团队成员被委派，还能组建团队（本地/外部混合或全员外部）并担任**团队指挥者**（`team.commanderAgentId`）。

---

## 1. 准入前提与能力探测

外部 ACP 进程独立运行于子进程中，无法直接调用 JVM 内的 Java 工具对象，必须依赖标准 ACP `session/new` 的 `mcpServers` 注入能力。

1. **握手探测**：`StdioAcpClient#probe` 在执行 ACP `initialize` 时读取 `agentCapabilities.mcpCapabilities.http()`，连同 `supportsImage` 一并写入 `AcpClient.ProbeResult` 与 `AcpPeerRegistryService.PeerView.supportsMcpHttp`。
2. **后端准入门禁**：
   - 团队保存校验（`TeamValidator#checkMembers`）与聊天受理校验（`RequestPreparer#prepare`）统一调用 `AcpPeerRegistryService#supportsMcpHttp(peerKey)`；
   - 仅当外部节点最近一次探测状态为 `READY` 且声明 `supportsMcpHttp == true` 时，才允许担任团队指挥者。
3. **前端准入联动**：
   - `TeamModal.vue` 拉取 `AcpPeerAPI.list()`，对满足 `probeStatus === 'READY' && supportsMcpHttp === true` 的外部智能体开放「设为管理者」与管理者下拉选项；未探测或不支持的继续置灰并提示原因。
   - `ChatInputArea.vue` 对「外部指挥者团队」与「直连外部智能体」采用同一套外部能力口径（展示 `指挥者名 · ACP` 驱动徽标，禁用本地 `/plan`、`/goal`、`/compact`、本地技能、本地 MCP 与本地权限档位）。

---

## 2. 会话级 HTTP MCP 回调桥

当外部指挥者执行团队会话时，LingXi 通过本机回环 HTTP MCP Server 把现有的 4 个团队协调工具反向暴露给外部 ACP 进程：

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
    ERE->>Reg: registerOrUpdate(rootSessionId, teamId, agentId, executionId)
    Reg-->>ERE: 会话级随机 256-bit Bearer Token
    ERE->>ACP: prompt(command, SessionBootstrap(mcpServers, teamRosterPrefix))
    ACP->>Peer: session/new(cwd, [McpServerHttp("lingxi-team", url, Bearer)])
    ACP->>Peer: session/prompt(首轮前置 TeamPromptComposer 名册 + 正文)
    Peer->>Ctrl: POST /internal/acp-team-mcp (tools/list, tools/call)
    Ctrl->>Reg: 校验回环地址 + Bearer Token 还原上下文
    Ctrl->>Tools: 构造 ToolExecution 委托执行
    Tools-->>Peer: 异步委派回执 / 邮件 / 窥探 / 终止结果
```

### 2.1 令牌与安全边界
- **`ExternalTeamMcpRegistry`**：为每个协作根会话生成 256-bit 随机 Bearer 令牌。同一 `(rootSessionId, teamId, commanderAgentId)` 在多轮对话中复用同一个令牌，仅原地刷新当前轮次的 `executionId` / `turnId` / `cwd` / `permissionMode`，避免远端 ACP 会话复用期间工具调用因令牌轮换失效；切换团队或清理会话时撤销旧令牌。
- **`ExternalTeamMcpController`（`POST /internal/acp-team-mcp`）**：
  - `RemoteAuthFilter` 放行 `/internal/acp-team-mcp`，由该控制器独占鉴权；
  - 强制校验请求来源为本机回环地址（`127.0.0.1` / `::1`），非回环返回 `403`；
  - 强制校验 `Authorization: Bearer <token>`，无效或过期返回 `401`；
  - 实现 Streamable HTTP MCP JSON-RPC 2.0：`initialize`、`ping`、`notifications/initialized`（202）、`tools/list`、`tools/call`。

### 2.2 零重复业务逻辑
`tools/call` 构造携带 `SESSION_ID`、`ROOT_SESSION_ID`、`TEAM_ID`、`AGENT_ID`、`PERMISSION_MODE` 与 `workDir` 属性的 `ToolExecution`，直接委托给：
- `CallSubAgentTool`（`call_sub_agent`，透明支持本地与外部 ACP 队员）
- `SendMailToAgentTool`（`send_mail_to_agent`）
- `PeekTeammateStateTool`（`peek_teammate_state`）
- `TerminateSubAgentTool`（`terminate_sub_agent`）

所有成员名单校验、权限门禁、子会话创建、事件流与前端子会话抽屉投影全部复用既有实现。

---

## 3. 首轮团队名册注入与会话重建

- `ExternalRootExecutor#buildTeamBootstrap` 使用 `TeamPromptComposer.commanderPrompt(...)` 生成与本地指挥者一致的团队名册与协作规范，作为 `AcpClient.SessionBootstrap.initialSystemPrefix` 传入 `StdioAcpClient`。
- `StdioAcpClient#prompt(command, bootstrap)` 仅在**新建远端会话**（首次建连或复用子进程意外退出后的重建）时把 `initialSystemPrefix` 前置到本轮提示正文；复用既有远端会话时不重复拼接。
- 若同一会话切换了团队（`mcpSignature` 变化），`StdioAcpClient` 自动淘汰旧子进程并以新 MCP 配置重建会话。

---

## 4. 队员完工/来信的异步唤醒闭环

本地指挥者依赖 `LocalExecutionRepository` 的检查点文件触发 `InputTurnContinuation`；外部 ACP 指挥者不落本地检查点文件，因此由以下两处协同打通：

1. **根会话反查兜底**（`CommanderMailWakeService#rootSessionId`）：当 `LocalExecutionRepository` 查不到本地检查点时，回查业务 `execution` 表的 `session_id`，确保队员发信与完工通知能正确识别外部指挥者根会话。
2. **外部指挥者独立唤醒**（`InputWakeupService` → `ExternalCommanderWakeupService`）：
   - 子成员完工（`SubExecutionLifecycle`）、队员发信（`CommanderMailWakeService`）以及外部指挥者本轮收尾（`PreparedChatExecutor#runExternal`）均统一触发 `InputWakeupService#resumeIfInputPending(rootExecutionId)`；
   - `InputWakeupService` 发现该执行无本地检查点时，委托给 `ExternalCommanderWakeupService#wakeupByExecutionId`；
   - `ExternalCommanderWakeupService` 在会话锁内确认根会话空闲、无未终结执行、无待发用户排队消息后，认领发给该根会话的未投递邮件，**在同一数据库事务内**调用 `PreparedChatExecutor#admit` 受理新一轮并写入 `email_message_receipt`（防重复注入），随后异步提交 `PreparedChatExecutor#submitAsync` 续跑外部指挥者。

---

## 5. 关键源码索引

- 能力探测与 `session/new` MCP 注入：[AcpClient.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/acp/application/port/AcpClient.java)、[StdioAcpClient.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/workflow/infrastructure/acp/StdioAcpClient.java)、[AcpPeerRegistryService.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/acp/application/AcpPeerRegistryService.java)
- 会话级 HTTP MCP 回调桥：[ExternalTeamMcpRegistry.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/workflow/application/acp/ExternalTeamMcpRegistry.java)、[ExternalTeamMcpController.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/workflow/api/controller/ExternalTeamMcpController.java)、[RemoteAuthFilter.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/remote/infrastructure/security/RemoteAuthFilter.java)
- 外部指挥者执行与唤醒：[ExternalRootExecutor.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/workflow/application/chat/ExternalRootExecutor.java)、[PreparedChatExecutor.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/workflow/application/chat/PreparedChatExecutor.java)、[ExternalCommanderWakeupService.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/workflow/application/input/ExternalCommanderWakeupService.java)、[CommanderMailWakeService.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/workflow/application/input/CommanderMailWakeService.java)、[InputWakeupService.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/workflow/application/input/InputWakeupService.java)
- 准入校验与前端联动：[TeamValidator.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/team/application/service/impl/TeamValidator.java)、[RequestPreparer.java](file:///d:/Code/LingXi/src/main/java/com/summit/lx/workflow/application/chat/RequestPreparer.java)、[TeamModal.vue](file:///d:/Code/LingXi/frontend/src/components/chat/TeamModal.vue)、[ChatInputArea.vue](file:///d:/Code/LingXi/frontend/src/components/chat/ChatInputArea.vue)
