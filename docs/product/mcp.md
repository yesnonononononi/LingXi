# MCP 服务配置与使用

给本机接入一个外部 MCP 服务（远程 HTTP 服务，或本机可执行程序）的产品口径：
在哪配、配置长什么样、改完怎么生效、有哪些边界。

## 一、界面入口

**设置 → MCP 服务**。页面顶部是「新建服务」，每条服务卡片上有启用/停用、测试连接、重新连接，
OAuth 服务另有「去授权」。模型能不能用到这个服务的工具，取决于它是否启用且连接成功。

新建/编辑表单：

| 表单项 | 说明 |
| --- | --- |
| 服务名称 | 全局唯一，≤64 字符。模型看到的工具名带这个前缀（`github` → `mcp_github_<工具>`） |
| 传输方式 | 只有两个：`streamable-http`（远程服务，填地址）或 `stdio`（本机起子进程，填启动命令）。本版本没有 SSE 客户端传输，界面不提供 `sse`；若存量记录是 `sse`，改它的时候选回 `streamable-http` 就行 |
| 服务地址 | 仅 streamable-http。指向服务的 MCP 端点，如 `https://example.com/mcp/` |
| 启动命令 | 仅 stdio。一行一段 argv，不做 shell 解析，最多 32 段。Windows 上 `npx` 是无扩展名脚本无法直接启动，要写 `npx.cmd` |
| 环境变量 | 仅 stdio。一行一个 `KEY=VALUE`，叠加在继承的进程环境之上 |
| 请求头 | 仅 streamable-http。按 `名称 : 值` 填，如 `Authorization: Bearer xxx` |
| 认证方式 | 「静态凭据（用上方请求头）」或「OAuth 登录（浏览器授权）」。OAuth 只支持 streamable-http |
| 服务描述 | 可选，≤200 字。随提示词下发给模型，帮它判断这个服务是否相关 |
| 高级选项 | 初始化超时（默认 30000ms）、执行超时（默认 60000ms）、输出上限（默认 20000）、协议版本、自动健康检查、健康检查间隔、重连间隔、图片转发。留空即沿用 MCP 客户端库默认 |

几条行为口径：

- 保存即落盘并尝试连接；连接失败不影响保存，卡片上会显示失败原因，之后可点「重新连接」重试。
- 选 OAuth 且本机还没有凭据时，保存后停在「需要授权」而不去握手；点「去授权」在浏览器完成授权后自动重建连接。
- 「测试连接」是独立的一次性连接，既不受在用的连接影响，也不会改变它。
- OAuth 令牌单独落盘，不在配置文件里：换机器用配置迁移包搬家后，OAuth 服务需要重新授权一次。

## 二、配置文件

- 位置：`~/.lingxi/config/mcp.json`（Windows 即 `%USERPROFILE%\.lingxi\config\mcp.json`）
- 形态：**一个 JSON 数组**，一条记录一个服务。整文件读写，不做局部修改。
- 常规路径是界面操作。只有在界面用不了（脚本、远程会话）时才手改文件：**改之前先退出应用**，
  否则界面的写操作会和手改抢同一份文件。

stdio 记录（本机可执行程序）：

```json
{
  "id": 2131418151907373056,
  "name": "playwright",
  "transport": "stdio",
  "url": null,
  "headers": null,
  "command": "[\"npx.cmd\",\"--yes\",\"@playwright/mcp@latest\"]",
  "env": null,
  "description": "浏览器自动化工具",
  "auth": null,
  "initializationTimeout": 30000,
  "executionTimeout": 60000,
  "protocolVersion": null,
  "autoHealthCheck": null,
  "healthCheckInterval": null,
  "reconnectInterval": null,
  "allowImages": null,
  "maxOutput": 20000,
  "status": 1,
  "source": "USER",
  "createTime": "2026-12-17T05:15:36.474Z",
  "updateTime": "2026-12-17T05:15:36.474Z"
}
```

streamable-http 记录（远程服务，带静态令牌）：

```json
{
  "id": 2131418151907373057,
  "name": "example-http",
  "transport": "streamable-http",
  "url": "https://mcp.example.com/mcp/",
  "headers": "{\"Authorization\":\"Bearer <token>\"}",
  "command": null,
  "env": null,
  "description": "示例远程服务",
  "auth": null,
  "initializationTimeout": 30000,
  "executionTimeout": 60000,
  "protocolVersion": "2025-11-25",
  "autoHealthCheck": null,
  "healthCheckInterval": null,
  "reconnectInterval": null,
  "allowImages": null,
  "maxOutput": 20000,
  "status": 1,
  "source": "USER"
}
```

## 三、字段全表

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `id` | ✅ | 长整型，全局唯一。手改时自己给一个未占用的号；缺 `id` 会让服务列表加载失败 |
| `name` | ✅ | 服务名，全局唯一，≤64 字符；模型看到的工具名前缀（`draw.io` → `mcp_draw_io_<工具>`）。不能与宿主自建的服务 `lingxi-browser`、`lx-plugin-<插件id>` 重名 |
| `transport` | ✅ | `streamable-http` 或 `stdio`。存量文件里的 `sse` 仍能被读出（枚举保留），但装配时必被拒（「SSE 传输不受支持，请改用 streamable-http」，状态为连接失败） |
| `url` | http 系必填 | 服务端点，≤1024 字符 |
| `command` | stdio 必填 | **JSON 数组字符串**，argv 逐段，最多 32 段、单段 ≤1024 字符 |
| `headers` | — | **JSON 对象字符串**（http 系），如 `"{\"Authorization\":\"Bearer xxx\"}"` |
| `env` | — | **JSON 对象字符串**（stdio） |
| `auth` | — | **JSON 对象字符串**；`null` = 只用静态请求头；OAuth 为 `"{\"mode\":\"oauth\",\"clientId\":null,\"scopes\":[],\"authorizationServer\":null}"`，且只允许 streamable-http |
| `description` | — | 服务描述，≤200 字，随提示词下发给模型 |
| `initializationTimeout` | — | 握手超时，毫秒，默认 30000 |
| `executionTimeout` | — | 单次工具调用超时，毫秒，默认 60000 |
| `maxOutput` | — | 单次输出字符上限，默认 20000 |
| `protocolVersion` | — | `yyyy-MM-dd`（如 `2025-11-25`）；`null` 表示让客户端库自行探测。服务端拒绝探测版本时可钉死 |
| `autoHealthCheck` | — | `true`/`false`；`null` 沿用客户端库默认（开启） |
| `healthCheckInterval` / `reconnectInterval` | — | 毫秒；`null` 沿用客户端库默认 |
| `allowImages` | — | 只有 `false` 才关闭图片转发；`null` 与 `true` 都按转发处理 |
| `status` | ✅ | `1` 启用 / `0` 停用。不写 `status` 等同未启用：既不连接，也不进工具集 |
| `source` | — | `USER` = 用户手配（手改就写它）；`HOST` = 宿主自建（内置浏览器、插件网关），那些记录由应用维护，不要手改 |
| `createTime` / `updateTime` | — | ISO 时间戳，可省略 |

## 四、改完怎么生效

- **读是实时的**：配置每次访问都从磁盘读，没有内存缓存。手改新增的记录，重新进入「设置 → MCP 服务」就能看到
  （状态显示「未连接」，因为连接还不存在）。
- **连接不跟随文件**：应用不监听配置文件。连接只在三个时机建立：① 应用启动；② 界面保存配置；③ 点卡片上的「重新连接」。
- 所以手改 `mcp.json` 新增服务后，要让它真正可用，二选一：**重启应用**，或回到「设置 → MCP 服务」对该服务点「重新连接」。
- 改 `url` / `command` / `headers` / `env` 等连接参数同理：重启，或点「重新连接」。
- 手改 `status: 0` 不会断开已有连接（要重启或在界面点「停用」）；改 `name` 等于换工具名前缀，历史对话里对旧工具名的调用会失效。

## 五、边界与已知限制

- **没有 SSE 传输**：界面只提供 `streamable-http` 与 `stdio` 两个选项（旧版本存下的 `sse` 记录仍能读出、但连接必失败，提示「SSE 传输不受支持，请改用 streamable-http」）。只提供 SSE 端点的服务在本版本用不了；碰上 `sse` 记录就改成 `streamable-http` 或删掉。
  手改 `mcp.json` 写 `sse` 同理：文件存得下，连接那一步才报错。
- **OAuth 仅支持 streamable-http**；stdio 服务配 OAuth 会被拒绝。
- 静态凭据（`headers` / `env`）明文存在 `mcp.json` 里，界面回显为掩码、原样提交不会把真值覆盖成掩码；
  配置迁移包会带走 `mcp.json`（含这些明文令牌），OAuth 令牌不在包内。
- stdio 子进程以当前用户权限在本机运行，不在沙箱内：启动命令里的可执行文件必须在 PATH 或写完整路径。
- 单次工具调用超过执行超时就明确失败，不自动重试。
- 失败原因显示的是错误类型，不含服务地址与凭据。
- 停用、删除、改名都会让该服务在下一轮请求里从模型可见工具集中消失（或换前缀）。
