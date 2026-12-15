# qq-bridge

把 QQ 消息翻译成 LingXi 会话指令的独立桥进程（OneBot v11 → LingXi HTTP/SSE）。

> ⚠️ **占用 QQ 号 = 能把你这台电脑遥控起来。** 白名单只填你自己，风险最高的操作别指望在 QQ 侧拍板。
> 不把 LingXi 的 8088 暴露公网：监听所有网卡 + CORS 全开 + 明文 HTTP，跨机请走隧道。

## 它是什么

桥就是**一台已登记的外部设备**：自己生成 Ed25519 密钥，用桌面端「远程接入」的 6 位配对码
换一张 Bearer 令牌（`kind=MOBILE`），之后所有请求都带它。LingXi 后端零改动 ——
权限档位、工具审批、检查点、用量审计原样复用。

```
QQ ⇄ 腾讯 ⇄ NapCat/Lagrange（协议端·持个人号） ⇄ WS(OneBot v11) ⇄ qq-bridge ⇄ HTTP/SSE ⇄ LingXi 8088
```

## 怎么跑

1. 起一个 OneBot v11 协议端（NapCat / Lagrange），开启 WebSocket 服务端（正向 WS），记下端口。
2. 桌面端 →「远程接入」→ 生成 6 位配对码（5 分钟内有效）。
3. `cp config.example.json config.json`，填 `onebot`、`access.allowUsers`、`lingxi.pairingCode`。
   `sessions.defaultWorkspaceId` 是工作空间 id，**必须写成字符串**（形如 `"2132659987412021249"`）：
   它是雪花 Long，超过 JS 安全整数，写 JSON 数字会在解析时被静默改成另一个 id；
   不知道填什么就去桌面端看工作空间 id，或把首条消息的 `workspaceId` 从请求里拷下来。
4. `node src/main.mjs [config.json]`（不带参数时读 `~/.lingxi/qq-bridge/config.json`）。

首次启动会 `/remote/bootstrap` 并写 `pinned.json`（记住后端 instanceId + 指纹，known_hosts 语义）。
**接入失败一次就停手**，不自动重试 —— 匿名端点按来源地址限流，桌面端和桥共用额度，死磕会把桌面端一起锁 5 分钟。

## 命令

| 发什么 | 作用 |
| --- | --- |
| 任意文本 | 下发一轮，执行完回一条摘要 |
| `/where` | 看当前会话、状态、权限档位 |
| `/stop` | 停止当前执行（子会话与待发送队列一起停） |
| `/new` | 开新会话（草稿期未过时会拿回同一条，会如实告知） |
| `/compact` | 压缩当前上下文 |
| `/ok A1` `/no A1` | 批准 / 拒绝待审批卡片 |
| `/ans A1 2` | 回答选择题（选项编号或原文） |

出站只有两类：**必须立刻发的**（审批卡 / 失败 / 停止）与**终态摘要**。中间事件只累计，不刷屏。

### 审批回流

执行暂停时（`EXECUTION_SUSPENDED`）桥会拉 `GET /session/{rootId}/bootstrap` 的 `toolCalls[]`，
把未决卡片公告成 `A1 / A2 …`；卡片正文取自 `ToolCallVO.content`，决策带 `expectedVersion`
提交到 `POST /tool-call/decisions`。

- 多张卡挂着时**裸 `/ok` 会被拒**，必须指明编号（绝不默认批最早的）
- 决策业务码是 HTTP 200 + `code 4090~4095`：4090 会自动重同步并让你重发，4093 说明执行已结束
- 断线/重启后 `READY` 帧会重新拉一次未决卡片，同一张卡不重复公告
- 同一张卡换了版本（重新登记）时只刷新版本，**编号不变**

## 权限档位

档位是**进程级全局设置**，桥不改它，只在 `/where` 里回显。想从 QQ 侧真干活，请到桌面端把档位调成
`DELEGATED_APPROVAL`；`APPROVAL_REQUIRED` 会让每条命令都弹卡。

## 群聊（只读）

群聊要同时满足三个条件才回应：**群在 `access.allowGroups` 里** + **@ 了机器人** + **发件人在 `allowUsers` 里**。
任一不满足就**静默丢弃**（群里回一句「你没权限」等于告诉陌生人这号在跑什么）。

- 群聊固定按只读意图下发：`mode=ASK` → 后端强制收口成 `READ_ONLY_REVIEW`
- 一个群一条绑定（`group:<gid>`）一条会话；群里信息共享，会话也共享
- 回复、摘要、卡片全部发回群里；私聊绑定不受影响
- 要真干活请走私聊 —— 群里的输出全员可见

## 本地状态（`stateDir`，默认 `~/.lingxi/qq-bridge`）

| 文件 | 内容 | 丢了会怎样 |
| --- | --- | --- |
| `identity.json` | Ed25519 私钥（0600） | 重新配对 |
| `pinned.json` | 后端 instanceId / 指纹 / deviceId | 重新配对 |
| `bindings.json` | QQ ↔ 会话绑定 + 消息去重表 | 重新 `/new`，旧会话还在桌面端 |

令牌不落盘：私钥在手，随时能换新的。

## 测试

```bash
node --test
```

全部离线（不连真 NapCat、不连真后端）。

## 当前范围

P1：私聊 + 下发 + 摘要 + `/stop` + `/new` + `/where` + `/compact`。
P2：审批回流（`/ok` `/no` `/ans`，带版本校验）。
P3：群聊（白名单群 + @ + 固定只读意图）。
图片是后续阶段；`/ans` 仅走单条 `action=ANSWER`（分组答题需要 `responseId`，`ToolCallVO` 里没有）。
