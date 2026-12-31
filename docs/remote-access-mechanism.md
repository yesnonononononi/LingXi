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
| `GET /remote/identity` | 后端 `{instanceId, fingerprint, hostId, appVersion, protocolVersion}`；客户端据此核对身份（`hostId` 用于同机判定，见 §10） |
| `POST /remote/bootstrap` | `{code, deviceName, kind, publicKey}` → `{instanceId, fingerprint, deviceId, token, ...}` |
| `POST /remote/auth/challenge` | `{deviceId}` → 一次性挑战串（默认 60 秒有效） |
| `POST /remote/auth/token` | `{deviceId, challenge, signature}` → 新令牌（签名原文见 §3.1） |

其余端点全部需要凭证，包括设备管理：

| 端点 | 说明 |
|---|---|
| `POST /remote/pairing/code` | 生成 6 位接入码（默认 5 分钟），同时返回可达地址与端口 |
| `GET /remote/pairing/devices` | 设备台账，桌面端排第一 |
| `DELETE /remote/pairing/devices/{id}` | 撤销；**撤销当前设备被拒绝**（否则本客户端立刻失去资格且无处自救） |
| `POST /remote/ws-ticket` | `{scope}`（`terminal` / `agent`）→ 一次性短命票据（默认 30 秒），供浏览器 WebSocket 升级握手（`?ws_ticket=...`）原子消费，避免长命 Bearer 令牌进入 URL 查询串 |
| `POST /ssh/remote/tunnel` | `{target, configPath?, profile?}` → 经宿主后端按需开一条通往远端既有后端的临时 SSH 隧道，返回 `{target, baseUrl, instanceId, fingerprint, appVersion, protocolVersion, failure}` |
| `DELETE /ssh/remote/tunnel` | 关闭宿主持有的全部临时 SSH 隧道 |

**握手只做一次，不做每请求签名**：令牌默认 24 小时有效，到期由客户端用私钥重新换一张。
私钥在手，续期零成本，所以长有效期没有收益，只有泄露窗口。

### 3.1 握手签名原文

```
lingxi-auth-v1\n{instanceId}\n{后端签署密钥指纹}\n{deviceId}\n{challenge}
```

两端各自按自己**已核对过**的后端身份组装原文（服务端用本机的实例标识与指纹，客户端用 `backends.json`
里刚核对过的那一条），因此：

- 一台恶意后端 B 无法把诚实后端 A 的挑战串转给客户端签名再中继回 A —— 客户端签的原文里写的是 B 的身份，
  A 按自己的身份组装必然验不过；
- 客户端不再对服务端下发的任意文本签名，B 也就拿不到一份「对任意内容成立」的签名。

只签裸挑战串的时代结束了：**协议不兼容，旧客户端必须与后端一起升级**（表现为握手失败，重新接入即可）。

## 4. 后端本地状态（`lingxi.remote.state-directory`，缺省 `~/.lingxi/remote`）

| 文件 | 作用 | 丢失/损坏的后果 |
|---|---|---|
| `signing-key.json` | RSA-2048 签署密钥（host key 等价物） | **指纹变化，所有客户端拒绝连接**，需逐个重新接入 |
| `instance.json` | 实例标识，令牌的 `iss` | 同上（instanceId 变化同样触发拒绝） |
| `bootstrap-code` | 启动期一次性接入码，0600，用后即焚 | 无影响 |
| `bootstrap-consumed` | 消费标记；存在即不再自动下发接入码 | 删掉它并重启 = 显式重开接入窗口 |

落盘方式由一处固定（`RemoteStateFiles`）：目录 `0700`、文件 `0600`，且一律「写临时文件 → 收紧权限 →
原子替换」。直接覆盖写在写到一半掉电时会留下半截 JSON，下次启动按「密钥损坏」重建，
等于把全部客户端踢下线；不设权限则在默认 umask 下是 `0644`，同机任何用户都能拿到
能伪造任意设备令牌的私钥。

启动顺序：建库（`HIGHEST_PRECEDENCE`）→ `RemoteBootstrapPublisher`（`+1`，必须晚于建库）落盘密钥与实例标识 →
按「台账里没有可握手的桌面端」或「无消费标记」决定是否下发接入码。启动期不发任何令牌。

**端口监听早于以上全部步骤**（Tomcat 先起来，`ApplicationRunner` 后执行）。因此后端提供
`GET /startup/ready`：启动期走完返回 200，否则 503；桌面端启动器以它作为「后端可用」信号，
而不是「端口能连」。这个端点匿名，因为它只返回一个状态码。

客户端首屏也以这个探针为**唯一**门控：未放行前不挂载业务页面、不发业务请求。宿主侧只上报
失败归因（进程就绪前退出、端口被别的程序占用、产物缺失或超时），不另立一套就绪状态。
后端不由宿主托管时（远程地址、开发态）门控直接放行，交给业务自身的错误态说话。

旧凭证体系的 `secret.json` 与 `desktop-token` 会在启动时清理：前者是已废弃的 HMAC 根密钥，
后者是一张可直接使用的凭证，留在盘上只是无主的敏感文件。

## 5. 客户端本地状态（`userData/remote-identity/`）

| 路径 | 作用 |
|---|---|
| `identity.json` | 本机唯一的 Ed25519 私钥（所有后端共用；后端用 deviceId 区分身份） |
| `backends.json` | 已知后端清单：`baseUrl` / `alias` / `instanceId` / `fingerprint` / `deviceId` / `deviceName` / `kind` / `deviceFingerprint` / `addedAt` / `hasToken` / `sshTarget` / `sshConfigPath` / `sshProfile` |
| `tokens/<instanceId>.json` | 每台后端一份短期凭证，**互不混用** |

`sshTarget` 是经 SSH 隧道接入时的主机目标（config 别名或 `[user@]host[:port]`），`sshConfigPath` 是可选的自定义 ssh config，
`sshProfile` 是远端安装根下的实例名；三者由宿主维护、渲染层只读，重新配对时按字段各自继承。
`hasToken` 在每次读取清单时按凭证是否仍有效现算。

`alias` 是本机后端列表的显示名，不上报后端；`deviceName` 是后端设备台账里的展示名。
设备名上限 32 个字符（按 Unicode 码点计），由宿主统一清洗与截断：用户填的优先，没填取本机主机名。

按 `instanceId` 索引而不是按地址：地址会变（端口调整、隧道重建、域名回收再分配），
按地址索引的凭证一旦地址变了就全部失联。

私钥只在 Tauri Rust 宿主进程，渲染层只能通过 IPC 拿到某台后端的凭证。

取凭证的宿主命令 `remote_auth_token` 与 `remote_auth_renew` 返回同一形态 `{token, failure}`：失败原因
（`NOT_PAIRED` / `IDENTITY_CHANGED` / `BACKEND_UNREACHABLE`）原样带回，渲染层不再自己补发一次握手。
**缓存凭证交出前先用 `GET /remote/identity` 核对当前地址后面仍是台账里那台后端**；核对通过的结论按
「地址 + instanceId + fingerprint」记 30 秒（文件预览这类宿主路径每次取凭证都会走到这里），
失败结论不记 —— 后端刚起或隧道刚重建时记下失败，会把刚就绪的后端拦在门外。`handshake` 与任何台账写入
都会作废这些结论。

首启没有凭证时，只有地址**正是当前档位的本机默认后端**（`default_backend_origin()`：安装版 `http://localhost:8088`，
开发版 `http://localhost:8089`）才读状态目录里的 `bootstrap-code` 自动接入（一次）；回环地址的其它端口可能是别的后端或别人的隧道，
一律走 `NOT_PAIRED` → 重新接入弹窗要接入码。

### 5.1 切换后端与认领地址

切换后端（左上角菜单、设置页、SSH 弹窗、通用设置改址）全部走 `utils/remoteBackend.ts` 一条链路，
同一时刻只放行一次切换。顺序是**让宿主认领地址 → 写地址 → 清内存凭证 → 重载页面**：

- 认领走宿主命令 `remote_claim_backend`（前端 `desktopAPI.claimRemoteBackend`，超时 3s）：地址未记在清单里时
  宿主要先问一次 `GET /remote/identity`，`instanceId` 命中已有记录且指纹一致才把该记录的 `baseUrl` 刷成新地址。
  认领不取凭证、不握手、不送本机接入码；超时或失败一律放过，由后续切换照常进行。
- 不先认领就重载，首帧读到的清单还是旧隧道端口，当前后端匹配落空会被展示成「本机桌面端」。
- 离开远端回到本机默认后端时，顺手 `DELETE /ssh/remote/tunnel` 关掉宿主持有的临时 SSH 隧道（失败不阻塞切换）。

当前后端是「哪一台」按 `instanceId` 认（`utils/activeBackend.ts`）：清单里地址命中就取那条记录的 `instanceId`，
否则问一次匿名的 `GET /remote/identity`；身份只在运行时解析、不落 `localStorage`。
解析不到时才退回按地址匹配 —— 本地转发端口会被别的隧道复用，地址相同不等于同一台。

### 5.2 重载后接回临时 SSH 隧道

临时隧道的本地转发端口随其 SSH 会话生灭（会话空闲到点会被断开，产品不加心跳），而 `localStorage`
与 `backends.json` 里留着的仍是那个已拒连的端口。`composables/useRemoteTunnelRecovery.ts` 在 `App.vue`
挂载时补这一次自愈，三个条件同时成立才动手：**当前后端不是本机默认 origin、`GET /startup/ready` 不通、
清单里这条记录带 `sshTarget`**。

- 退避：首轮立即尝试，此后 500ms 起翻倍、封顶 10 秒、最多 20 次；开成功即按新端口切后端并重载。
- 新隧道返回的 `instanceId` / `fingerprint` 与记录不符（远端被重建、ssh 别名改指别处）时关掉该隧道并停手，
  不切地址 —— 与 §6「身份变化不自动放行」同一条判据。
- `HOST_KEY_UNKNOWN` / `HOST_KEY_MISMATCH` / `SSH_AUTH_FAILED` / `PROXY_JUMP_UNSUPPORTED` /
  `PROTOCOL_INCOMPATIBLE` 是重试也修不好的失败，一次就停；放弃时用 toast 道明原因，不静默收场。
- 同一时刻只跑一轮；用户手动切后端、改了地址或页面卸载后自行退出。
- 后端侧对应 `SshTunnelRegistry`：SSH 会话自己断掉时把台账条目摘掉（值匹配删除，避免误删同一台主机
  重开的新隧道），并把 `SshClient.stop()` 交给独立线程 —— 该回调跑在 sshd 自己的 NIO2 线程上，
  在那里停客户端等于等自己那个 IO 组终止。

## 6. 失效与恢复

| 情况 | 现象 | 恢复 |
|---|---|---|
| 令牌过期 | 请求 401 | 客户端自动重新握手，无需人工干预 |
| 设备被撤销 | 请求 401，推送长连接被就地掐断，握手报「设备未登记或挑战已失效」 | 重新接入（需要接入码） |
| 后端签署密钥重建 / 实例标识丢失 | 客户端报后端身份已变化并拒绝连接 | 确认后删除该后端记录，再用接入码重新接入（同一把公钥会复用原 deviceId） |
| 客户端私钥丢失 | 无法握手 | 重新接入即可（旧台账行留着无害，可手动撤销） |
| 接入码已用过 | 报「接入码无效或已被使用」 | 台账有桌面端时界面重新生成一个；启动期码需删 `bootstrap-consumed` 后重启后端 |

同一把公钥重新接入是**幂等**的：服务端沿用原 deviceId 刷新展示名，不会撞上指纹唯一索引。
没有这一条，官方恢复路径（删客户端记录 → 用新码重新接入）会在后端重建后彻底卡死。

「后端身份变化」不做自动放行：客户端无法区分「我重建了」和「有人在链路上冒充」，
所以只报错并把决定权交给用户。

失败原因必须原样呈到界面（`services/interceptor.ts` 的 `describeAuthFailure`）：
`IDENTITY_CHANGED`（弹窗里先删掉该后端旧记录，再用接入码接入）与 `NOT_PAIRED`（直接填接入码）
处置完全不同，糊成一句「设备未授权」等于让人对着 401 猜。

401 自愈失败时就地弹重新接入弹窗（`composables/useRemotePairing.ts` 的 `requestRemotePairing`，
全站一份，挂在 `App.vue`）：axios 与 `authFetch` 两条通道共用这一个恢复入口。
身份不符仍要用户先删旧记录、再手填接入码，不自动放行。

**已建立的长连接不会自己失效**：握手只发生在建连那一刻，之后推送只看会话分桶。
因此撤销时除删行外还会发一条 `RemoteDeviceRevoked`，由 WS/SSE 通道把该设备的连接全部断开。
反过来，关闭接入层（`enabled=false`）时连接不携带设备身份，也就没有这个机制。

## 7. 限流与内存边界

匿名端点按来源地址限流：**每次尝试先扣一次额度**，成功则退还。前 `pairing-max-failures`（默认 5）次
尝试都能真正执行校验，达到上限时立刻启动 `pairing-lock-duration`（默认 5 分钟）锁定期；
锁定期满后的下一次尝试重新从 0 计起，不会永久锁死。扣账与「是否已锁定」是同一个原子操作，
否则并发请求会在第一个失败落账前全部通过检查，把单窗口的有效猜测量放大到线程池规模倍。

挑战端点是匿名且按 deviceId 存状态的，因此有四道边界：

- 已处于锁定期的来源直接拒绝，单来源在窗口内最多保留 12 个未过期挑战（防止单源换着 deviceId 把全表打满导致全局 DoS）；
- 每个设备最多 3 个未过期挑战，满了拒绝新申请而不是挤掉旧的 —— 挤掉旧的等于让任何人对任意设备
  发起「换不到令牌」的拒绝服务；
- 在册设备键上限 512 个，超限先回收过期项、仍超限则拒绝：这个接口对任意 deviceId 都照发挑战（防枚举），
  键由请求方决定，不设上限就是一条匿名 OOM 路径；
- 设备标识按台账列宽（64）截断，避免超长键把内存撑大。

挑战表的增删都走 `compute`（按键原子）：先 `computeIfAbsent` 再在桶上加锁，会在两者之间留一个
窗口 —— 并发的 `consume` 可能把桶从表里摘掉，随后 `issue` 往孤儿桶里写挑战，握手方按 deviceId 回查必然找不到。

接入码：界面上的码**以最新一个为准**，生成新码即作废旧界面码；生成无上限等于随点击次数放大
6 位数字的碰撞面。

## 8. 插拔

`lingxi.remote.enabled=false` 时，`RemoteAuthFilter` 与 `RemoteBootstrapPublisher`
**整个不装配**（`@ConditionalOnProperty`），`RemoteWebSocketAuthInterceptor` 保持装配但直接放行
（握手拦截器不能条件装配：`WebSocketInfrastructureConfig` 依赖它），两者合计等价于移除接入层，
而不是"装了但放行"。该开关只用于隔离排查：关掉即回到 §1 描述的裸奔状态，不是可长期使用的运行档位。

WS 握手被拒时返回 **401**：绕过过滤器或关闭接入层时，浏览器只会看响应行，
200 会被当成「连上了又立刻断」，而客户端据此无法区分「凭证失效」与「服务异常」。

## 9. 客户端改动面

| 位置 | 改动 |
|---|---|
| `services/interceptor.ts` | axios 请求拦截器统一加 `Authorization`；401 新增 `unauthorized` 分类 |
| `services/agent.ts` | 下发 / 重发 / 会话事件流三条原生 fetch 加头 |
| `services/applicationEventStream.ts` | 应用事件流加头 |
| `services/draft.ts` | 关闭前落盘草稿加头；草稿图片 URL 追加 `access_token` |
| `utils/apiToken.ts` | 按「后端真实 origin」取凭证（不是请求基址）；401 时触发一次重新握手再重放，且 `refreshApiToken` 单飞（同一波 401 只换一张凭证，否则撞上 §7 的单设备 3 个挑战上限）。`authFetchFor(origin, ...)` 面向指定后端取凭证且不读写当前活跃后端的凭证槽位（当前连着远端隧道时向本机后端发控制请求就靠它），也不触发重新接入弹窗 |
| `utils/apiConfig.ts` | `resolveBackendOrigin()`：凭证寻址、「当前后端」判定与宿主直连请求统一按它记账；开发态请求基址是空串（走 Vite 代理），默认 origin 由 Tauri 宿主单点给出（`src-tauri/src/backend.rs` 的 `default_backend_origin()` → `tauriBridge` `defaultBackendOrigin`） |
| `utils/remoteBackend.ts` | 统一的后端切换入口：认领地址 → 写地址 → 清凭证 → 重载；切回本机默认后端时关闭临时 SSH 隧道；并发只放行一次切换 |
| `utils/activeBackend.ts` | 当前后端身份（`instanceId`）的运行时解析，供列表与菜单判定「正在使用」 |
| `composables/useRemotePairing.ts` | 401 自愈失败后的重新接入弹窗：删旧记录、提交接入码、成功后重载 |
| `composables/useRemoteTunnelRecovery.ts` | 重载后接回临时 SSH 隧道（§5.2） |

## 10. 已知边界

- **只解决"谁能连"，不解决"传输是否加密"**：局域网内为明文 HTTP。跨公网使用必须先经
  VPN / 隧道等加密通道，不能直接把 8088 暴露到公网。
- 同一把设备密钥可以登记到多台后端；「A 的令牌打到 B」在验签阶段就失败，因此不互认是免费的。
- 命令审批、选择项应答等交互目前只在桌面端完成；手机端只具备"下发 / 观察 / 停止"能力。
- 持有有效令牌的设备与桌面端拥有同样的 agent 操作权；令牌有效期是唯一的自动收口手段。
- **任意网页仍可以把本机来源锁死 5 分钟**：CORS 全开，页面里的 JS 无需读响应就能发出请求，
  连发 5 次错误请求即可触发来源锁定，桌面端在此期间无法握手续期。取舍已定：给回环地址开豁免
  等于让本机网页无限次穷举 6 位接入码，比 5 分钟自愈的拒绝服务更糟；CORS 收紧也不解决它
  （请求照样会被执行，只是读不到响应）。
- `GET /remote/identity` 匿名返回 `hostId`，任意网页可据此跨站识别本机。它服务于
  「后端是否跑在同一台机器上」的判断（同机才走本地文件框），暂不关闭。
- 撤销设备掐断长连接依赖连接登记了设备标识：关闭接入层、或由服务端内部触发的建连没有身份，
  这类连接不受撤销影响。
