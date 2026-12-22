# LingXi CLI（`lx`）与本机控制面接入协议

本文档说明第三方 Agent、脚本或 ACP 宿主客户端如何接入本机运行的 LingXi，涵盖 `lx` CLI 命令、凭证握手、本机 HTTP + SSE 完整契约以及多 Agent 协作注意事项。

---

## 1. 接入方式与选择建议

| 使用场景 | 推荐方式 | 说明 |
| --- | --- | --- |
| Orca 等标准 ACP 宿主客户端 | `lx acp` | 无状态 ACP v1 stdio 桥接器；`stdout` 严格输出 JSON-RPC 帧，诊断日志全部走 `stderr`。 |
| 命令行 / 脚本型 Agent（单轮或多轮委派） | `lx` CLI（`lx sessions new` + `lx run --session <id>`） | 自动完成设备身份握手与 SSE 解析，正文直出 `stdout`，无需手写 HTTP/SSE。 |
| 需要程序化实时审批、自定义事件处理或并发多会话监控 | 本机 HTTP + SSE 控制面 | 直接调用 `/sessions` REST 与 `/sessions/{id}/events` SSE 流。 |

> 桌面端安装版提供 `lx.cmd`（位于安装目录并已登记进当前用户 PATH），CLI 产物在 `resources\lx-cli\index.js`，
> 本文档副本在 `resources\docs\lx-cli-guide.md`。解释器按「应用在设置 → 外部连接 下按需下载的 Node 运行时（数据目录
> `node-runtime\node\node.exe`）优先，其次宿主 PATH 上的 `node`（主版本不低于 20）」解析；两者都不可用时
> `lx.cmd` 会直接说明原因，此时到该设置项下载前置依赖或安装 Node.js v20+ 即可恢复。

---

## 2. 凭证与认证机制

后端除匿名握手端点外统一要求 `Authorization: Bearer <token>`，**回环地址（`127.0.0.1` / `localhost`）不豁免鉴权**。

### 2.1 `lx` CLI 自动凭证解析

`lx` 按以下顺序获取访问令牌：

1. 显式参数 `--token <token>`
2. 环境变量 `LINGXI_TOKEN`
3. **本机设备身份自动握手**（推荐）：读取本地 `identity.json` 与 `backends.json`，向后端换取临时令牌（令牌不落盘）。搜索顺序为：
   - 环境变量 `LINGXI_REMOTE_IDENTITY_DIR`（若已设置，仅搜索此目录）
   - CLI 自身目录：`~/.lingxi/lx/remote-identity`
   - 桌面端目录：
     - Windows：`%APPDATA%\LingXi\remote-identity`、`%APPDATA%\LingXi-development\remote-identity`
     - 其他平台：`~/.config/LingXi/remote-identity`、`~/.config/LingXi-development/remote-identity`

若本机桌面端已接入，或已通过 `lx pair` 完成配对，调用 `lx` 系列命令时**无需手动传入 `--token`**。

### 2.2 首次配对

```bash
lx pair --code <6位接入码> --url http://127.0.0.1:8088 [--name <设备名>] [--kind DESKTOP|MOBILE]
```

> 默认地址为 `http://127.0.0.1:8088`（或环境变量 `LINGXI_BASE_URL`）。开发档通过 Vite 代理访问时后端端口通常为 `8089`，需显式指定 `--url http://127.0.0.1:8089`。

### 2.3 直连 HTTP + SSE 控制面

所有请求（含 `GET /sessions/{id}/events`）必须携带请求头：

```http
Authorization: Bearer <token>
```

---

## 3. `lx` CLI 命令参考

### 3.1 子命令

| 命令 | 说明 |
| --- | --- |
| `lx --version`（或 `-v`） | 输出 CLI 版本号（semver）。 |
| `lx pair --code <code> [--name <deviceName>] [--kind <DESKTOP\|MOBILE>] [--url <base>]` | 使用后端发放的一次性接入码配对本机并保存设备身份。 |
| `lx acp [--url <base>] [--token <token>]` | 启动无状态 ACP v1 stdio 桥接器。 |
| `lx status [--url <base>] [--token <token>]` | 检查后端可用性（抽样请求 `GET /sessions?pageSize=1`）。 |
| `lx sessions ls [--cwd <dir>] [--url <base>] [--token <token>]` | 列出会话，输出 JSON 数组（`SessionSnapshot[]`）。 |
| `lx sessions new [--cwd <dir>] [--mode <mode>] [--model <id>] [--permission <mode>] [--url <base>] [--token <token>]` | 创建或复用当前 `cwd` 下的草稿会话，输出 JSON 对象（`SessionSnapshot`，含 `sessionId`）。 |
| `lx run "<prompt>" [--session <id>] [--cwd <dir>] [--mode <mode>] [--model <id>] [--permission <mode>] [--url <base>] [--token <token>]` | 发送任务并流式输出结果。未传 `--session` 时自动按 `--cwd`（默认当前目录）创建/复用草稿会话。 |

### 3.2 通用选项

| 选项 | 取值 / 默认值 | 说明 |
| --- | --- | --- |
| `--url <baseUrl>` | 默认 `http://127.0.0.1:8088`（回落 `LINGXI_BASE_URL`） | 后端服务基址。 |
| `--token <token>` | 默认回落 `LINGXI_TOKEN`，再回落本机身份握手 | 访问令牌。 |
| `--cwd <dir>` | 默认 `process.cwd()` | 工作目录路径。 |
| `--session <id>` | — | `lx run` 目标会话 ID；传入时若同时传 `--model` 或 `--permission`，会先调用 `PATCH /sessions/{id}/config`。 |
| `--mode <mode>` | `AUTO` \| `PLAN` \| `ASK` | 会话或本轮执行模式。 |
| `--model <id>` | — | 会话级模型 ID 覆盖。 |
| `--permission <mode>` | `APPROVAL_REQUIRED` \| `DELEGATED_APPROVAL` \| `FULL_ACCESS` | 会话级权限档位。 |

### 3.3 `lx run` 输出与交互行为

- **`stdout`**：仅输出 `agent_message_chunk` 文本与结束换行，适合管道消费。
- **`stderr`**：输出诊断日志、轮次错误信息（`[error] ...`）以及交互等待提示。
- **审批与提问不自动放行**：`lx run` 收到 `permission_request` 或 `elicitation_request` 时**不会自动审批，也不会超时退出**，而是向 `stderr` 打印包含 `sessionId`、`interactionId` 与标题/提示词的等待说明。调用方可：
  - 在 LingXi 桌面端处理该交互卡片；
  - 或通过 `POST /sessions/{sessionId}/interactions/{interactionId}` 提交决策（`approve` / `reject` / `answer`）；
  - 若任务可信且需无人值守执行，创建/运行时传入 `--permission FULL_ACCESS`。

---

## 4. 本机 HTTP + SSE 控制面契约

所有 REST 接口统一返回 `Result` 信封，**`code === 1` 表示成功**，失败原因见 `errMsg`：

```json
{
  "code": 1,
  "data": { ... },
  "errMsg": null
}
```

### 4.1 会话与配置接口

| 方法与路径 | 说明 | 请求体 / 查询参数 | `data` 类型 |
| --- | --- | --- | --- |
| `POST /sessions` | 创建或幂等取回草稿会话 | `{ "cwd"?, "name"?, "mode"?, "modelId"?, "permissionMode"?, "teamId"?, "executorAgentId"? }` | `SessionSnapshot` |
| `GET /sessions` | 列出会话 | 查询参数：`?cwd=&page=&pageSize=`（默认 `page=1`, `pageSize=50`） | `SessionSnapshot[]` |
| `GET /sessions/{id}` | 加载会话快照 | — | `SessionSnapshot` |
| `PATCH /sessions/{id}/title` | 设置会话标题（此后不被首条消息自动改名覆盖） | `{ "title": "<非空标题>" }` | `SessionSnapshot` |
| `PATCH /sessions/{id}/config` | 更新会话级配置 | `{ "mode"?, "modelId"?, "permissionMode"? }`（`null` 保持不变，空串清空并恢复继承全局默认） | `SessionSnapshot` |
| `POST /sessions/{id}/fork` | 从指定轮次分叉新会话 | `{ "fromTurnId": "<turnId>" }` | `SessionSnapshot` |
| `DELETE /sessions/{id}` | 删除会话并清理事件序号 | — | `null` |
| `GET /sessions/{id}/history` | 分页获取会话历史（按轮次正序事件） | 查询参数：`?cursor=&size=`（`nextCursor` 指向更早一页，需倒序取全后再正序回放） | `AcpHistoryPage` |

`SessionSnapshot` 字段：

```json
{
  "sessionId": "1234567890",
  "cwd": "/abs/path/to/workspace",
  "title": "会话标题",
  "status": "DRAFT",
  "currentMode": "AUTO",
  "availableModes": ["AUTO", "PLAN", "ASK"],
  "permissionMode": "APPROVAL_REQUIRED",
  "modelId": "1",
  "configOptions": [
    {
      "id": "permissionMode",
      "name": "Permission Mode",
      "category": "permission",
      "currentValue": "APPROVAL_REQUIRED",
      "options": [{ "value": "APPROVAL_REQUIRED", "name": "APPROVAL_REQUIRED", "description": null }]
    }
  ],
  "createdAt": "2026-12-21T08:00:00Z",
  "updatedAt": "2026-12-21T08:00:00Z"
}
```

> 会话 ID 字段名为 **`data.sessionId`**（雪花 ID 字符串）。

`AcpHistoryPage` 字段：

```json
{
  "sessionId": "1234567890",
  "turns": [
    { "turnId": "987654321", "events": [ /* AcpEvent[] */ ] }
  ],
  "nextCursor": "cursor-or-null",
  "hasMore": false
}
```

### 4.2 轮次执行与交互决策接口

| 方法与路径 | 说明 | 请求体 | `data` 类型 |
| --- | --- | --- | --- |
| `POST /sessions/{id}/prompt` | 受理一轮对话（同步返回 `turnId`，流式事件走 SSE） | `{ "prompt": ContentBlock[], "commandId"?, "mode"? }` | `PromptAcceptedResponse` |
| `POST /sessions/{id}/cancel` | 中断当前正在执行的轮次（含子会话） | — | `null` |
| `POST /sessions/{id}/interactions/{interactionId}` | 响应权限审批或结构化提问 | `{ "action": "approve" \| "reject" \| "answer", "commandId"?, "expectedVersion"?, "text"? }` | `ToolCallDecisionReceipt` |

- **`ContentBlock`** 支持：
  - `{ "type": "text", "text": "<文本>" }`
  - `{ "type": "image", "data"?: "<base64>", "mimeType"?: "image/png", "uri"?: "<URL或DataURL>" }`
  - `{ "type": "resource_link", "uri": "<URI>", "name"?: "<名称>", "mimeType"?: "<MIME>" }`（注：当前 `AcpSessionFacade#prompt` 仅提取 `text` 与 `image` 块）
- **`PromptAcceptedResponse`**：
  ```json
  {
    "sessionId": "1234567890",
    "turnId": "987654321",
    "accepted": true,
    "state": "ACCEPTED"
  }
  ```
  其中 `state` 取值为 `ACCEPTED` | `QUEUED` | `CANCELLED`。
- **`interactions` 的 `action`**：后端不区分大小写，接受 `approve`（兼容 `approved` / `allow`）、`reject`（兼容 `rejected` / `deny`）、`answer`（回答 `elicitation_request` 时传入 `text`）。`commandId` 省略时服务端自动生成 UUID，显式传入可保证幂等重试。

### 4.3 SSE 事件流（`GET /sessions/{id}/events`）

> **关键顺序**：必须先连接 `GET /sessions/{id}/events` 并收到 `event: READY` 帧后，再调用 `POST /sessions/{id}/prompt`，避免丢失首段事件。

SSE 的 `event:` 名称只有以下三种：

| SSE `event:` | 说明 | `data` 格式 |
| --- | --- | --- |
| `READY` | 订阅建立成功，可以开始发 `prompt` | `{ "sessionId": "<rootSessionId>" }` |
| `HEARTBEAT` | 心跳帧（每 30 秒） | `{ "timestamp": 1766300000000 }` |
| `envelope` | 业务事件信封 | `StreamEnvelope` |

`StreamEnvelope` 结构：

```json
{
  "seq": 1,
  "sessionId": "1234567890",
  "turnId": "987654321",
  "timestamp": "2026-12-21T08:00:01Z",
  "event": {
    "type": "agent_message_chunk",
    "messageId": "msg-1",
    "text": "你好"
  }
}
```

全部 `AcpEvent`（位于 `envelope.event`）类型与字段：

| `event.type` | 字段 | 说明 |
| --- | --- | --- |
| `user_message_chunk` | `messageId`, `text` | 用户消息分片（主要用于 `history` 回放）。 |
| `agent_message_chunk` | `messageId`, `text` | 助手回复文本分片（携带稳定 `messageId`）。 |
| `agent_thought_chunk` | `messageId`, `text` | 助手思考流分片。 |
| `tool_call` | `toolCallId`, `name`, `kind`, `status`, `input`, `locations`, `content` | 工具调用开始或准备；`locations` 为 `{ path, line? }[]`，`content` 为 diff 项 `{ type: "diff", path, oldText?, newText }[]`。 |
| `tool_call_update` | `toolCallId`, `status`, `output` | 工具调用状态更新（如 `completed` / `failed` / `pending`）。 |
| `permission_request` | `interactionId`, `toolCallId`, `title`, `payload` | 权限审批请求；调用 `POST /sessions/{id}/interactions/{interactionId}`（`approve` / `reject`）响应。 |
| `elicitation_request` | `interactionId`, `toolCallId`, `prompt`, `schema` | 结构化提问请求；调用 `POST /sessions/{id}/interactions/{interactionId}`（`answer` + `text`）响应。 |
| `usage_update` | `used`, `size` | 当前上下文已用 token 与窗口上限 token。 |
| `turn_completed` | `stopReason`, `errorMessage` | 轮次结束信号；`stopReason` 取 `end_turn` / `cancelled` / `error`。 |
| `lx.extension` | `name`, `data` | LingXi 专属扩展事件（如 `lx.file_edit_summary`、`lx.review_evidence`、`lx.subagent_route`）。 |

---

## 5. 多 Agent 协作规范与注意事项

1. **幂等草稿语义（并发建会注意）**
   - `POST /sessions` 底层复用同一 `cwd` 下**尚未发过首条消息的草稿会话**。
   - 若多个并发 Agent 需要指向同一 `cwd` 的**多个独立会话**，请先让第一个会话发出首条消息（草稿转正）后再创建下一个，或为每个 Agent 分配不同的 `cwd`（如独立子目录 / `git worktree`）。
2. **并发写防冲突**
   - 多个会话同时修改同一工作区会互相覆盖。推荐：
     - 并发写任务：按模块拆分目录或使用独立 `git worktree`（各自传不同 `--cwd`）；
     - 调研 + 实现并行：多个只读会话使用 `--mode ASK` 或 `--mode PLAN`，仅保留一个写入会话使用 `--mode AUTO`。
3. **审批决策策略**
   - 自动化无人值守且信任任务时，使用 `--permission FULL_ACCESS`。
   - 需要细粒度管控时，使用默认档位并通过 HTTP + SSE 订阅 `permission_request` / `elicitation_request`，按需放行或拒绝，或由用户在 LingXi 桌面端审批。
4. **会话复用与探索**
   - 同主题追问复用 `sessionId`（`lx run --session <id>`）。
   - 需要从某一轮分叉验证多种方案时，调用 `POST /sessions/{id}/fork` 传入 `fromTurnId`。
