---
name: browser-control
description: 内置浏览器（lingxi-browser MCP）的操控规范：ref 语义、增量快照、高频工具签名与 browser_batch 硬约束；要用 browser_* 工具导航、填表、点击、等待或读页面前先读我。
---

# 内置浏览器操控规范

适用于用 `browser_*` 工具在内置浏览器里导航、填表、点击、等待与调试页面。

## 目标

一个浏览器任务默认不超过 **4 个模型轮次**。慢的根因通常是每做一步才 `search_tool` 或回一轮思考，而不是工具本身。

## 高频工具速查（不要逐个分轮 `search_tool`）

下表签名即权威：**直接 `call_mcp_tool` 调用，不要再 `list_mcp_tools` 或 `search_tool` 探测表里已有的工具**；只有要用表外的工具（`browser_console` / `browser_network` / `browser_network_detail` / `browser_screenshot` / `browser_tabs`）时，在首轮一次 `search_tool` 拉齐：

- `mcp_lingxi-browser_browser_navigate`: `{ action?: "goto"|"back"|"forward"|"reload", url?, newTab?: false, waitUntilLoad?: true, returnSnapshot?: true, tabId? }`
- `mcp_lingxi-browser_browser_query`: `{ selector?, limit?: 60, includeDetails?: false, tabId? }`（返回交互元素 `ref`、滚动位置与整页 `textExcerpt`）
- `mcp_lingxi-browser_browser_fill`: `{ ref?, selector?, value, clear?: true, submit?: false, returnSnapshot?: true, dialogAction?: "dismiss"|"accept", tabId? }`
- `mcp_lingxi-browser_browser_click`: `{ ref?, selector?, index?: 0, returnSnapshot?: true, dialogAction?: "dismiss"|"accept", tabId? }`
- `mcp_lingxi-browser_browser_wait`: `{ selector?, text?, stableMs?: 1200, returnText?: true, timeoutMs?: 20000, ms?, tabId? }`（流式/SPA 回答传 `stableMs` 等待文本停止变化并直接带回 `textExcerpt`，上限 `timeoutMs` 30000）
- `mcp_lingxi-browser_browser_batch`: `{ actions: [{ tool: "browser_fill", args: {...} }, ...], defaultDelayMs?: 0, snapshotAtEnd?: true, stopOnError?: true, dialogAction?: "dismiss"|"accept", tabId? }`（内部 `tool` 填短名如 `browser_fill` / `browser_wait`，最多 30 步）
- `mcp_lingxi-browser_browser_evaluate`: `{ expression, world?: "isolated"|"main", dialogAction?: "dismiss"|"accept", tabId? }`

## 硬约束

1. **已知 2 步以上一律用 `browser_batch` 一次发完。** 可嵌套 click / fill / type / press_key / wait / scroll / navigate / query / screenshot / evaluate / console / network / network_detail，最多 30 步；不允许嵌套 `browser_batch` 与 `browser_tabs`。批次结尾自带一次变化快照（`snapshotAtEnd` 默认 true），所以 batch 本身就是观察步骤。
2. **动作结果自带观察，不要再去确认一次。** `browser_click` / `browser_fill` / `browser_scroll` / `browser_batch` 的 `snapshot` 只含自上次快照以来**新增、变化、离场**的元素（`changedOnly: true`）：元素带 ref 与最新状态（`checked` / `expanded` / `value` 等），离场的 ref 在 `removedRefs` 里。直接拿这些 ref 发下一步，不要为确认结果再调 `browser_query`、`browser_wait` 或 `browser_screenshot`。需要抑制时传 `returnSnapshot: false`。
3. **ref 跨 query 稳定。** 同一元素永远同一个号（`e1`、`e2`…），只增不回填；元素离场后旧 ref 报 `REF_STALE`，不会指到别人身上。不要为了「刷新 ref」重查页面。
4. **定位用 `browser_query`，不要用截图找元素。** `browser_query` 返回可见交互元素、滚动位置与整页文本摘要。`browser_screenshot` 只用于看视觉与版式；要按坐标点击时先 `browser_screenshot({viewportWidth: 0})`，坐标按实际预览面板视口算。
5. **输入框一律 `browser_fill`。** 它按 ref / selector 定位、清空后填入并回读 `valueLength`（`submit: true` 连提交一起做）。`browser_type` 只给 canvas / noVNC / 拿不到 DOM 元素的场景；`browser_press_key` 只在真需要非 Enter 按键（Escape、ArrowDown 等）时用。
6. **等待要有条件，流式回答用 `stableMs` + `returnText`。** 提交问题或触发异步渲染后，直接用 `browser_batch([browser_fill(..., submit: true), browser_wait({ stableMs: 1200, timeoutMs: 25000, returnText: true })])` 一步拿到完整正文；不要用 `ms` 盲睡，也不要 `fill` 完回一轮再 `wait`。
7. **读正文避免脆弱的末节点选择器。** 优先使用 `browser_wait(..., returnText: true)` 或 `browser_query` 返回的 `textExcerpt`；确实需要 `browser_evaluate` 时一次收集完整容器或 `document.body.innerText` 尾部，**不要**用 `[class*="..."]` 取 `els[els.length - 1]`（极易误命中引用角标或嵌套子元素）。
8. **日志只在需要全量时读。** 动作结果已带 `newErrors`（已过滤无关第三方连接重置噪声）。`browser_console` / `browser_network` 用于读完整缓冲；`browser_network_detail` 只读 `browser_network` 给过的 id。
9. **iframe / frameset 套壳页面用穿透定位，不用裸 DOM 查询。** 穿透只在 `browser_query`、快照以及 `lx.find` / `lx.findAll` 上生效；裸 `document.querySelectorAll` 只扫顶层文档，在框架页上一条都查不到 —— 找链接与表单元素用 `lx.findAll(selector)`。
10. **一次 `browser_evaluate` 把同一页面的信息打包带回。** 要摸清一个静态表单，就在一次调用里一起取：radio / checkbox 组（取值与文本）、hidden 字段、提交函数名、是否弹 `confirm` / `alert`；禁止对同一个页面连发多轮单点探测。
11. **同构重复任务合并成一条 `browser_batch`。** 30 步上限足够装下 N 条同构页面（每条 2~3 步）；把每条地址直接写进自己的步骤里，不要按条拆批、也不要先跑一批再回来取剩余地址。

## 执行世界与页面弹窗

- **执行世界（`browser_evaluate`）**：默认 `world: "isolated"`（隔离世界，内置 `lx.*` 与稳定 `ref`）；`world: "main"` 用于反射或调用页面主世界挂在 `window` 上的函数与全局变量，主世界不注入 `lx` SDK（无 `lx` 定位与 `ref`），返回体通过 `world` 与 `lxAvailable: false` 如实标明。非法 `world` 取值按 `INVALID_ARGUMENT` 报错。
- **页面弹窗（`confirm` / `alert` / `prompt` / `beforeunload`）**：`browser_click`、`browser_fill`、`browser_evaluate`、`browser_batch` 支持 `dialogAction?: "dismiss" | "accept"`。`browser_batch` 顶层的 `dialogAction` 会补入未显式指定该字段的子步骤，子步骤显式指定的值优先。agent 控制期间未指定或 `"dismiss"` 时宿主自动取消弹窗而不阻塞超时，无需通过覆写 `window.confirm` 绕过；需要放行确认框时显式传 `dialogAction: "accept"`。非 agent 控制期间保留浏览器原生弹窗。调用期间触发的弹窗会随返回体的 `dialogs` 字段带回（每条含 `type` / `message` / `accepted`）。

## 标准流程

1. 打开页面直接 `browser_navigate`（自带加载等待与首屏 `snapshot`），拿到 `ref`。
2. 把接下来已知的 2..N 步写成一条 `browser_batch`（例如 `fill(submit: true)` + `wait(stableMs: 1200, returnText: true)`）。
3. 直接读取返回里的 `textExcerpt` 或 `snapshot.elements` 决策下一步；`removedRefs` 里的 ref 不要再点。
4. 出错先看错误码：`REF_STALE` = 元素离场或页面换了文档，重新 `browser_query` 一次再继续。

## 反例（每一条都是白烧一轮）

- 每走一步才 `search_tool` 查下一个 `browser_*` 工具。
- click / fill → 思考 → wait → 思考 → evaluate，一步一步来。
- 为了看 checkbox 是否勾上再 query 一次（click 的 `snapshot` 里已有 `checked`）。
- 用截图找按钮或链接。
- 填表用「click 聚焦 + `browser_type`」两步，`browser_fill` 一步就够。
- `browser_wait({ms: 6000})` 盲等流式回答，而不用 `stableMs` + `returnText`。
- 读了本技能，还去 `search_tool` 探一遍表里已列出的 `browser_*` 签名。
- 在 frameset / iframe 套壳页面里用 `document.querySelectorAll` 找链接或表单，而不是 `lx.findAll`。
- 对同一个表单连发 3~4 轮 `browser_evaluate`：查 radio → 查 hidden → 扒脚本 → 算分。
- 4 条同构页面拆成 2 批 `browser_batch` 跑。
