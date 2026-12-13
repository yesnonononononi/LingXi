# 远程接入机制

客户端（桌面端、手机端）连接 LingXi 后端的接入层：谁能连、凭证怎么来、失效后怎么恢复。
模型参照 SSH —— **设备自持私钥，后端只存公钥；初始信任靠一次性的带外码；后端身份由密钥指纹固定。**

## 1. 为什么必须有鉴权

后端 `server.address` 未设置（监听所有网卡）、`CorsConfig` 是 `allowedOriginPatterns("*")` +
`allowCredentials(true)`。两者叠加的后果是**任意网页里的 JS 都能跨域读 `http://127.0.0.1:8088`
的响应，并下发指令给 agent**；同一局域网内的其他机器同理。

因此接入层的第一要务不是"让对端连上"，而是"只让登记过的设备连上"。

## 2. 鉴权判据（单一判据，无来源豁免）

一个请求通过鉴权，当且仅当三段都成立：

1. `Authorization: Bearer <token>` 的签名、有效期、签发者（`iss` = 本实例 instanceId）校验通过（RS256）；
2. token 的 `sub`（`device_id`）在 `remote_device` 台账里存在；
3. 该请求不是匿名端点（§3 的四个）或 CORS 预检。

第 2 条是撤销的落点：**撤销设备 = 删台账行**，已签发的令牌立刻失效，不需要换密钥、
不需要黑名单、不引入 Redis。

刻意**不**按来源地址开豁免：回环地址在本机浏览器里并不等于"可信来源"。桌面端与手机端走完全
同一条判据，桌面端不是"特权设备"。

### 2.1 唯一例外：GET 的 `access_token` 查询参数

`<img src>`、下载链接无法自定义请求头。媒体类接口因此额外接受 `?access_token=...`，
且**只对 GET 生效**（POST 带这个参数仍返回 401）。代价是凭证会出现在访问日志与 Referer 里，
不得把该参数扩到写操作，也不得再为其他场景新开口子。

## 3. 建立信任的四个匿名端点

它们本身构成不了访问（接入码单次消费、挑战串单次消费），挡在鉴权之外是先有鸡还是先有蛋的唯一解法。

| 端点 | 说明 |
|---|---|
| `GET /remote/identity` | 后端 `{instanceId, fingerprint}`；客户端接入前核对身份 |
| `POST /remote/bootstrap` | `{code, deviceName, kind, publicKey}` → `{instanceId, fingerprint, deviceId, token, ...}` |
| `POST /remote/auth/challenge` | `{deviceId}` → 一次性挑战串（默认 60 秒有效） |
| `POST /remote/auth/token` | `{deviceId, challenge, signature}` → 新令牌 |

其余端点全部需要凭证，包括设备管理：

| 端点 | 说明 |
|---|---|
| `POST /remote/pairing/code` | 生成 6 位接入码（默认 5 分钟），同时返回可达地址与端口 |
| `GET /remote/pairing/devices` | 设备台账，桌面端排第一 |
| `DELETE /remote/pairing/devices/{id}` | 撤销；**撤销当前设备被拒绝**（否则本客户端立刻失去资格且无处自救） |

**握手只做一次，不做每请求签名**：令牌默认 24 小时有效，到期由客户端用私钥重新换一张。
私钥在手，续期零成本，所以长有效期没有收益，只有泄露窗口。

## 4. 后端本地状态（`lingxi.remote.state-directory`，缺省 `~/.lingxi/remote`）

| 文件 | 作用 | 丢失/损坏的后果 |
|---|---|---|
| `signing-key.json` | RSA-2048 签署密钥（host key 等价物） | **指纹变化，所有客户端拒绝连接**，需逐个重新接入 |
| `instance.json` | 实例标识，令牌的 `iss` | 同上（instanceId 变化同样触发拒绝） |
| `bootstrap-code` | 启动期一次性接入码，0600，用后即焚 | 无影响 |
| `bootstrap-consumed` | 消费标记；存在即不再自动下发接入码 | 删掉它并重启 = 显式重开接入窗口 |

启动顺序：建库（`HIGHEST_PRECEDENCE`）→ `RemoteBootstrapPublisher`（`+1`，必须晚于建库）落盘密钥与实例标识 →
按「台账里没有桌面端」或「无消费标记」决定是否下发接入码。启动期不发任何令牌。

旧凭证体系的 `secret.json` 与 `desktop-token` 会在启动时清理：前者是已废弃的 HMAC 根密钥，
后者是一张可直接使用的凭证，留在盘上只是无主的敏感文件。

## 5. 客户端本地状态（`userData/remote-identity/`）

| 路径 | 作用 |
|---|---|
| `identity.json` | 本机唯一的 Ed25519 私钥（所有后端共用；后端用 deviceId 区分身份） |
| `backends.json` | 已知后端清单：`baseUrl` / `alias` / `instanceId` / `fingerprint` / `deviceId` |
| `tokens/<instanceId>.json` | 每台后端一份短期凭证，**互不混用** |

按 `instanceId` 索引而不是按地址：地址会变（端口调整、隧道重建、域名回收再分配），
按地址索引的凭证一旦地址变了就全部失联。

私钥只在 Electron 主进程，渲染层只能通过 IPC 拿到某台后端的凭证。

## 6. 失效与恢复

| 情况 | 现象 | 恢复 |
|---|---|---|
| 令牌过期 | 请求 401 | 客户端自动重新握手，无需人工干预 |
| 设备被撤销 | 请求 401，握手报「设备未登记」 | 重新接入（需要接入码） |
| 后端签署密钥重建 / 实例标识丢失 | 客户端报后端身份已变化并拒绝连接 | 确认后删除该后端记录，再用接入码重新接入 |
| 客户端私钥丢失 | 无法握手 | 重新接入即可（旧台账行留着无害，可手动撤销） |
| 接入码已用过 | 报「接入码无效或已被使用」 | 删 `bootstrap-consumed` 后重启后端 |

「后端身份变化」不做自动放行：客户端无法区分「我重建了」和「有人在链路上冒充」，
所以只报错并把决定权交给用户。

## 7. 限流

匿名端点全部按来源地址限流：连续失败达到 `pairing-max-failures`（默认 5）即锁定
`pairing-lock-duration`（默认 5 分钟）。

挑战端点是匿名且按 deviceId 存状态的，因此**每个设备最多 3 个未过期挑战**，满了拒绝新申请
而不是挤掉旧的 —— 挤掉旧的等于让任何人对任意设备发起"换不到令牌"的拒绝服务。

## 8. 插拔

`lingxi.remote.enabled=false` 时，`RemoteAuthFilter` 与 `RemoteBootstrapPublisher`
**整个不装配**（`@ConditionalOnProperty`），等价于移除接入层，而不是"装了但放行"。
该开关只用于隔离排查：关掉即回到 §1 描述的裸奔状态，不是可长期使用的运行档位。

## 9. 请求侧改动面

| 位置 | 改动 |
|---|---|
| `services/interceptor.ts` | axios 请求拦截器统一加 `Authorization`；401 新增 `unauthorized` 分类 |
| `services/agent.ts` | 下发 / 重发 / 会话事件流三条原生 fetch 加头 |
| `services/applicationEventStream.ts` | 应用事件流加头 |
| `services/draft.ts` | 关闭前落盘草稿加头；草稿图片 URL 追加 `access_token` |
| `utils/apiToken.ts` | 按当前后端地址取凭证；401 时触发一次重新握手再重放 |

## 10. 已知边界

- **只解决"谁能连"，不解决"传输是否加密"**：局域网内为明文 HTTP。跨公网使用必须先经
  VPN / 隧道等加密通道，不能直接把 8088 暴露到公网。
- 同一把设备密钥可以登记到多台后端；「A 的令牌打到 B」在验签阶段就失败，因此不互认是免费的。
- 命令审批、选择项应答等交互目前只在桌面端完成；手机端只具备"下发 / 观察 / 停止"能力。
- 持有有效令牌的设备与桌面端拥有同样的 agent 操作权；令牌有效期是唯一的自动收口手段。
