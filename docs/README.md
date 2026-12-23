# LingXi 核心机制文档

这里是 `LingXi` 的核心机制说明，写给需要**理解系统怎么运转**的人：新加入的开发者、要改某条链路的工程师、以及需要判断「这个改动会不会踩到边界」的评审者。

## 这些文档讲什么

讲机制，不讲实现。

- 讲：这个机制为什么存在、由哪些角色协作、有哪些不能破的边界、状态怎么流转、失败时怎么退。
- 不讲：类名、方法签名、建表语句、字段版本号、测试类名。想核对代码，直接看源码——文档里的结论都能在源码里找到落点，但文档不复述代码。

一份好的机制文档应该让你在**不看代码**的情况下判断出：这个改动会不会破边界、用户的哪种操作会走到降级路径、出问题时该看哪一段。如果你的疑问是「这个方法是哪个类实现的」，那不是这些文档的职责。

## 怎么读

不要从头读。按你手上的问题挑入口：

| 你想搞清楚 | 先读 |
| --- | --- |
| 一条消息发出去之后发生了什么 | [会话执行主干](session-execution-mechanism.md) |
| 为什么有的工具要弹审批、点同意之后怎么继续 | [工具调用与审批决策](tool-approval-mechanism.md) |
| 模型到底看到了什么、上下文什么时候被压缩 | [上下文装配与压缩](context-assembly-mechanism.md) |
| 记忆和项目 wiki 什么时候进请求 | [记忆维护机制](memory-mechanism.md) |
| 技能是怎么被找到并加载的 | [技能与指令注入](skill-mechanism.md) |
| 外部工具（MCP）怎么接进来、授权怎么走 | [MCP 接入与授权](mcp-mechanism.md) |
| 执行卡住了/断线了/重启了会怎样 | [执行受理、停止与恢复](execution-lifecycle-mechanism.md) |
| 模型怎么自己反复推进直到达成目标 | [目标循环](goal-loop-mechanism.md) |
| 多步任务的进度在哪看、为什么它不阻塞 | [执行清单](checklist-mechanism.md) |
| 怎么把活派给其它 Agent、凭什么算交付 | [子代理委派与团队协作](subagent-delegation-mechanism.md) |
| 想从某一轮另开一条路 / 改写重来 | [会话分叉、重发与回滚](session-branch-mechanism.md) |
| 这一轮改了哪些文件、能不能撤回去 | [文件改动记录与差异预览](file-change-record-mechanism.md) |
| 这一轮花了多少、花在哪 | [用量归因与审计](token-audit-mechanism.md) |
| 权限档位到底限制住了什么 | [权限档位与安全边界](security-policy-mechanism.md) |
| 数据存在哪、为什么会长胖 | [本地数据与存储演进](storage-mechanism.md) |
| 主任务旁边开个对话为什么不会打架 | [侧栏聊天机制](side-chat-mechanism.md) |
| 让它自己定时跑起来要注意什么 | [定时任务机制](scheduled-task-mechanism.md) |
| 在文件里对某几行提意见怎么变成一次请求 | [行评论送审机制](line-comment-review.md) |
| 手机能不能远程连上来、凭什么判定它被允许 | [远程接入机制](remote-access-mechanism.md) |
| 外部 Agent 怎么驱动本机、本机又怎么把活派出去 | [lx CLI 与 ACP 链路](lx-cli-acp-mechanism.md) |
| 换台机器怎么把模型、智能体和密钥带过去 | [配置迁移机制](profile-package-mechanism.md) |

## 篇目

**主干链路**
- [会话执行主干](session-execution-mechanism.md) — 一次请求从受理到落库到界面渲染的完整路径。
- [工具调用与审批决策](tool-approval-mechanism.md) — 工具调用如何被允许、如何被拦下等人判断、决策后如何续跑。
- [上下文装配与压缩](context-assembly-mechanism.md) — 请求里装了什么、压缩何时发生、压缩后什么被保住。
- [执行受理、停止与恢复](execution-lifecycle-mechanism.md) — 谁有资格开始、怎么停、断线重启后怎么接上。
- [文件改动记录与差异预览](file-change-record-mechanism.md) — 一轮改了什么怎么记、能不能撤回、撤回凭什么敢覆盖。

**推进与协作**
- [目标循环](goal-loop-mechanism.md) — 自动推进的验收、预算与停滞检测。
- [执行清单](checklist-mechanism.md) — 多步任务的进度记录，以及它为什么不是审批。
- [子代理委派与团队协作](subagent-delegation-mechanism.md) — 谁能派活给谁、派出去怎么跟、凭什么算交付。
- [会话分叉、重发与回滚](session-branch-mechanism.md) — 以某一轮为界重开对话的两条路径。

**知识与上下文**
- [记忆维护机制](memory-mechanism.md) — 三层记忆的存放、注入、写入与超限处理。
- [技能与指令注入](skill-mechanism.md) — 行为偏好每轮注入，工作流程按需加载。

**能力集成**
- [MCP 接入与授权](mcp-mechanism.md) — 外部工具服务的连接、命名、授权与失败处理。
- [lx CLI 与 ACP 链路](lx-cli-acp-mechanism.md) — 谁驱动谁、状态放在哪、审批在没有人值守时怎么收尾。

**运行与治理**
- [权限档位与安全边界](security-policy-mechanism.md) — 三档权限、两个执行环境、以及哪些约束其实不存在。
- [用量归因与审计](token-audit-mechanism.md) — 用量怎么拆、凭什么保证「加得起来」。
- [本地数据与存储演进](storage-mechanism.md) — 数据放在哪、为什么会长胖、清理怎么不删错。

**交互形态**
- [侧栏聊天机制](side-chat-mechanism.md) — 主任务旁的旁路对话，继承什么、隔离什么。
- [定时任务机制](scheduled-task-mechanism.md) — 无人值守周期执行，为什么不挂审批。
- [行评论送审机制](line-comment-review.md) — 对代码行区间提意见，怎么变成针对性的请求。
- [远程接入机制](remote-access-mechanism.md) — 手机端凭什么被允许连进来、凭证怎么交付、怎么撤销。
- [配置迁移机制](profile-package-mechanism.md) — 口令加密的配置包怎么带走私有设置、为什么没有服务端也没有找回。

## 随客户端分发的用户面指南

`docs/product/` 放**给用户与模型看**的产品操作口径（配置在哪、字段怎么填、改完怎么生效），
与上表的机制文档分开：机制文档入库不外发，`product/` 下的每篇会经 Tauri 的
`bundle.resources` 复制成客户端内的 `resources/docs/<文件名>`，模型据此在安装版上也能答「怎么配」。

- 不得出现本机绝对路径：这份 md 会原样落到用户机器上。
- 新增一篇要同时改三处：`frontend/src-tauri/tauri.conf.json` 的 `bundle.resources` 加一条映射到 `resources/docs/<文件名>`、
  `ProductDocsPrompt` 的指南清单加一个枚举项、本节登记一行。
- 现有：`product/mcp.md` → `resources/docs/mcp-guide.md`。

## 维护约定

- 机制变了就同步改文档，改文档时优先改结论，不要为了「看起来完整」堆细节。
- 文档与实现冲突时以**实现为准**，并把差异补回文档。
- 这里只放机制说明。运行日志、验证报告、临时脚本、随手笔记一律不进本目录。
- 新增一篇时回到本文件加一行，别让目录变成第二个过期清单。
