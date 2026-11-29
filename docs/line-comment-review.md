# 文件预览行评论送审 Agent

本文件描述 `LingXi` 文件预览面板「对某一行写评论 → 交给指定会话的 agent 评审/解释/修改」这条链路的接口契约、校验口径、投递方式与前端状态机。
所有结论均对应 `src/main/java/com/summit/dp/workflow/`（`api/request/LineReviewRequest`、`api/controller/LineReviewController`、`application/linereview/`）、`frontend/src/components/chat/FilePreviewPanel.vue`、`CodeLineMenu.vue`、`frontend/src/components/common/CodePreview.vue`、`InlineLineCommentEditor.vue`、`frontend/src/utils/codeSelectionRange.ts` 与 `frontend/electron/file-preview.cjs` 的现有实现。

## 一、设计边界（先看这五条不变量）

1. **评论就是要求，不预设意图**。请求里没有 `mode`（REVIEW / EXPLAIN / MODIFY 一律不存在）：「这里该判空」是要评审，「这行为什么这么写」是要解释，「帮我改成 Optional」是要动手。由模型读评论文本自行判断，服务端不替用户分类，也不为三种意图各开一个端点。
2. **代码内容只从磁盘取**。请求只带 `path + [start, end]`，**不带行内容**。界面快照可能已经过期（文件刚被 agent 改过），也可能被伪造；写进 prompt 会让模型读到不存在的代码。
3. **评论对象是一段行区间，不是一行**。「这块删掉」「这几行抽成方法」这类要求天然以块为单位；只给一个行号时模型只看得见一行，于是把「删掉这一块」执行成「删掉这一行」——**参数形状直接决定了它能在什么粒度上思考**。单行评论就是 `start == end`。
4. **一次请求只锚定一个文件**。`path` 在请求顶层，行评论是它的数组；把 `path` 塞进每条评论里只是重复同一个前缀，徒增校验分支。多文件评审 = 多次请求。
5. **不新建执行链**。校验完的评论被渲染成一条普通用户消息，交给既有的 `ChatService#acceptCommand`：排队、停止、暂停、事件流、幂等键、上下文装配、token 审计全部继承，不在旁边另起一条并行通道。
6. **评论草稿不落库**。前端只存在面板内存里（按文件路径分组），面板关闭即丢；发送成功后立刻清掉该文件的草稿。没有草稿表、没有迁移、没有「以为发过了」的幽灵状态。

## 二、接口契约

### 1. 请求

`POST /a/line-review`（JSON body，与 `/a/file-edits/rollback/*` 同形；不用 multipart，因为没有字节）

```json
{
  "sessionId": 1721,
  "path": "docker-compose.yml",
  "comments": [
    { "start": 7, "end": 9, "comment": "这三行整块删掉" },
    { "start": 57, "end": 57, "comment": "为什么不用 ref" }
  ]
}
```

对应 `com.summit.dp.workflow.api.request.LineReviewRequest(Long sessionId, String path, List<LineComment> comments)`，`LineComment(Integer start, Integer end, String comment)`。

- `path`：本机绝对路径，或相对会话工作目录的路径（解析规则见第三节）。
- `start` / `end`：1 起、**两端都含在内**；`end` 省略视为单行（`end = start`）。同一 `[start, end]` 写多条评论时后者覆盖前者——粒度是一段一条。
- 响应：`Result<ChatAcceptanceVO>`，与 `/a/completion/commands` 同形态：**同步受理、异步执行、不建请求级流**。回执只说明「已进该会话的执行队列」，内容走目标会话的事件流与历史接口。

### 2. 落定后的产物（`ValidatedLineReview`）

校验通过后，客户端原文里只剩两样东西：**评论文本**与**服务端读到的区间原文**。

```java
record ValidatedLineReview(long sessionId, String absolutePath, List<ResolvedComment> comments)
record ResolvedComment(int start, int end, List<String> code, String comment)
```

`code` 逐行对齐，行数恒等于 `end - start + 1`：区间在校验阶段已经落定，prompt 渲染不必再判一次。

## 三、前置校验流水线（`LineReviewValidator` + `SourceLineReader`）

校验只有一个入口，全部抛 `ClientException`（会话不存在为 `AccessDeniedException`，与 `RequestPreparer#requireSession` 同口径），顺序不能调换：**先解析目录，再解析文件**，顺序反了会把「没有工作目录」误报成「文件不存在」。

| # | 校验 | 失败文案基调 |
| --- | --- | --- |
| 1 | `sessionId` 非空，且会话存在 | 缺少会话标识 / 会话不存在 |
| 2 | 会话 → `workspaceId` → `WorkspaceVO.workDir` 可解析 | 该会话没有绑定工作目录，无法定位代码 |
| 3 | `path` 非空、无 `\0`、是**文件**不是目录 | 文件路径不合法 / 所选路径不是文件 |
| 4 | `comments` 非空且 ≤ **50** 条 | 至少要有一条行评论 / 一次最多提交 50 条 |
| 5 | `start ≥ 1`、`end ≥ start`、`end ≤ 实际行数`（超界直接拒，不静默夹取） | 起始行必须从 1 开始 / 结束行不能小于起始行 / 第 N 行超出文件范围（共 M 行） |
| 6 | 单条覆盖行数 ≤ **200** | 单条评论最多覆盖 200 行 |
| 7 | `comment` 去空白后非空且 ≤ **2000 codePoint** | 评论内容不能为空 / 单条评论不能超过 2000 个字符 |
| 8 | 渲染后的 prompt 过 `ChatInputRules#check` | 复用 `lingxi.chat.input-max-chars`（默认 200000） |

`end < start` **不做静默交换**：前端只可能在边界算错时送出这种值，纠正它等于替调用方掩盖一个它自己看不见的 bug。`end` 为 `null` 时取 `start`（单行），这是唯一的宽松处理——它是「单行评论」的自然表达，不是容错。

### 路径与编码口径：与 Electron 预览器同源

跑评审批次的代码不在渲染进程，而是后端自己读盘（后端与预览器同机）。两条边必须一字不差，否则会出现「预览能看、评审被拒」：

| 场景 | 规则 | 对应实现 |
| --- | --- | --- |
| 绝对路径 | 整机只读放行，只要求是真实文件 | `SourceLineReader#resolve` ↔ `resolveAbsoluteFile` |
| 相对路径 | 锚定会话工作目录；先按字面判 `../` 越界，再按 `realpath` 判一次（防符号链接/目录联接逃逸） | `resolve` 两段判断 ↔ `resolveContainedFile` |
| 编码 | UTF-8 严格解码，失败回落 GB18030，仍失败即拒 | `decode` ↔ `decodeTextBuffer` |
| 二进制 | 出现除 `\n \r \t` 之外的控制字符即拒 | 同上 |
| 体积 | 单文件 > **5 MB** 拒绝（预览只显示前 3000 行，读整个大日志没有意义） | `MAX_FILE_BYTES` |
| 行尾 | `\r\n` / `\r` 归一成 `\n`；末尾换行不多算一行 | `splitLines` |

## 四、prompt 渲染（`LineReviewPrompt`）

头部是**中性祈使句**，不预设「请评审」——否则「帮我把这段改掉」会被当成只读请求：

```text
请处理下面这些代码行评论：评论就是要求，逐条给出结论。

- [docker-compose.yml:7-9](/D:/Code/LingXi/docker-compose.yml:7) 当前内容：
    7 | - "19530:19530"
    8 | - "9091:9091"
    9 | restart: always
  评论：这三行整块删掉
```

- 链接用产品自己的本地文件链接语法（见 `RenderSyntaxPrompt`），用户点开会打开右侧预览并定位到该行；路径里的空格转 `%20`。链接语法只认单个行号，**落点取区间起始行**，区间信息写在方括号里的文字上。
- 区间**逐行带行号列出**，不只贴一行：模型要能自己数清这段有几行、边界在哪。只贴一行时它只知道一行，「把这块删掉」就只能理解成「删这一行」——这正是加区间参数的起因。单行评论也走同一个块格式，渲染只有一条路径。
- 每行去首尾空白后**截断 200 字符**：压缩过的单行 js 能有几万字符，不截断一条评论就能把 prompt 撑爆。
- **气泡展示由前端折叠成一个评论集**：`frontend/src/utils/userMessageParts.ts` 逐行识别块头（`- [文件:起-止](路径:起始行) 当前内容：`）与「代码行 / 评论」两段，同一条消息里的**多条块合并成一个入口**——药丸按钮「评论于：N 条评论」（`UserLineReviewSet.vue`），点开是卡片 `UserLineReviewCard.vue`：卡内**文件名只出现一次**（换文件才重标），每条评论各给一段代码与评论正文；**只有文件名可点**（走全站文件预览通道定位到该条评论的起始行），代码块是可滚动的只读区，点了不跳转。浮层随消息列表滚动收起，但卡片自身内部滚动不算。改上面的块格式必须同步改这里，格式是跨语言契约；守卫是 `LineReviewPromptTest` 与 `frontend/tests/userMessageParts.test.ts`。

## 五、投递链路

```mermaid
flowchart TD
    A["划选行后右键 / 点行首 + / 点已评论气泡"] --> B["CodePreview + resolveSelectedLineRange 解析区间"]
    B --> C["InlineLineCommentEditor：嵌在区间末行下方（无行号微调输入框）"]
    C --> D["面板内存草稿 Record&lt;path, LineCommentDraft[]&gt;"]
    D --> E["选中目标会话 → 发送 POST /a/line-review"]
    E --> F["LineReviewValidator：会话→工作目录→路径→行号→评论"]
    F -->|拒绝| G["ClientException → 面板红字提示，草稿保留"]
    F -->|通过| H["SourceLineReader 读盘取行真值"]
    H --> I["LineReviewPrompt 渲染用户消息"]
    I --> J["ChatInputRules.check(长度)"]
    J --> K["ChatService#acceptCommand（复用受理链）"]
    K -->|空闲| L["同步受理 → 轮次落库 → 异步执行"]
    K -->|繁忙| M["进待发送队列，按既有调度派发"]
    L --> N["目标会话事件流 + 历史接口呈现结果"]
    M --> N
```

`commandId` 由后端用雪花 ID 生成：这个入口没有「用户手抖点两次」的语义，不需要像输入框那样做前端判重。

## 六、前端交互与状态

| 环节 | 实现 | 关键约束 |
| --- | --- | --- |
| 划选检测与触发 | `CodePreview` 的 `.code-line` + `resolveSelectedLineRange`（右键菜单「评论」/ 行首 hover `+`） | 读取 `window.getSelection()` 解析起止行并做首尾 0 字符边界修正；仅当右键/点击落在选区内时采纳该区间，否则回落单行；行组件不持有草稿状态 |
| 行菜单 | `CodeLineMenu.vue`（Teleport + 实测夹取 + 捕获阶段 outside-close） | `prevent.stop` 吞掉 contextmenu，与全站 `ContextMenu.vue` 互斥；多行选区时第一项显示 `评论 (start-end)` / `修改评论 (start-end)`，「复制该行」与「复制位置」保持单行口径 |
| 内联输入框 | `InlineLineCommentEditor.vue`（嵌在目标区间末行正下方） | 无标题栏与手动起止行输入框；自适应高度文本域，支持 IME 安全 Enter 提交与 Esc 取消（阻止冒泡以免误关面板）；已有评论时左下给出「删除评论」，主按钮为「添加」/「保存」 |
| 草稿 | 面板内 `Record<path, LineCommentDraft[]>` | 切标签不丢；面板关闭即丢；切换标签收起内联框；按起始行升序；**身份是 `start-end` 这段区间**，同段再写就是覆盖 |
| 行标记 | `.code-line.is-commented` 点亮区间内每一行 + 区间起始行渲染气泡图标 + 其余行 hover `+` | 评论不是代码状态，不把整行染成告警色；图标点击抛 `line-comment {start, end}`，面板直接在区间末行下方展开内联框（原评论回填，可改可删）；编辑态行带 `.is-editing` 淡底提示 |
| 送审栏 | 有草稿才出现：条数 + 目标会话下拉 + 发送 | 发送成功清掉该文件草稿并提示目标会话名；失败保留草稿并显示原因 |

两条容易被改回去的细节：

- **图标槽位对每一行都占同样宽度**（`.code-mark`）：只有被评论的行才长出按钮，加/删一条评论时正文不会左右跳一下。图标走 `currentColor`，深浅色不用另配。
- **目标会话下拉必须用 `LxSelect`**，不用原生 `<select>`：原生控件的浮层由系统绘制，配色、圆角、层级全都脱离主题（选出来就是一坨白底蓝条的浏览器菜单）。面板贴着窗口底部，`LxSelect` 会自己往上翻，宽度再由面板 `max-width` 收口。

### 受理之后由谁对齐本地状态

送审请求的 `POST` 只回「受理回执」。面板**不碰会话列表**（它只拿到 id 与名字的投影），受理成功后抛 `lineReviewAccepted(sessionId)`，由宿主的 `useChatView#handleExternalAcceptance` 做三步对齐：

1. 摘掉目标会话的 `isDraft` —— 首条消息受理后后端已清 `draft_key`，本地不摘，侧栏树会继续把它当草稿藏着（表现为「会话要刷新才出现」）；
2. 若确实由草稿转正，重拉一次权威列表 —— 会话名与组内位置都由后端算（首条提问改名 + `update_time` 重排）；
3. 目标就是当前会话时回查一次正文（`reconcileSessionAfterStream`）—— 这条链路没有乐观气泡，不查就只剩「消息进库了，界面上没有」。

这三步与输入区发送共用同一份实现（`applyAcceptedSession`），差别只有「有没有乐观气泡、输入区草稿要不要清」。**别再各写一遍**：凡是有第二条投递路径（行评论、将来的旁路入口），漏掉任何一步就是一类「要刷新才正常」的 bug。

### 提示词不能被折成「粘贴文档」卡片

送审 prompt 是十几行、几百字符的正文，早期版本发出去后会被渲染成一块 `[文档: …]` 占位卡片，用户看不到自己发了什么。根因是渲染层按**长度**猜「这是不是用户粘贴的大文本」（`isLargePastedText` ≥500 字符即折叠），而机器生成的提示词必然超过阈值。

现在判据只剩显式标记：卡片折叠是**输入时刻**的决定（`ChatInputArea#handlePaste` 判定后包成 `[文档: 标题]` 代码栅格），`parseMessageDocuments` 只认这个标记，不再按长度反推。顺带修好同一类问题：用户在输入区点「转为纯文本」把文档摊平后，发出去不会被又折回卡片。

### 候选会话的文件夹边界

送审目标只列**当前文件夹（工作空间）里的会话**，判据复用侧栏分区的 `sessionBelongsToWorkspace`（`frontend/src/composables/sidebar/useSessionGrouping.ts`），不另写一份路径比较：

- 为什么必须筛：后端按**目标会话**的工作目录解析相对路径。A 目录的行评论投到 B 目录的会话，`path` 会被解析成另一个文件，甚至解析失败 —— 这是那种「发出去了、结果答非所问」的错，事后极难发现。
- 工作空间尚未加载出来时候选为空，此时只剩「当前会话」这一个默认目标，发送依然可用（`reviewSessionId` 始终跟 `props.sessionId` 走）。
- 草稿会话（还没发过首条消息）不进候选，唯一例外是当前会话自己 —— 它是默认目标，也是面板正看着的那条对话。

### 跨会话发送的副作用（必须知道）

目标会话默认跟随当前会话，也可在下拉里改投别的会话。此时**本端没有订阅那个会话的事件流**（`useChatSending` 的 `ensureSubscribed` 只管当前会话）：

- 结果不会丢：轮次已落库，切过去后按历史回查对齐（`subscribe` 明确只投递挂上之后的事件）；
- 所以提示语只能写「已发送到「会话名」，切到该会话查看结果」，**不能**暗示当前页面会有实时流；
- 切换聊天会话会重置送审目标（`watch(props.sessionId)`）——留在上一个会话才是最难事后发现的错。

## 七、已知取舍与后续可做的事

- **没有意图分类**：模型对「评审/解释/改代码」的判别靠评论语义，会比显式 `mode` 飘一些。补救方向是让用户在评论里带动词，而不是回头加协议字段。
- **草稿不持久化**：关面板即丢是有意的；若将来要求「关掉再打开还在」，先在 `session_draft` 旁边加一张评论草稿表，别把它塞进现有 draft JSON。
- **一次一个文件**：多文件评审目前是多次发送，各自计入目标会话队列。
- **投到别的会话时列表顺序不跟着变**：目标会话的 `update_time` 变了，但本地列表要等下一次重拉才重排。不为它加「每次投递都重拉列表」是有意的——重拉会用后端快照重建会话对象，正跑着的那条一旦被替换，流式写入就落到旧对象上（本仓库踩过同类坑）。真正的权威顺序在下次进入会话/切工作空间时自然对齐。
- **回归口径**：改动这条链路先跑 `npm run test:file-preview`（`frontend/tests/filePreview.smoke.cjs` 内含「行右键 → 写评论 → 行号标出 + 图标 → 点图标回看评论 → 送审栏与目标会话下拉」断言，并在 `node_modules/.tmp/file-preview-smoke/line-comment.png` 留送审栏截图）、`npx tsx --test tests/pastedDocument.test.ts tests/sessionPromotionRefresh.test.ts` 与 `LineReviewValidatorTest`。
