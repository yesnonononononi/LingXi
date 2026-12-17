---
name: browser-control
description: 内置浏览器（lingxi-browser MCP）的操控规范：ref 语义、增量快照与 browser_batch 的硬约束；要用 browser_* 工具导航、填表、点击或调试页面前先读我。
---

# 内置浏览器操控规范

适用于用 `browser_*` 工具在内置浏览器里导航、填表、点击、调试页面。

## 目标

一个浏览器任务默认不超过 4 个模型轮次。现在的常见做法是 8～12 轮：每点一下回一轮思考，慢的就是这个循环，不是工具本身。

## 硬约束

1. **已知 2 步以上一律用 `browser_batch` 一次发完。** 可嵌套 click / fill / type / press_key / wait / scroll / navigate / query / screenshot / evaluate / console / network / network_detail，最多 30 步；不允许嵌套 `browser_batch` 与 `browser_tabs`。批次结尾自带一次变化快照（`snapshotAtEnd` 默认 true），所以 batch 本身就是观察步骤。
2. **动作结果自带观察，不要再去确认一次。** `browser_click` / `browser_fill` / `browser_scroll` / `browser_batch` 的 `snapshot` 只含自上次快照以来**新增、变化、离场**的元素（`changedOnly: true`）：元素带 ref 与最新状态（`checked` / `expanded` / `value` 等），离场的 ref 在 `removedRefs` 里。直接拿这些 ref 发下一步，不要为确认结果再调 `browser_query`、`browser_wait` 或 `browser_screenshot`。需要抑制时传 `returnSnapshot: false`。
3. **ref 跨 query 稳定。** 同一元素永远同一个号（`e1`、`e2`…），只增不回填；元素离场后旧 ref 报 `REF_STALE`，不会指到别人身上。不要为了「刷新 ref」重查页面。
4. **定位用 `browser_query`，不要用截图找元素。** `browser_query` 返回可见交互元素、滚动位置与整页文本摘要（`limit` 默认 60，`includeDetails` 只在需要 className / 完整选择器路径时开）。`browser_screenshot` 只用于看视觉与版式；要按坐标点击时先 `browser_screenshot({viewportWidth: 0})`，坐标按实际预览面板视口算。
5. **输入框一律 `browser_fill`。** 它按 ref / selector 定位、清空后填入并回读 `valueLength`（`submit: true` 连提交一起做）。`browser_type` 只给 canvas / noVNC / 拿不到 DOM 元素的场景；`browser_press_key` 只在真需要非 Enter 按键（Escape、ArrowDown 等）时用。
6. **等待要有条件。** `browser_wait` 传 `selector` 或 `text`，不要用 `ms` 盲睡；`navigate` / `click` / `fill` 已经等过加载与导航，只有页面在动作之后还会异步更新时才 wait。
7. **日志只在需要全量时读。** 动作结果已带 `newErrors`（新增控制台错误与失败请求）。`browser_console` / `browser_network` 用于读完整缓冲；`browser_network_detail` 只读 `browser_network` 给过的 id。
8. **`browser_evaluate` 一次收集全部字段。** 需要的样式、DOM、store 写进一条表达式一起取回，不要链式多次求值。

## 标准流程

1. `browser_query` 一次，拿到 ref、滚动位置与页面结构。
2. 把接下来已知的 2..N 步写成一条 `browser_batch`（表单场景用 `browser_fill` 的 `submit: true` 收尾）。
3. 读返回里的 `snapshot.elements`：非空就把这些 ref 直接用于下一步；`removedRefs` 里的 ref 不要再点。
4. 出错先看错误码：`REF_STALE` = 元素离场或页面换了文档，重新 `browser_query` 一次再继续。

## 反例（每一条都是白烧一轮）

- click → 思考 → query → click，一步一步来。
- 为了看 checkbox 是否勾上再 query 一次（click 的 `snapshot` 里已有 `checked`）。
- 用截图找按钮或链接。
- 填表用「click 聚焦 + `browser_type`」两步，`browser_fill` 一步就够。
- `browser_wait({ms: 2000})` 盲等；页面不给条件时直接读上次的 `snapshot` 判断。
