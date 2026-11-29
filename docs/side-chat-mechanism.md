# 侧栏聊天（Side Chat）机制

本文件描述 `LingXi` 侧栏聊天的会话模型、上下文继承判据、四条隔离边界、可见性与删除级联，以及前端面板的作用域划分。
所有结论均对应 `src/main/resources/db/h2/V42__side_session.sql`、`src/main/java/com/summit/dp/session/`、`frontend/src/views/chat/useSideChat.ts` 与 `frontend/src/components/chat/SideChatPanel.vue` 的现有实现。

## 一、设计边界（先看这五条不变量）

1. **`root_session_id` 恒为 0**。侧栏要能并行执行，就必须自带独立根的执行资格（`RootAdmission` 以 sessionId 为键，主会话与侧栏互不阻塞）。填成来源会话 id 会被 `Session#isSubSession()` 认成子代理会话，进而进入根视图槽位、唤醒链与 `MAX_AUTO_ROUNDS` —— 那就不再是「旁路对话」，而是「来源会话的又一个子代理」。
2. **会话种类复用 `session.source`（扩 `SIDE`），不新增 `kind` 列**。「不混进主列表」与定时任务审计会话是同一类判据（创建来源决定可见性），一个谓词两处受益。
3. **`side_source_session_id` 只写一次，语义是「依附」而非「平等副本」**。所以它不复用 `branch_source_session_id`：分叉会话删原会话后仍在，侧栏会话必须跟着来源走。两者生命周期不同，不能共用一列。
4. **上下文继承按 tool_call 配对完备性判，不按轮次边界猜**。轮次是展示概念，消息列表里没有可靠标记；判据只看事实：AI 声明的每个调用是否都有结果。齐全就整份原样用，残缺就从残缺那条 AI 消息起整段丢弃。
5. **不打断 = 执行与上下文隔离，不是副作用隔离**。侧栏继承来源的工作区与全局权限档位，改文件、跑命令落在同一份工作目录上 —— 面板必须常驻「共享工作区」提示，不能让人误以为这是个安全沙箱。

## 二、数据模型（V42）

```sql
ALTER TABLE session ADD COLUMN IF NOT EXISTS side_source_session_id BIGINT NULL;
CREATE INDEX IF NOT EXISTS idx_session_side_source ON session (side_source_session_id);
CREATE INDEX IF NOT EXISTS idx_session_root_source ON session (root_session_id, source);
```

| 列 | 侧栏会话取值 | 说明 |
| --- | --- | --- |
| `source` | `SIDE` | 与 `USER` / `SCHEDULED` 并列；未知值 `SessionSource#from` 回落 `USER`（兼容历史行） |
| `side_source_session_id` | 来源会话 id（根或子） | 删除级联与「找回入口」的唯一索引键 |
| `root_session_id` | `0` | 不变量 1 |
| `workspace_id` / `agent_id` / `team_id` | 复制来源 | 身份继承，执行归属独立 |
| `name` | `SessionNameRules#toSideName` → 来源名 + ` · 旁路` | `name_auto = false`：不参与首条消息改名 |

- **截断顺序不能反**：先按 code point 截主体到 `maxLength - 后缀长度`，再拼后缀。反过来先拼后截会切出半截后缀。
- **索引取舍**：`idx_session_root_source(root_session_id, source)` 服务列表分页与计数（侧栏与主会话共用 `0` 这个桶，只能按 `source` 筛掉）；`idx_root_session_id` 保留给会话树查询（`id = ? OR root_session_id = ?`）；不给 `source` 单列建索引 —— `0` 桶里 `USER` 占绝对多数，单列选择性极差。

## 三、创建链路

```mermaid
flowchart TD
    A["POST /session/side?sourceSessionId="] --> B{"来源会话存在?"}
    B -->|否| E1["AccessDeniedException（403）"]
    B -->|是| C{"来源是 SIDE?"}
    C -->|是| E2["ClientException：侧栏会话不支持再开侧栏（限一层）"]
    C -->|否| D["取上下文：活跃快照优先，回落已提交 session_context"]
    D --> F["ToolCallPairing.trimmedToPairing"]
    F -->|为空| G["不写上下文：侧栏从零上下文起步"]
    F -->|非空| H["modelContextService.replace(sideSessionId, usable)"]
    G --> I["落 side 会话行"]
    H --> I
    I -->|失败| X["清掉刚写的上下文后抛出"]
    I -->|成功| J["返回 SideChatVO{session, inheritRound}"]
```

接口：`POST /session/side?sourceSessionId=` → `Result<SideChatVO>`；`GET /session/side?sourceSessionId=` → 该来源名下全部侧栏会话（最新在前）。与 `SessionController` 共用 `/session` 前缀：侧栏会话本来就是正式会话，后续轮次、历史、导出、删除全部走既有会话接口，这里只补「怎么建出来」和「怎么找回来」两个动作。

三条硬约束：

- **顺序不可反**：上下文先写、会话行后落。反过来中途失败会留下一条「主列表看不见、用户又删不掉」的幽灵会话；现在失败只需清掉无读者的上下文。
- **不加事务**：上下文写入含正文落盘（预写 + 原子改名），塞进事务会让写锁等磁盘。两次写入之间的失败窗口由上面的顺序消化，不需要分布式补偿。
- **活跃快照优先**：来源会话正在跑时 `session_context` 还停在上一轮，只能读 `ActiveLoopContextRegistry` 的内存快照；未运行 / 已挂起 / 已收尾才回落已提交上下文。`inheritRound` 只在活跃快照时非空 —— 已提交上下文没有「第几轮」可言。

## 四、上下文继承判据（`ToolCallPairing`）

| 情形 | 判据结果 | 处理 |
| --- | --- | --- |
| 每个 AI 的 `tool_calls` 都有对应 TOOL 结果 | 齐全（`firstUnpairedAiIndex = -1`） | 整份**原样**使用（返回同一份引用，不复制） |
| 某条 AI 的调用缺结果（典型：来源会话正挂在等审批） | 残缺，返回该 AI 的下标 | 从这条 AI 起**整段丢弃**（前缀必然齐全，只修剪一次，不循环试探） |
| 上一条 AI 的调用还没配齐又来了新 AI | 残缺点在**上一条** | 同上 |
| 孤儿 TOOL（找不到对应调用） | 不计入判据 | 保留不动 —— 删掉反而改变上下文语义 |

丢弃后可能为空：此时**不写上下文**，侧栏从零上下文起步，而不是拒绝对话（`C1`：子会话开侧栏、上下文为空则以空启动，禁止回退父会话上下文）。

丢弃的那条 AI 消息只读不回写 —— 来源会话的上下文一个字都不改。

## 五、四条隔离与一条边界

| 维度 | 隔离方式 | 落点 |
| --- | --- | --- |
| 执行 | `root_session_id = 0`，自有根的单飞资格与取消槽位 | `RootAdmission#check(sessionId)` |
| 上下文 | 只读来源快照；后续写入全在自己名下 | `ModelContextService` 按 sessionId 存 |
| 关系 | 不是子会话（`isSubSession()` 判 `rootSessionId != 0`），不进根视图槽位 / 唤醒链 / 自动轮次上限 | `Session#isSubSession` |
| 事件 | `SseEventPublisher` 按 rootSessionId 分桶，侧栏自有桶 | 前端 `SessionEventStream` 按根建连（同 root 只允许一条连接） |
| **边界（不隔离）** | 工作区与全局权限档位 | 面板常驻「共享工作区」提示 |

## 六、侧栏身份注入（`SideChatScopeInterceptor`）

继承来的上下文在模型眼里就是「一段做到一半的任务」。没人告诉它这是背景资料，它会顺着往下干：继续主会话未完成的步骤、改同一批文件、更新主会话的清单与目标 —— 那正是「并行抢主会话任务」的现场。所以侧栏执行时每轮都要有一段身份说明：

> 你在「侧栏聊天」中运行：这是用户从主会话开出的旁路会话，与主会话并行存在。
> 继承来的上下文只是背景资料，不代表你接手了其中的工作…
> 只回答用户在本面板提出的问题；需要引用主会话内容时，按只读资料使用。

四条实现约束，改的时候别动：

| 约束 | 理由 |
| --- | --- |
| 钩子是 `onBeforeModelInvoke`、`order = -800` | 早于本轮预算检查与请求构造，且排在最前，当轮就能被模型看到；放到收尾阶段第一轮直接漏掉 |
| **每轮**都检查上下文里有没有这段正文 | 上下文压缩与剪枝会按摘要重建整份上下文，注入过也会消失；已存在则零 IO 返回 |
| 以**用户消息**追加并打 `pendingCompaction` 标记 | 部分厂商接口不接受中途的 system 消息（直接报错）；改写首条系统消息会让提示前缀缓存整段失效。标记让框架认成「合成发言」而非真实用户请求，后续压缩可正常回收 |
| 判据是 `session.source == SIDE` | 其它会话零影响；工具调用型助手消息 `text()` 为 `null`，必须按「不含该正文」处理 |

守卫：`SideChatScopeInterceptorTest`。

## 七、可见性、找回与删除级联

### 1. 列表口径：后端与前端必须同源

| 位置 | 判据 |
| --- | --- |
| 后端分页/计数 | `SessionMapper.HIDDEN_SOURCES = 'SCHEDULED', 'SIDE'`（`selectRootPage` 与 `countRoot` 共用） |
| 前端分组 | `utils/sessionVisibility.ts#isMainListSession`（排 draft、`SCHEDULED`、`SIDE`） |

改一处必须同步另一处，否则「后端分页少一行 / 前端多一行」会同时出现。侧栏面板自身不走 `useApplicationSessionState` 的全量灌入，只用 `fetchSessionDetail(id)` 取当前那一条。

### 2. 找回入口

侧栏不进主列表，重启后只能靠 `GET /session/side` 把来源会话名下的侧栏列出来（面板头部的切换器就是它）。同源允许多条侧栏会话（每次「新侧栏」＝一条新会话行），防连点靠前端请求单飞（`creating` 标志）。

### 3. 删除级联（最容易漏的一环）

会话树解析是 `id = root OR root_session_id = root`，**不含** `root_session_id = 0` 的侧栏会话 —— 只按这个口径删，删根会留下一堆孤儿侧栏。所以：

```text
SessionRepositoryImpl#resolveTreeIds(根)
  ∪ SELECT id FROM session WHERE side_source_session_id IN (树内全部 id)
  → SessionAggregateService#deleteById
  → deleteNodesLeafFirst（逆 id 序，每会话一个 REQUIRES_NEW 短事务）
  → SessionDataPurger#purge
  → 会话树删除事件
```

注意是**整个 id 集合**反查，不是只查根：来源可能是树里的某个子会话，按单值查会漏。守卫用例 `SideChatSessionTreeH2Test`（真 H2）：删根 1 → 清 `{1,2,3,4}`；直接删侧栏 3 → 只清 `{3}`。

## 八、前端实现

### 1. 面板级作用域（每面板一份完整引擎）

`useSideChat` 是面板级组合式，不复用 `useChatView` —— 那是一整页的编排层（会话列表、工作空间、设置、子会话抽屉），复用它会把全量列表与主视图单根流一起拖进来。

三个「各建一份」的理由：

- **事件流**：`SessionEventStream` 是「根会话 id → 连接」管理器，侧栏是独立根（键＝自身 id，`ensureSubscribed` 以它为连接键，READY 等待上限 5 s 与主会话同口径）。
- **路由器**：`StreamSessionRouter` 只绑一条根会话，共用会让两个面板抢同一个 reducer；`reconnect()` 也会连带重连别人的连接。
- **历史**：`localSessions` **只放当前那一条**即满足 `useChatHistory` 的入参契约 ⇒ 分页、终态回查、轮次视图 upsert 与主视图是同一份实现，不用抄第二遍。

### 2. 关键交互

| 动作 | 语义 |
| --- | --- |
| 打开 | `open()` 先 `GET /session/side` 找回**最新一条**，没有才创建；同源再点入口＝收起面板 |
| 新建 | `startNewSession()` 每次都建一条新会话行并切过去 |
| 切换 | `switchTo(id)`，切换器用全站唯一下拉外壳 `LxSelect` |
| 删除 | 先按 `runStatus` 挡执行中（后端也拒），确认后走整树删除；删完切最新一条，一条不剩就留空态 + 「新建」CTA，**不自动新建** |
| 草稿 | 接 `useChatDraft`，四个时机（切会话前 / 失焦 / 关窗 / 受理后清空）与主视图同实现 |
| 发送 | 复用 `useChatSending`：受理补偿、停止全同一套；差别只是入队时不保留乐观气泡（侧栏不渲染待发送队列） |
| 卡片决策 | `provide(DECIDE_TOOL_CALL_KEY / ANSWER_CHOICES_KEY)`，审批与多选卡在面板内可决策 |

### 3. 三个已踩过的细节

1. **`ChatMessageList` 不能传 `dockPendingInteractionCards`**：卡片会被停靠过滤，而侧栏没有 `PendingInteractionDock`，审批卡会凭空消失。
2. **`LxSelect` 触发器是 `w-full`**：放进 flex 行必须套 `min-w-0 flex-1`，否则塌成内容宽。
3. **面板宽度**存 `lingxi-side-chat-width`（`useSidePanelWidthGuard` 夹取），与文件预览面板同一套拖宽交互。

### 4. 入口

- 输入栏快捷指令 `/side-chat`：来源＝当前根会话。闸门在 `ChatInputArea` 的命令项（`hasActiveSession === false` 时提示「先建会话」，连事件都不发）；面板开合归 `ChatView#openSideChat`（同源再点＝收起）。顶栏原本的「侧栏对话」按钮已移除。
- 子代理面板头部：来源＝正在查看的子会话（子会话同样支持开侧栏，覆盖 `C1`）。
- 侧栏会话自身**不提供**再开侧栏的入口（限一层）。

## 九、已知取舍与不做项

- **不做进度简报**：模型据继承快照回答，答不出就是答不出，不额外注入「主会话正在进行第几步」。
- **空上下文提示只给静态说明**，不按 `contextTokenCount` 猜 —— 那是累计采集值，继承上下文尚未跑过时为 `null`。
- **不做**：`onLoopEnd` 落快照、复用分叉复制链路、新增 `kind` 列、侧栏嵌套、参与置顶与主列表。
- **「侧栏转正式会话」**保留为可选功能：清 `side_source_session_id` + `source = USER` 即可，无须预留列。
- **已知无害瑕疵**：删除当前会话时草稿 watcher 仍会朝已删会话 PUT 一次（404 告警，不影响数据）。
- **回归口径**：`ToolCallPairingTest`（配对判据）、`SideChatServiceTest`（创建与限一层）、`SideChatSessionTreeH2Test`（真 H2，删除级联）、`SideChatScopeInterceptorTest`（身份注入），前端面板改动跑 `vue-tsc -b` 并手点一遍「开 → 发一条 → 切会话 → 删」。
