# 远程接入机制（远程指令与手机端）

手机端 App 通过局域网连接本机后端，远程下达指令并查看执行过程。本文说明接入层的鉴权判据、
凭证交付链路，以及哪些地方是"刻意不灵活"的。

## 1. 为什么必须有鉴权

改动之前的事实：后端 `server.address` 未设置（监听所有网卡）、无任何鉴权、`CorsConfig` 是
`allowedOriginPatterns("*")` + `allowCredentials(true)`。三者叠加的后果是**任意网页里的 JS 都能
跨域读 `http://127.0.0.1:8088` 的响应，并下发指令给 agent**；同一局域网内的其他机器同理。

因此接入层的第一要务不是"让手机连上"，而是"只让配对过的设备连上"。手机端 App 只是顺带得到的能力。

## 2. 鉴权判据（单一判据，无来源豁免）

一个请求通过鉴权，当且仅当两段都成立：

1. `Authorization: Bearer <token>` 的签名与有效期校验通过（HS256，密钥见 §4）；
2. token 的 `sub`（`device_id`）在 `remote_device` 台账里存在。

第 2 条是撤销的落点：**撤销设备 = 删台账行**，已签发的 token 立刻失效，不需要换密钥、
不需要黑名单、不引入 Redis。

刻意**不**按来源地址开豁免。理由见 §1：回环地址在本机浏览器里并不等于"可信来源"。
桌面端因此也是"一台已登记设备"（`device_id = local-desktop`），走同一条判据。

### 2.1 唯一例外：GET 的 `access_token` 查询参数

`<img src>`、下载链接无法自定义请求头。媒体类接口因此额外接受 `?access_token=...`，
且**只对 GET 生效**（POST 带这个参数仍返回 401，已实测）。

代价必须写清：凭证会出现在访问日志与 Referer 里。这是浏览器语义下无法回避的取舍，
不得把该参数扩到写操作，也不得再为其他场景新开口子。

## 3. 凭证交付链路

```
后端启动
  ├─ ApplicationRunner(HIGHEST_PRECEDENCE)     建库
  └─ RemoteDesktopCredentialPublisher(+1)      ← 必须晚于建库，否则 remote_device 还不存在
        ├─ 生成/读取 secret.json（HMAC 密钥，32 字节）
        ├─ ensureLocalDesktop()               幂等补齐 local-desktop 台账行
        └─ 签发 desktop token → 写 <state>/desktop-token

Electron 主进程  ipcMain.handle('remote:auth-token')  读同一个文件
preload          window.electronAPI.authToken()
渲染层           utils/apiToken.ts 缓存一次成功读取 → axios 拦截器 + 原生 fetch 统一带 Bearer
```

**为什么必须由后端签发**：桌面端启动时没有任何凭证，却要向自己要凭证 —— 这个循环只能由后端
在启动时落盘解决。

**为什么明文落盘不降低安全性**：同目录的 `secret.json` 就是签名密钥，读得到它就能自签任意
token。token 文件只是同一信任域里的便利拷贝。

**开发态与安装版共用同一个默认目录** `~/.lingxi/remote`（`lingxi.remote.state-directory` 缺省值）。
因此 IDE 启动的后端与安装版后端读写的是同一份密钥 —— 两边签出的 token 互相可验，
不会出现"Electron 读到另一个实例的凭证"的错配。

## 4. 密钥与恢复路径

- 密钥缺失或损坏 → 重新生成。代价：所有已签发 token 失效。
- 桌面端：下次启动自动拿到新 token，无需人工干预。
- 手机端：需要重新配对。这是明确的、可执行的恢复路径，不是静默失败。
- 删除 `desktop-token` 或 `secret.json` 都不会让应用无法启动，只影响接入凭证。

## 5. 配对流程与限流

| 端点 | 鉴权 | 说明 |
|---|---|---|
| `POST /remote/pairing/code` | 需要 | 生成 6 位码，默认 5 分钟有效，同时返回本机可达地址与端口 |
| `POST /remote/pairing/exchange` | **匿名** | 全链路唯一匿名端点：手机此时还没有 token |
| `GET /remote/pairing/devices` | 需要 | 设备台账，本机桌面端排第一 |
| `DELETE /remote/pairing/devices/{id}` | 需要 | 撤销；对 `local-desktop` 直接拒绝并给出文案 |

配对码**单次消费**：无论兑换成功与否，码在使用后即作废。

匿名兑换端点自带来源地址限流：连续失败达到 `pairing-max-failures`（默认 5）即锁定
`pairing-lock-duration`（默认 5 分钟）。没有这层保护，6 位码可以在有效期内被穷举。

## 6. 插拔

`lingxi.remote.enabled=false` 时，`RemoteAuthFilter` 与 `RemoteDesktopCredentialPublisher`
**整个不装配**（`@ConditionalOnProperty`），等价于移除接入层，而不是"装了但放行"。

该开关只用于隔离排查：关掉即回到 §1 描述的裸奔状态，不是可长期使用的运行档位。

## 7. 请求侧改动面

| 位置 | 改动 |
|---|---|
| `services/interceptor.ts` | axios 请求拦截器统一加 `Authorization`；401 新增 `unauthorized` 分类 |
| `services/agent.ts` | 下发 / 重发 / 会话事件流三条原生 fetch 加头 |
| `services/applicationEventStream.ts` | 应用事件流加头 |
| `services/draft.ts` | 关闭前落盘草稿加头；草稿图片 URL 追加 `access_token` |
| `utils/apiToken.ts` | 凭证缓存；只缓存成功读取，失败不缓存（否则后端晚就绪会被永久钉死） |

## 8. 已知边界

- **只解决"谁能连"，不解决"传输是否加密"**：局域网内为明文 HTTP。跨公网使用必须先经
  VPN / 隧道等加密通道，不能直接把 8088 暴露到公网。
- 命令审批、选择项应答等交互目前只在桌面端完成；手机端只具备"下发 / 观察 / 停止"能力。
- 5 位以上权限的边界没变：持有 token 的设备与桌面端拥有同样的 agent 操作权。
