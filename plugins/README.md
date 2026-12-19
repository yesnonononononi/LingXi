# 插件编写指南（前端）

本文是**前端插件**的作者文档，也是全仓唯一的插件指南：怎么把一份插件写成宿主能加载、样式不外溢、能被门禁守住的样子。
放在 `plugins/` 下而不是 `docs/` 下，是因为它随插件源码一起走版本、并与 `plugins/_template/` 就近，
插件机制改动时能一并同步；打包时它还会被复制成客户端内的 `docs/plugins-guide.md` 分发给用户。

四条读前须知：

- **不支持后端插件**：`manifest.backend` 只要不是 `null`，安装期直接抛「本版本暂不支持后端插件」。插件的一切能力都在渲染进程与 node 运行时里。
- **最小骨架**：`plugins/_template/`（`manifest.json` + `src/index.ts` + `css-modules.d.ts` + `*.module.css`），先抄它，再回来看本文。
- **先确认你手里有没有宿主源码**：仓库内能构建、过 C-1…C-8 门禁、跑插件单测；只有安装包时只能手写单文件
  （§1 兼容路线），没有产物门禁。两种环境的边界与替代做法在 §14.1，别把仓库内的命令当成这里的承诺。
- **先判断可行性再写代码**：能挂哪儿看 §6，能监听什么看 §7，能做什么动效看 §10。本文顺序是「上手 → 扩展面 → 发布」，不是阅读顺序。

一句话结论：

> **新插件走「随包编译」（`plugins/<id>/src/index.ts` + `*.module.css` + `dist/`）。**
> 手写单文件（`index.js` 直接写）仍能加载，但样式隔离只能靠运行时严格模式，能力更弱，留给存量。

---

## 1. 两条路

| | 随包编译（推荐） | 手写单文件（兼容） |
| --- | --- | --- |
| 入口 | `manifest.frontend.main = "dist/index.js"` | `manifest.frontend.main = "index.js"` |
| 样式 | `manifest.frontend.styles = "dist/index.css"`，宿主注入并回收 | 自己在 `activate` 里 `ctx.styles.add(css, {scoped: true})` |
| 类名 | 构建期 CSS Modules 哈希（`lx-panel-tabActive-a1b2c`） | 自己起名，必须挂在 `[data-slot]` / `[data-lx-region]` 锚点下 |
| 资源 | `import url from '../assets/x.svg?inline'`，构建期内联成 data URL | `ctx.resolveAsset('assets/x.svg')` 运行时取 data URL |
| 门禁 | `npm run plugins:build:check`（C-1…C-8，仅源码仓库内可用，见 §14.1） | 只有运行时严格模式校验 |
| 适用 | 一切新插件 | 存量、或单条几十行的极小插件 |

两条路共用同一套宿主加载机制：入口源码被读成字符串 → Blob URL → `import()`（失败回落 `data:` URL）。
所以**产物必须是单文件 ESM、没有外部 import**，Vue 只能取 `globalThis.LingXi.vue`。

---

## 2. 目录与 manifest

```
plugins/<id>/
  manifest.json          id 必须等于安装目录名
  src/
    index.ts             入口（导出 apply 或 activate，或 default）
    *.module.css         CSS Modules
    css-modules.d.ts     *.module.css / *?inline 的类型声明
  dist/                  index.js + index.css（不要手改，会被下次构建覆盖）
  assets/                需要运行时按需加载的资源（走 ctx.resolveAsset）
  runtime/               可选：插件自己的 node 入口（见 §12 / §13）
  deps/                  可选：插件自带的 node 依赖（见 §13，随 zip 分发）
```

`manifest.json` 关键字段：

```json
{
  "schemaVersion": 3,
  "id": "my-plugin",
  "name": "我的插件",
  "version": "1.0.0",
  "frontend": { "main": "dist/index.js", "styles": "dist/index.css" },
  "contributes": {}
}
```

- `id` 必须匹配 `^[a-z0-9](?:[a-z0-9.-]{0,61}[a-z0-9])?$`，且**等于目录名**，否则安装后不会出现在列表里。
- `frontend.styles` 可以省略（没有样式时）。声明了就必须是 `dist/index.css`。
- `contributes` 里的声明式贡献（`themes` / `canvasImage` / `commands` / `keybindings`）与运行时 `ctx.*` 二选一，别两边重复注册。
  设置页 Tab **不在** `contributes` 里，只能走运行时的 `ctx.registerSettingsTab`。
- `runtime.node`（可选）：插件自己的 node 入口，相对插件目录。声明了宿主才会在 `utilityProcess` 里起进程
  （见 §12），并且**必须在 `permissions` 里声明 `native`**，否则安装后调 `ctx.runtime.*` 一律报错。
- `dependencies`（可选）：插件自带的运行时依赖，实际文件要装在 `deps/node_modules/` 下，宿主只校验声明与版本，
  不替你装；配合 `frontend.module = "package"` 使用（单文件形态声明依赖会被判非法）。**原生模块（node-pty 这类）只能走这条路**。
- **纯 JS 依赖反过来别塞进宿主 `dependencies`**：插件在源码里 `import 'moveable'` 时，构建期从宿主 `node_modules`
  取源码并内联进单文件产物，所以这类依赖写进插件自己的 `package.json` 的 `devDependencies`，宿主只需在
  `devDependencies` 里装一份供构建解析 —— 写进宿主 `dependencies` 会被 electron-builder 打进安装包，
  等于给用户多送一份已经内联过的包。
- `permissions`：`native` 是**硬门槛**（含原生模块或 node 运行时的插件必须声明，安装时要用户确认）；
  `storage` / `slots` / `settings` 只是给安装对话框看的声明，不产生额外放行。表外的名字直接判非法。
- `builtin`（可选，默认 `false`）：声明为随应用分发的内置插件。只有它决定设置页是否把插件放进
  「内置插件」Tab，也决定 `plugins:pack` 是否把它打进 `plugins-dist/`。**仓库里 `plugins/` 下的目录
  不等于内置**：本地实验用的插件不声明它就只在开发态可见，不进发布包，也不能卸载。

### 2.1 字段全表

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `schemaVersion` | ✅ | 只接受 `3`（显式 `allowV2` 时才兼容 2，别用） |
| `id` | ✅ | 见上方正则；**必须等于安装目录名** |
| `name` | ✅ | 设置页显示名 |
| `version` | ✅ | 语义化版本字符串，参与覆盖安装判定 |
| `description` | — | 设置页插件列表直接显示。**含 node 运行时或原生依赖的插件应在这里写清「以你的用户权限执行」**（见 §12） |
| `author` / `publisher` | — | 列表里的归属信息，也参与搜索命中 |
| `frontend.main` | — | 入口，相对插件目录；省略等于纯声明式插件（只有主题/命令也能用） |
| `frontend.styles` | — | 只能是 `dist/index.css`；省略时不注入样式表 |
| `frontend.module` | — | 设 `"package"` 才能保留相对 `import` 与 `deps`（见 §11） |
| `runtime.node` | — | node 入口（相对路径），必须同时声明 `permissions: ["native"]` |
| `dependencies` | — | 运行时依赖声明，文件必须真实存在 `deps/node_modules/`，宿主只校验不安装 |
| `permissions` | — | 见下 |
| `contributes` | — | 七个合法键：`themes` / `settings.section` / `commands` / `canvasImage` / `keybindings` / `windows` / `tray`，表外键判非法 |
| `builtin` | — | 随包分发身份（默认 `false`） |
| `engine.electron` | — | Electron 版本要求字符串，当前仅解析不使用；**别指望它拦住跨版本 API** |

### 2.2 权限矩阵

`permissions` 只在安装时给用户看、并决定受控能力是否装配，**不是沙箱**：

| 值 | 实际效果 |
| --- | --- |
| `native` | **硬门槛**：含原生模块或 node 运行时的插件必须声明，否则 `ctx.runtime.*` 全报错。安装时强确认 |
| `window` | 装配 `ctx.windows`（主窗口侧访问自己的悬浮窗口池）。未声明时该字段为 `undefined` |
| `mcp` | 装配 `ctx.mcp`（向 Agent 注册工具，模型会真的调用它）。未声明时该字段为 `undefined`。安装时强确认 |
| `storage` / `slots` / `settings` | 纯声明，不产生任何放行或拦截 |

渲染进程里的插件代码与宿主同源执行：**没声明的能力不等于拿不到**（比如直接 `document.body.appendChild`）。真正的边界是「宿主有没有开这个 API」，不是这张表。所以安装对话框的确认文案要照实写，别把声明当成承诺。


---

## 3. 样式规则

> 先说清一件事：本节的约束是**构建期契约**。运行时 `ctx.styles.add(css)` 不传 `scoped: true` 时，
> 裸类名、`!important`、`--lx-*` 声明统统放行 —— 门禁拦的是 `dist/` 产物，不是你的代码在跑起来之后干了什么。
> 手写单文件插件、或者跑起来才注入的样式，靠的是自觉。

### 3.1 随包编译

```ts
import panelStyles from './panel.module.css';

h('div', {class: panelStyles.card}, ...)   // 运行时拿到哈希类名
```

- 文件必须叫 `*.module.css`，**裸类名等于没隔离**。
- 构建期把 `[name]-[local]-[hash:base64:5]` 拼成 `lx-<module>-<local>-<hash>`。
- 配置值（圆角、透明度、调色板…）**进不了 CSS Modules**，标准做法是「结构在 CSS、数值在 TS」：
  在组件根元素上挂自定义属性，CSS 里 `var()` 消费。

```ts
const style = {'--mp-radius': `${cfg.radiusPx}px`};
h('div', {class: panelStyles.panel, style}, ...)
```

```css
.card { border-radius: var(--mp-radius); background: var(--lx-surface); }
```

### 3.2 自定义变量前缀约定

- 插件自有变量统一 `--<插件缩写>-*`（例：液态玻璃 `--lg-*`、Claude Code `--cc-*`、壁纸 `--we-*`）。
- **禁止声明 `--lx-*`**：那是宿主主题令牌的命名空间，令牌真源在主题服务。消费 `var(--lx-*)` 是允许且被鼓励的
  —— 明暗两态由令牌自己翻，插件不要写 `html.dark` 分支。
- 插件 CSS 里出现 `html.dark` 会被产物门禁 C-3 判成裸类名 `.dark` 而变红。

### 3.3 手写单文件

```js
export function apply(ctx) {
  const dispose = ctx.styles.add(`.my-card { … }`, {key: 'main', scoped: true});
  return () => dispose();
}
```

`scoped: true` 会让每条规则的选择器必须包含 `[data-lx-region]` 或 `[data-slot]` 锚点，否则**抛错且不落节点**。
校验递归进 `@media/@supports/@layer/@container`；`@keyframes` 这类无选择器块跳过。

### 3.4 资源

- 随包编译：`import bubbleUrl from '../assets/bubble.svg?inline'`，构建期转 data URL 写进变量或 `src`。
  CSS 里**不能**出现相对 `url()`（CSS 从 data URL 加载，没有基准路径，必裂图）。
- 手写单文件 / 大文件按需加载（如 WebGL 引擎脚本）：`await ctx.resolveAsset('assets/engine.js')`。

### 3.5 改完源码必须重新构建

`dist/` 不参与源码哈希，产物首行有 `/* #bundle-source-hash: … */`。改了 `src/` 没 rebuild，门禁 C-7 直接红。
**插件单测也依赖最新 `dist/`**，跑测试前先 `npm run plugins:build:check`。

---

## 4. 产物契约（C-1…C-8）

`npm run plugins:check` 逐条校验，读的是 `dist/` 产物而不是源码：

| 编号 | 约束 | 为什么 |
| --- | --- | --- |
| C-1 | 产物目录恰好是 `{index.js}` 或 `{index.js, index.css}`，且无 `import`/`import()`/`require()`/`export…from` | 宿主用 Blob/data URL 执行，外部引用解析不到 |
| C-2 | JS ≤ 5MB、CSS ≤ 1MB | 与 `plugins-manager.cjs` 的读取上限一致 |
| C-3 | CSS 只许 `lx-…-<hash>` 形态类名 | 裸类名说明 CSS Modules 没生效，会污染宿主 |
| C-4 | CSS 不得**声明** `--lx-*` | 令牌真源归宿主；消费 `var(--lx-*)` 允许 |
| C-5 | CSS 不得出现 `!important` | 禁止用层叠战争改宿主外观，改用槽位 |
| C-6 | `url()` 只许 `data:` 或 `#fragment` | data URL 承载下相对路径必裂 |
| C-7 | 产物首行源哈希 == `src/` 内容哈希 | 防「改了源码忘了 build」 |
| C-8 | 插件构建期依赖（源码里 `import` 的纯 JS 包）不得同时出现在宿主 `dependencies` | 那类包已内联进产物，再进宿主 `dependencies` 会被 electron-builder 打进安装包，等于给用户多送一份重复的代码 |

门禁**只读 `dist/`**，不读运行时行为：`ctx.styles.add(css)` 不带 `scoped: true` 时 `!important`、
裸类名、全局选择器全部放行（§3.3）。也就是说「不外溢」靠的是构建期契约 + 自觉，不是沙箱。

构建配置**只**在 `frontend/scripts/plugin-build.mjs`（Vite build API，配置内联）。
插件目录刻意没有 `vite.config.ts`、没有 `node_modules`、没有 `package.json`：配置就是产物契约，
散到每个插件里迟早被改坏，而改配置的人看不见门禁红。

---

## 5. 运行时能力速查

`activate(ctx)` / `apply(ctx)` 拿到的 `ctx`。**这是全表**（真源 `frontend/src/plugins/types.ts` 的 `PluginContext`）；
「门槛」列的 `权限`/`受信` 意思见 §2.2 与下方说明，第三列空 = 任何插件都能用。

| 能力 | 用途 | 门槛 |
| --- | --- | --- |
| `ctx.slots.contribute(name, item)` | 往槽位挂组件（五种 kind 的 item 形态不同，见 §6） | |
| `ctx.slots.inject(name, apply)` | 只跑副作用、不挂组件的槽位注入，返回 dispose | |
| `ctx.styles.add(css, {key, scoped})` | 手写插件的样式注入入口（`scoped` 行为见 §3.3） | |
| `ctx.events.on(event, listener, {prepend?})` | 订阅宿主事件（六个事件见 §7） | |
| `ctx.commands.register(cmd)` | 注册输入区 `/` 快捷指令 | |
| `ctx.registerCommand(cmd)` | 同上，老签名（返回 dispose，新代码统一用 `ctx.commands.register`） | |
| `ctx.registerSlot(domain, overrides, priority?)` | 六个 legacy 域的整体覆盖（`background` / `chatInput` / `chatMessage` / `interactionCard` / `sidebar` / `taskProgress`） | |
| `ctx.registerProcessRenderer({id, match, component, priority?})` | 过程区自定义渲染器，抢在宿主内置渲染链之前 | |
| `ctx.registerSettingsTab({id, title, component, iconPath?, order?})` | 设置页加自己的 Tab（**设置页不走槽位**，这是唯一入口） | |
| `ctx.registerInputKeydown(handler)` | 输入框内按键钩子，返回 `true` 表示已消费 | |
| `ctx.onBeforeSend(ctx)` | 发送前拦截，可 `setText` 或 `cancel()` | |
| `ctx.registerShortcut({id, label, keys, scope?, system?, run})` | 可改键的快捷键动作，进宿主动作注册表、参与冲突检测 | |
| `ctx.registerGlobalShortcut(handler)` | 原始按键事件钩子（分发器未命中动作时才调）；**别用它做可改键的快捷键** | |
| `ctx.onTurnFinished(handler)` | 一轮结束回调（`{sessionId}`） | |
| `ctx.onSessionChange(handler)` | 会话切换回调（`{sessionId, previousSessionId}`） | |
| `ctx.theme.register(def)` | 运行时注册主题（与 `contributes.themes` 二选一，见 §9） | |
| `ctx.theme.overrideTokens(tokens, layerKey?)` | 覆盖语义令牌，**必须明暗成对给** | |
| `ctx.theme.getSnapshot()` / `subscribe(fn)` | 读主题快照（`scheme` / `activeThemeId` / `overrides`）并跟随切换 | |
| `ctx.theme.selectTheme(id \| null)` | 替用户切主题（慎用，属于抢占用户选择） | |
| `ctx.theme.getTokensCss()` | 令牌表 CSS 原文（与宿主 `theme/tokens.css` 同字节），要整体注入产物时用 | |
| `ctx.storage.get/set/remove` | 插件私有配置（落 `plugin-data`，按插件 id 隔离） | |
| `ctx.previewTabs.open/update/close/closeAll` | 在右侧预览面板开自己的标签页（见 §11.2） | |
| `ctx.windows.open/get/list/close` | 访问**自己**的悬浮窗口池 | 权限 `window` |
| `ctx.system.prefersReducedMotion()` | 用户是否要求减少动效（做动画必须尊重，见 §10） | |
| `globalThis.LingXi.vue` | 唯一的 Vue 来源（`defineComponent` / `h` / `ref` / `computed` / `watch`） | |
| `globalThis.LingXi.components` | 宿主通用组件只读白名单（`LxSelect` / `LxInput`） | |
| `globalThis.LingXi.i18n.t` | 复用宿主字典（搬运功能时只许用稳定 key） | |
| `globalThis.LingXi.hostFs` | 受控本地文件能力（需目录授权 grant） | |
| `globalThis.LingXi.hostApiVersion` | 宿主兼容版本号，当前 `'3'`。**目前只是暴露，没有任何校验消费**：别指望它帮你挡不兼容 | |
| `ctx.resolveAsset(rel)` | 取包内资源 data URL（内置插件没有目录，调用即报错） | |
| `ctx.runtime.start/stop/request/on/onExit/status` | 插件自己的 node 进程（`utilityProcess`，**本机用户权限，不是沙箱**），见 §12 | 权限 `native` |
| `ctx.workspace.writeDesignDocument` / `watchFile` | 工作区落盘（白名单：仅 `.lingxi/design/*.html`）与文件监听 | 受信 |
| `ctx.designCanvas.onRequest` / `respond` | 应答主进程 `design_get_state` / `design_resolve_comment` | 受信 |
| `ctx.mcp.publish(tool)` | 向 Agent 发布工具（见 §5.4），宿主负责起服务、写后端记录、停用清理 | 权限 `mcp` |
| `ctx.onDispose(fn)` | 登记额外清理函数（等价于把 fn 收进 activate 返回值） | |


> **受信插件（内置）才有 `ctx.workspace` 与 `ctx.designCanvas`。** 判定来自宿主登记方（随包内置根），
> 不读 manifest——插件自称受信就等于自我授权写盘。第三方插件里这两个字段是 `undefined`，
> 用了要显式判空。停用插件时宿主会摘掉 IPC 订阅，插件不用（也不能）管。

### 5.4 给 Agent 加工具（`ctx.mcp`）

```json
"permissions": ["mcp"]
```

```ts
const dispose = ctx.mcp.publish({
  name: 'pet_wave',                       // 模型看到的名字是 mcp_lx-plugin-<插件id>_pet_wave（连字符保留）
  description: '让桌宠挥手 3 秒',
  inputSchema: {type: 'object', properties: {times: {type: 'number'}}},
  handler: async args => ({waved: args.times ?? 1}),
});
```

- 宿主替你起本机回环 MCP 服务、把地址与令牌写进后端 MCP 记录；插件停用或撤销到空工具时删记录并关服务。**不要自己起 HTTP 服务、不要自己写记录**。
- `handler` 在渲染层执行，返回值作为工具结果交给模型：普通对象序列化成一段文本，带 `images: [{data, mimeType}]` 时图片块在前。
- 同一插件内工具名不得重复（重名直接抛错）；建议只用小写字母、数字与下划线。
- 参数里的 `sessionId` 由宿主注入（每次调用都覆盖成当前会话），可直接用。
- 单次调用超过 60 秒按失败返回给模型，不重试。
- 在 `activate()` 里连续 publish 多个工具是正常用法：宿主按插件串行合并同步，你不必自己排队或延迟。
  首次同步遇上后端未就绪会自动退避重试两次。

## 6. 槽位体系（能挂哪儿）

槽位是插件改 UI 的主通道：宿主在既有组件上留了 68 个挂载点，插件贡献 Vue 组件替换/包裹/追加。
**真源**是 `frontend/src/extensions/points/*.ts`（六个文件，按域拆分），本节的表是它的投影 ——
两边不一致以代码为准，加槽位要动代码，不是写文档。

### 6.1 五种 kind

| kind | 语义 | 贡献项要求 |
| --- | --- | --- |
| `single` | 唯一实现，整块替换默认组件 | `{key, component, order?}`，`component` 收 owner props |
| `list` | 追加多份，宿主按 `order` 排序渲染 | 同上，多插件共存 |
| `keyed` | 按分派键取一份（如标签图标按标签类型） | 额外 `entryKey`，同一键一份 |
| `chain` | 按 `priority` 依次 `select`，第一个命中的接管 | `{key, priority, select, component}`；**`select` 必须是纯函数并返回稳定值**（`null` 或常量对象），每次新建对象会让组件反复重挂 |
| `hoc` | 包裹默认实现（装饰），而非替换 | `{key, component}`，`component` 里自己渲染默认内容 |

宿主自带的模板配置值（圆角、透明度）**进不了 CSS Modules**（§3.1），`single`/`hoc` 组件拿到的是**只读 props**：
宿主传什么你渲染什么，想改数量/状态得走 `ctx.*` 的正式入口，别指望从 props 反写。

### 6.2 冲突与优先级

- `single` 槽位多插件同时贡献时**不是后装覆盖先装**：注册表保存一份权威选择键（`singleSelections`，
  `registry.resolveSingleEntry`），通常来自用户在插件管理页的单选。插件不要试图用 `order` 抢位。

  `single` 的裁决只有四种结果（真源 `extensions/slots/dispatch.ts` 的 `resolveSingleEntry`）：

  | 情形 | 结果 |
  | --- | --- |
  | 没有存活贡献，或用户显式选了「宿主默认」（`selectedKey === 'host/default'`） | `default`：渲染宿主内置实现 |
  | 权威选择键命中某个贡献 | `selected`：渲染那一个 |
  | **没有权威选择、但只有唯一一个贡献者** | **`selected`：自动生效，用户不需要去插件页点一次** |
  | 多个贡献者且没有权威选择 | `conflict`：回落宿主内置，等用户在插件管理页选 |

  后两行是最容易误判的一对：**「装了就生效」的前提是你独占这个槽位**。唯一贡献者自动 `selected`，
  所以单插件方案能一行 manifest 都不用改就上屏；一旦第二个插件也往同一个 `single` 槽位贡献，
  两边**一起**掉回宿主默认，谁都不会赢 —— 这不是 bug，是禁止静默覆盖。挑 `single` 槽位前先确认它现在没人占。
  渲染期抛错的贡献会被标记 `abdicated` 退出竞争（记录保留供诊断，不再参与渲染）。
- `list` 用 `order` 排；`chain` 用 `priority`（越大越先问，宿主内置渲染器是兜底尾巴）。
- 槽位组件对象统一 `markRaw`；宿主回填槽位的 watch 带 `immediate: true`，首帧前覆盖即生效。

### 6.3 槽位总表

槽位清单、kind 与 owner props 由脚本从 `src/extensions/points/*.ts` 的 `SlotMap` 声明与
`src/types/*Slots.ts` 的 props 接口直接生成，不再手抄：表里有什么就是代码里有什么，
不需要为了一个字段名去读宿主源码，也不会出现「文档说 A、代码是 B」。

<!-- slot-table:begin 由 npm run plugins:docs 生成，勿手改 -->

共 **68** 个槽位，下表由脚本读 `src/extensions/points/*.ts` 与 `src/types/*Slots.ts` 生成：

**对话主链路**（`chatDomainSlots.ts`，10 个）

| 槽位 | kind | owner props | 说明 |
| --- | --- | --- | --- |
| `conversation.header.bar` | single | `sessionId: string \| number \| undefined`、`title: string`、`isDark: boolean` | 对话顶栏（标题、预览切换与用量审计入口） |
| `conversation.welcome.view` | single | `isDark: boolean` | 欢迎页主体 |
| `conversation.input.attachmentRail` | single | `count: number`、`maxImages: number \| undefined` | 输入舱图片与附件 chips 栏 |
| `conversation.input.plusMenu` | single | `isDark: boolean`、`isPlanMode: boolean` | 输入舱「+」分组菜单 |
| `conversation.input.accessMenu` | single | `isDark: boolean`、`accessMode: string`、`envType: string` | 输入舱执行权限菜单 |
| `conversation.input.effort` | single | `isDark: boolean`、`effort: ReasoningEffort`（当前档位(后端真值)）、`options: ReasoningEffortOption[]`（档位表(由弱到强)，渲染顺序即强度顺序）、`pending: boolean`（正在落库：为 true 时展示同步中提示）、`open: boolean`（浮层是否展开(由组件裁决并通过 请求变更)）、`maxed: boolean`（是否已拉到最强档位(input 外壳的微光粒子与…)）、`onChange: (effort: ReasoningEffort) => void`（唯一档位写入口：只表达意图，落库由宿主 stor…）、`onOpenChange: (open: boolean) => void`（唯一浮层开合入口(关闭时宿主不抢焦点)）、`onCloseFocus: () => void`（Esc 关闭并把焦点交回输入框） | 输入舱思考强度控件（按钮 + 档位浮层 + 滑块），受控：档位与开合都由宿主裁决 |
| `conversation.process.segment` | single | `visible: boolean`、`isDark: boolean`、`sessionId: string \| number \| undefined` | 过程面板内的单段过程视图 |
| `conversation.turn.fileChangeCard` | single | `sessionId: string \| number \| undefined`、`isDark: boolean`、`count: number` | 轮次尾部改动文件清单卡片 |
| `conversation.workspace.fileTree` | single | `sessionId: string \| number \| undefined`、`activePath: string` | 预览面板内的工作区文件树 |
| `conversation.workspace.modal` | single | `isOpen: boolean`、`isDark: boolean` | 工作空间新建/编辑弹窗 |

**结构点**（`structureSlots.ts`，9 个）

| 槽位 | kind | owner props | 说明 |
| --- | --- | --- | --- |
| `conversation.input.shell` | single | `isDark: boolean`、`isSending: boolean`、`maxed: boolean` | 输入舱外壳（材质、圆角、边框载体），默认实现为内置外壳容器 |
| `conversation.input.ornament` | hoc | `isDark: boolean`、`isSending: boolean`、`maxed: boolean`、`contextUsageRatio?: number`（当前会话上下文用量占比(范围 `[0, 1]`，…)） | 包裹输入舱的装饰层（如液态玻璃气泡） |
| `conversation.input.popoverShell` | hoc | `kind: 'command' \| 'agent' \| 'effort' \| 'access' \| 'plus' \| 'usageTip'` | 输入区弹出浮层与提示外壳（快捷指令/权限档位/加号菜单/用量提示等独立材质隔离点） |
| `conversation.message.bubble` | hoc | `message: ChatMessage`、`isDark: boolean`、`hasImages: boolean`、`hasDocuments: boolean`、`hasAttachments?: boolean`、`hasText: boolean` | 用户提问气泡外壳（hoc 装饰点：插件可包裹而不必重画气泡） |
| `conversation.sidebar.surface` | single | `isCollapsed: boolean`、`isDark: boolean` | 侧栏表面容器 |
| `shell.titlebar` | single | — | 桌面端标题栏表面 |
| `conversation.process.panel` | single | `messageId: string \| number`、`isExploring: boolean` | 过程面板容器 |
| `settings.general.item` | list | `isDark: boolean` | 设置页「常规」Tab 内的单行偏好扩展点 |
| `shell.overlay` | list | — | 应用顶层浮层（容器默认 pointer-events: none，仅交互元素开启 pointer-events-auto） |

**消息与任务**（`legacySlots.ts`，21 个）

| 槽位 | kind | owner props | 说明 |
| --- | --- | --- | --- |
| `app.background.surface` | single | — | — |
| `app.background.media` | single | — | — |
| `conversation.input.contextUsage` | single | `isDark: boolean`、`contextUsageText: string`（已格式化的人读文本(形如 `12.3% · 24…)）、`contextUsageTip: string`（浮层文案，**永不为空**）、`hasUsage: boolean`（是否已采集到用量：false 时环只该画空底轨，…）、`contextRingDash: string`（环形进度的 stroke-dasharray 值…）、`tooltipVisible: boolean`（悬浮浮层是否显示） | 上下文用量指示器插槽：**零回调**的纯展示边界（对应 ChatInputArea 1537–1573） |
| `conversation.input.modelSelector` | single | `isDark: boolean`、`models: ModelConfig[]`、`selectedModelId?: string \| number`、`drivenModel: ChatInputDrivenModel \| null`、`onUpdateModel: (modelId: string \| number) => void`（唯一模型变更入口(内部 `emit('updat…)）、`onOpenSettingsTab: (tab: string) => void`（「去改预设」的唯一入口(内部 `emit('op…)）、`onOpenModelEditor: () => void`（「打开模型编辑器」的唯一入口(内部 `emit(…)）、`effort?: ReasoningEffort`（当前思考档位(后端真值)）、`effortOptions?: ReasoningEffortOption[]`（思考档位表(由弱到强)）、`effortPending?: boolean`（思考档位落库中标记）、`effortMaxed?: boolean`（是否已切到最强思考档位）、`onUpdateEffort?: (effort: ReasoningEffort) => void`（唯一思考档位写入口(内部 `emit('upda…)）、`contextWindow?: ContextWindowPreset`（当前上下文窗口档位(后端 settings.js…)）、`contextWindowOptions?: ContextWindowOption[]`（上下文窗口档位表(由小到大)）、`contextWindowPending?: boolean`（上下文窗口档位落库中标记）、`onUpdateContextWindow?: (preset: ContextWindowPreset) => void`（唯一上下文窗口档位写入口(内部 `emit('u…)） | 模型选择器插槽（对应 **1575–1632 整段**） |
| `conversation.input.sendButton` | single | `isSending: boolean`、`armed: boolean`（`!!isSending \|\| canSend`…）、`isDark: boolean`、`onSend: () => void`（唯一发送/停止入口） | 发送/停止按钮插槽（对应 1657–1683 的 SlingButton 整体） |
| `conversation.message.body` | single | `message: ChatMessage`（消息本体：渲染器需要 content / isT…）、`isDark: boolean`、`isThinking: boolean`（= `message.isThinking &&…） | 正文插槽 props：只给「渲染正文所必需」的 3 项，不含组件内部状态 |
| `conversation.message.actions` | single | `message: ChatMessage`（渲染器注册在宿主级(不是每个 item 一份)，…）、`isDark: boolean`、`isMessageCompleted: boolean`（操作区的时机值(外层 v-if 已由组件裁决，这…)）、`execStatusMeta: ChatMessageExecStatusMeta \| null`、`showExecutionMeta: boolean`、`tokenUsage: TokenInfo \| null`、`turn: ChatTurn \| null`（组尾所属轮次：默认实现要把它透给 TokenUs…）、`displayDuration: string`、`displayTime: string`、`copied: boolean`、`copyContent: () => void`（复制行为的**唯一**执行入口）、`copyText: (text: string) => void`（复制任意文本到剪贴板的**唯一**宿主动作）、`onBranch: () => void`（从这里分叉：把该组轮次及之前的历史复制成新的独立…）、`canBranch: boolean`（能否分叉：轮次快照未到或当前正在生成时为 fal…）、`branchTitle: string`（分叉按钮的 title：禁用时说明为什么不能点） | 操作区插槽 props：10 个只读字段 + 1 个回调（共 11 项），全部来自组件内已有的 computed，消费者… |
| `conversation.message.userBody` | single | `message: ChatMessage`、`isDark: boolean`、`parsedText: string`、`documents: PastedDocument[]`、`attachments?: MessageAttachment[]`、`imageUrls: string[]`、`displayTime: string`、`copied: boolean`、`canResend: boolean`、`resendTitle: string`、`copyContent: () => void`、`onResendUnsent: () => void`、`onEditResend: () => void`、`onPreviewImage: (url: string, index: number) => void`、`onPreviewDocument: (doc: PastedDocument) => void` | 用户消息气泡插槽 props |
| `conversation.message.item` | single | `message: ChatMessage`、`taskRecipientName?: string`、`subSessions?: SubSessionVO[]`、`sessionId?: string \| number`、`isDark?: boolean`、`turn?: ChatTurn \| null`、`isGroupTail?: boolean`、`isLastAssistant?: boolean`、`isSending?: boolean`、`canResend?: boolean`、`dockPendingInteractionCards?: boolean`、`onSelectSubSession: (id: string \| number) => void`、`onResendUnsent: (messageId: string) => void`、`onEditResend: (message: ChatMessage) => void` | 消息列表项整行插槽 props（在 ChatMessageList 中替换整行 ChatMessageItem） |
| `conversation.process.thought` | single | `item: ImageProcessItem`、`isDark: boolean`、`isRunningTurn: boolean`、`isMessageComplete?: boolean`、`messageIsSuspended: boolean`、`scroll: ThinkingScrollApi` | 过程区思考步骤插槽 props |
| `conversation.process.tool` | single | `item: ImageProcessItem`、`isDark: boolean`、`sessionId?: string \| number`、`fileEdits?: ChatMessage['fileEdits']` | 过程区工具调用插槽 props |
| `interaction.approvalCard` | single | `promptCard: PromptCardData`、`sessionId?: string \| number`、`isDark?: boolean`、`docked?: boolean`（是否停靠在底部输入区上方的 Dock 容器内(扩…)） | 审批卡片 / 计划卡片插槽统一 props（默认实现 ApprovalCard / PlanCard 与扩展实现共用） |
| `interaction.planCard` | single | `promptCard: PromptCardData`、`sessionId?: string \| number`、`isDark?: boolean`、`docked?: boolean`（是否停靠在底部输入区上方的 Dock 容器内(扩…)） | 审批卡片 / 计划卡片插槽统一 props（默认实现 ApprovalCard / PlanCard 与扩展实现共用） |
| `interaction.choiceGroup` | single | `entries: PromptCardEntry[]`、`responseId: string`、`expectedCount: number`、`isDark?: boolean`、`docked?: boolean` | 选择卡片组插槽统一 props（默认实现 ChoiceQuestionGroup 与扩展实现共用） |
| `sidebar.workspaceTree` | single | `groups: SidebarGroupNode[]`、`activeSessionId: string \| null`、`isDark: boolean`、`sessionLimit: number`（每组可见条数上限(= `SESSION_VISI…)）、`editingSessionId: string \| null`（当前处于行内重命名编辑态的会话 id）、`actions: SidebarTreeActions` → `onSelectSession: (id: string) => void`、`onSelectWorkspace: (workspace: WorkspaceVO \| null) => void`、`onToggleGroup: (groupKey: string) => void`、`onToggleMore: (groupKey: string) => void`（「展开显示 / 收起」：对应伪条目 `more-…）、`onStartEdit: (id: string) => void`（进入行内重命名编辑态(组件内 `editingS…)）、`onRenameSession: (id: string, name: string) => void`（提交重命名(内部 `emit('renameSe…)）、`onDeleteSession: (id: string) => void`、`onTogglePin: (id: string) => void`（置顶 / 取消置顶(子会话没有入口：它跟随所属根…)）、`onNewSession: (workspaceId?: string \| number \| null) => void`、`onNewWorkspace: () => void`、`onDeleteWorkspace: (id: string \| number) => void` | `workspaceTree` 插槽 props：5 个只读状态 + 1 个行为入口集合 |
| `sidebar.footer` | single | `isDark: boolean`、`onOpenSettings: () => void`（内部 `emit('openSettings')…） | `sidebarFooter` 插槽 props：0 状态耦合，只给主题与入口回调 |
| `taskProgress.backgroundPanel` | single | `feed: BackgroundTasksState`、`isDark?: boolean`、`embedded?: boolean`、`expanded?: boolean` | 后台任务胶囊与面板插槽统一 props |
| `taskProgress.checklistPanel` | single | `feed: ChecklistState`、`expanded: boolean`、`executing: boolean`、`isDark?: boolean` | 任务清单胶囊与面板插槽统一 props |
| `taskProgress.teamCollabPanel` | single | `members: SubSessionItem[]`、`activeSubId?: string \| number \| null`、`expanded?: boolean`、`isDark?: boolean` | 团队协作胶囊与成员浮层插槽统一 props |
| `taskProgress.pendingQueuePanel` | single | `pendingQueue: PendingChatQueueState`、`isDark?: boolean`、`onEdit?: (entry: PendingTaskEntry) => void`、`onRestore?: (entry: PendingTaskEntry) => void` | 待发送队列（pendingChat）面板插槽统一 props |
| `conversation.chat.node` | chain | `item: ImageProcessItem`、`ctx: RendererContext` | — |

**预览面板**（`previewPanelSlots.ts`，7 个）

| 槽位 | kind | owner props | 说明 |
| --- | --- | --- | --- |
| `preview.panel.content` | chain | `PreviewPanelContentOwner` | 预览面板内容区（chain：插件按 `select` 抢占渲染，未命中回落宿主内置视图） |
| `preview.tab.icon` | keyed | `PreviewPanelTabIconOwner` | 标签条图标（keyed：按标签类型分派，未命中回落宿主内置图标） |
| `preview.panel.topbarActions` | list | `PreviewPanelTopbarOwner` | 面板顶栏扩展动作（list） |
| `preview.panel.fileActions` | list | `PreviewPanelFileActionsOwner` | 文件工具栏扩展动作（list） |
| `preview.tab.contextMenu` | list | `PreviewPanelTabMenuOwner` | 标签右键菜单扩展行（list）：排在宿主内置四项之后 |
| `preview.panel.overlay` | list | `PreviewPanelOverlayOwner` | 面板常驻层（list）：内容区之外始终挂载的一层，插件用它保住跨标签的编辑态 |
| `preview.newTab.cards` | list | `PreviewNewTabCardOwner` | 新标签页卡片（list）：插件在这里放自己的入口卡片 |

**设置与模型**（`settingsAndModelSlots.ts`，17 个）

| 槽位 | kind | owner props | 说明 |
| --- | --- | --- | --- |
| `settings.modal.shell` | single | `isDark: boolean`、`activeTab: string`、`panelClass: string` | 设置弹窗外层面板容器（承载背景材质与圆角边框） |
| `settings.modal.header` | single | `activeTab: string`、`isDark: boolean` | 设置弹窗顶栏 |
| `settings.modal.nav` | single | `activeTab: string`、`isDark: boolean` | 设置弹窗左侧导航栏 |
| `settings.tab.general` | single | `isDark: boolean` | 「常规」设置页 |
| `settings.tab.personalization` | single | `isDark: boolean` | 「个性设置」设置页 |
| `settings.tab.plugins` | single | `isDark: boolean` | 「插件」设置页 |
| `settings.tab.models` | single | `isDark: boolean` | 「模型」设置页 |
| `settings.tab.compaction` | single | `isDark: boolean` | 「上下文压缩」设置页 |
| `settings.tab.agents` | single | `isDark: boolean` | 「智能体」设置页 |
| `settings.tab.teams` | single | `isDark: boolean` | 「团队」设置页 |
| `settings.tab.mcp` | single | `isDark: boolean` | 「MCP」设置页 |
| `settings.tab.data` | single | `isDark: boolean` | 「数据管理」设置页 |
| `settings.tab.security` | single | `isDark: boolean` | 「安全」设置页 |
| `settings.tab.remote` | single | `isDark: boolean` | 「远程接入」设置页 |
| `settings.tab.about` | single | `isDark: boolean` | 「关于」设置页 |
| `model.list.view` | single | `isDark: boolean`、`total: number` | 独立模型列表视图 |
| `model.form.view` | single | `isDark: boolean`、`isEdit: boolean` | 独立模型新建/编辑表单视图 |

**统计与停靠**（`statsAndShellSlots.ts`，4 个）

| 槽位 | kind | owner props | 说明 |
| --- | --- | --- | --- |
| `stats.activity.heatmap` | single | `compact: boolean`、`showSummary: boolean` | 活动热力图面板 |
| `stats.token.usageBar` | single | `loading: boolean`、`title: string \| undefined` | 累计用量统计条 |
| `chat.tokenAudit.panel` | single | `open: boolean`、`sessionId: string \| number \| undefined` | 用量审计浮动面板 |
| `taskProgress.dock` | single | `isDark: boolean`、`backgroundVisible: boolean`、`checklistVisible: boolean`、`teamVisible?: boolean` | 任务进度停靠栏整行容器 |

<!-- slot-table:end -->

人工补遗（生成表表达不了的判断）：

- `app.background.surface` / `app.background.media` 是壁纸的历史出口，**别在这里抢**：壁纸只走
  `contributes.canvasImage` 偏好通道（§9），按插件 id 记所有权。
- 侧栏的**会话行**没有组件槽位：只有 `data-slot="session-row"` 锚点可挂样式（§11.3）。
  要换整行组件得提需求加槽位。
- `chain` 槽位（`conversation.chat.node` / `preview.panel.content`）的 `select` 必须是纯函数并返回稳定值：
  每次新建对象会让组件反复重挂（§6.1）。
- `single` / `hoc` 组件拿到的是**只读 props**：想改数量或状态走 `ctx.*` 的正式入口，别想从 props 反写。

### 6.3.1 侧栏两个槽位的落点

字段看 §6.3 的生成表，这张表只说表里写不下的位置语义（宿主 `components/chat/Sidebar.vue`）：

| 槽位 | 落在哪 |
| --- | --- |
| `sidebar.workspaceTree` | 侧栏主体滚动区（外层 `flex-1 overflow-y-auto`）：撑满剩余高度，内容超出由它滚 |
| `sidebar.footer` | 侧栏底部固定条（`[data-slot="sidebar-footer-bar"]`，`p-3 border-t shrink-0`）：在滚动区**之外**，高度由内容撑、不随列表滚走 |

两条实践结论：

- 两者都是 `single`，贡献即**整块替换**：文件树 / 底部设置按钮会消失，宿主不会把你和默认实现拼起来。
  想「保留原样再加东西」只有一条路 —— 自己的组件里把默认内容重新渲染一遍（或按 §6.1 的 `hoc` 思路包一层）。
- 侧栏折叠态宽度 64px 就在 props 的 `isCollapsed` 里：底部栏这个宽度塞不进多行 UI，自己决定隐藏还是压成图标，
  别指望宿主替你让位。

### 6.4 三条铁律

1. **没有「整个应用布局」槽位**：三栏骨架、路由、窗口 chrome 归宿主。`app.*` 只有 `background.surface` / `background.media`。
2. **插件不能自造挂载点**：只能往已 `declareSlot` 的位置挂。想加新区域 = 改宿主 `extensions/points/*.ts` + 同步 `check-slot-coverage.mjs`。
3. **加槽位要过门禁**：`frontend/scripts/check-slot-coverage.mjs` 三参齐全（`pointsFiles` / `sourceFiles` / `bundleContent`），漏 `bundleContent` 那条腿等于没验。

---

## 7. 事件与钩子（能监听什么）

真源 `frontend/src/extensions/defineEvent.ts` 的 `ExtEvents`，当前 6 个：

| 事件 | kind | 载荷 | 语义 |
| --- | --- | --- | --- |
| `composer/keydown` | bail | `{event: KeyboardEvent, ctx: SlashCommandContext}` | 输入框按键；返回 `true` 表示已消费，宿主不再处理 |
| `app/shortcut` | bail | `KeyboardEvent` | 全局按键，分发器未命中注册表动作时才走这里 |
| `composer/before-send` | waterfall | `BeforeSendContext`（`text`/`setText`/`cancel`） | 发送前改写或取消；**必须调 `next()` 放行**，忘了就等于静默吞消息 |
| `preview/new-tab` | bail | `{type: 'url'\|'page'\|'design'\|'files', tabId, url?}` | 卡片被点下；返回 `true` 表示自己接管开哪个标签 |
| `turn/finished` | emit | `{sessionId}` | 一轮刚结束 |
| `session/changed` | emit | `{sessionId, previousSessionId}` | 会话切换完成 |

- 三种 kind 的返回值语义不同：`bail` 返回真值即中断链，`waterfall` 必须显式放行，`emit` 返回值无意义。
- 监听器抛异常会被宿主捕获并降级（不炸主流程），所以写错不会报错——**调试时自己 `console.error`**。
- 常被误当成事件的「钩子」其实是 `ctx` 方法：发送前 = `ctx.onBeforeSend`，输入按键 = `ctx.registerInputKeydown`，
  一轮结束/会话切换另有 `ctx.onTurnFinished` / `ctx.onSessionChange`。两套并存，别重复订阅同一件事。

---

## 8. 命令、快捷键与设置页入口

三条声明路径，别混：

| 目的 | 声明式（manifest） | 运行时 |
| --- | --- | --- |
| 输入区 `/` 快捷指令 | `contributes.commands[]`，**只有 `insertText`**：跑起来就是把文本写进输入区并聚焦 | `ctx.commands.register({key, name, desc, icon?, run})`，`run` 里拿 `getText/setText/appendText/focusInput` |
| 快捷键 | `contributes.keybindings[]`，`command` 引用 `commands[].id`（没有 `/` 时自动补 `<插件 id>/`） | `ctx.registerShortcut({id, label, keys, scope?, system?, run})` |
| 设置页 Tab | **不支持** | `ctx.registerSettingsTab({id, title, component, iconPath?, order?})` |

- 命令 key 归一到 `<插件 id>/<命令 id>`；「同一条命令既能菜单点、也能键按」靠的就是快捷键引用命令，而不是写两套逻辑。
- `ctx.registerShortcut` 进的是宿主动作注册表：设置页能改键、参与冲突检测、`plugin:<id>:<动作id>` 命名；插件停用时宿主兜底回收。
- `ctx.registerGlobalShortcut` 只是原始钩子，**不要用它实现可改键快捷键**。
- `contributes['settings.section']` 目前**清单允许但宿主不消费**（`grep settings.section` 全仓零命中）——
  想要设置页入口只有 `ctx.registerSettingsTab`。
- 图标只收形状数据（SVG `path d` 数组，24×24 描边或 1024 视框按字段），不收整段 SVG 字符串：宿主不 `v-html` 插件给的标记。

---

## 9. 主题包（整站换肤）

两条路，**可以叠加**：

1. **清单声明**（推荐，能自动出现在设置页主题选择器）：

```json
{ "contributes": { "themes": [
  { "id": "glacier", "label": "冰川蓝",
    "variants": { "light": { "--lx-accent": "#3b82f6" }, "dark": { "--lx-accent": "#60a5fa" } } }
] } }
```

宿主在 `activate` 时把它注册成 `<插件 id>/<主题 id>`，**若当前没有选中任何主题，还会自动选中第一个**。

2. **运行时注册**：`ctx.theme.register({id, label, variants: {light?, dark?}, icons?})`，
   配合 `ctx.theme.overrideTokens(tokens, layerKey?)` 做局部叠层。

令牌规则（写错会**抛错**，不是静默忽略，真源 `extensions/theme/service.ts`）：

- `ThemeTokenOverrides` 的值必须是 `{light, dark}` **成对**给，单值会被拒；变体的 `variants` 才允许只给一态（另一态回落内置默认）。
- 值里**禁止 `url()`**；`var()` 只允许引用 `--lx-blur-panel` / `--lx-shadow-1..3` / `--lx-radius-lg` 五个白名单变量。
- 令牌名必须是宿主已有的语义令牌（`frontend/src/theme/tokens.ts`），**不能自造 `--lx-*`**（C-4 也拦）。
- 折叠顺序：内置默认 → 单选主题 → `overrideTokens` 叠层 → 用户偏好。
- 想读现成令牌原文做产物注入：`ctx.theme.getTokensCss()`。

样板：`plugins/claude-code-theme`、`plugins/liquid-glass-theme`（后者还带 HOC 气泡 + 设置页面板，是「主题包 + 槽位」的组合范例）。

---

## 10. 动效与重渲染（能做什么效果）

插件跑在渲染进程、与宿主同源，**宿主没有 CSP**，所以这一层的上限基本只受包体与功耗约束：

| 手段 | 支持 | 备注 |
| --- | --- | --- |
| CSS `@keyframes` / `transition` | ✅ | 门禁不管动画；`@keyframes` 这类无选择器块也不被 `scoped` 校验拦 |
| Web Animations API / `requestAnimationFrame` | ✅ | 与普通网页完全一致 |
| canvas 2D | ✅ | 设计画布就是这么画选中框的 |
| **WebGL** | ✅ | 壁纸工坊运行时 `createElement('script')` 载引擎 + 场景挂 DOM |
| `<video>` / `<audio>` | ✅ | 视频壁纸走这条 |
| **wasm** | ✅ | `lx-plugin://` 资源白名单含 `.wasm`（还有字体/图片），包形态可发布重渲染内核 |
| 悬浮窗口级动画 | ✅ | `ctx.window.animateTo({x,y}, {durationMs, easing})`，配合 `setClickThrough` / `onCursor` 做桌面挂件 |

三条代价，写方案时先算：

1. **包体**：JS ≤ 5MB / CSS ≤ 1MB，单文件形态还不能外部 `import`。three.js / GSAP / Lottie 必须构建期内联；
   再重的引擎走包形态（§11.1）+ `wasm`/资源白名单。
2. **功耗**：主窗口与插件窗口的 `backgroundThrottling` 都关着，常驻 WebGL/canvas 会吃满 GPU。
   现有经验：**把关键帧编译成 CSS 段**（`plugins/desktop-pet/src/layers/motion-compiler.ts` 的做法），
   比每帧 JS 便宜一个数量级；别在引导层再塞一个动画库。
3. **降级**：`ctx.system.prefersReducedMotion()` 必须尊重，CSS 侧也要自己写
   `@media (prefers-reduced-motion: reduce)` 分支（液态玻璃、思考强度刻度盘、桌宠都这么做了）。

> 主进程没有 `requestAnimationFrame`：别把渲染循环搬到主进程/`utilityProcess` 里，那里只能用定时器，功耗和抢占都更糟。

---

## 11. 内置（随包分发）插件

### 11.1 内置与包形态

- 打包时 `npm run plugins:pack` 把清单声明 `"builtin": true` 的插件打成 `plugins-dist/<id>.zip`，
  `extraResources` 只搬这些 zip 到 `resources/plugins/`；应用启动时解压到
  `userData/plugins-builtin/<id>/`（按 zip 的 sha256 判重解），与用户安装的插件同构 ——
  安装目录只读，而插件运行期要写自己的数据。
- 内置插件：默认启用（可停用）、不能卸载/刷新快照、占用同名 id（用户装同名插件直接被拒，
  否则一份用户可改的代码就能继承受信身份）。
- **仓库里的目录 ≠ 内置插件**：不声明 `builtin` 的目录只是本地实验素材，不进发布包；开发态它们仍会被列出，
  但落在「第三方插件」栏且没有卸载按钮（目录不在用户插件目录里，删不掉）。
- 开发态没有 zip 时直接用仓库 `plugins/` 目录，所以要「改完即生效」得先 `npm run plugins:build`；
  想换内置根用 `LINGXI_BUILTIN_PLUGINS_ROOT=<绝对路径>`。
- 源码可写 `.vue`：构建链内置 `@vitejs/plugin-vue`，`import ... from 'vue'` 映射到宿主运行时替身
  （不打包 Vue，导出名按宿主实际导出生成）。SFC 样式用 `<style module>`，
  `<style scoped>` 的类名不带哈希，会被 C-3 拦下。
- 随仓入库的内置插件：`design-prototype`、`lingxi-terminal`（自带 node-pty，带 `runtime/` 与 `deps/`，看 §13）。
  主题/壁纸这类可外部迭代的插件（`claude-code-theme`、`liquid-glass-theme`、`wallpaper-engine`）**不入库**，
  在 `.gitignore` 里逐目录排除，按 §11 的 zip 机制单独分发与安装；本地若留了目录，开发态照旧能看到。

### 11.2 新标签页卡片接管（`preview/new-tab`）

新标签页的「https / 浏览器 / 设计原型 / 文件」四个卡片由宿主渲染，但**开哪个标签**可以由插件决定：

```ts
ctx.events.on('preview/new-tab', payload => {
  if (payload.type !== 'design') return false;   // 返回 false = 不接管，宿主走内置逻辑
  ctx.previewTabs.open({id: 'canvas', title: '设计原型', replaceKey: `new:${payload.tabId}`});
  return true;                                    // 返回 true = 已接管，宿主不再处理
});
```

`replaceKey` 用卡片自带的 `payload.tabId` 拼 `new:<id>`，那张空白新标签页会被原地顶掉。

`activate` 返回的函数会在停用/卸载时调用，**所有贡献都要进这个清理函数**。
宿主另外还会按 pluginId 强制清扫样式节点和槽位条目兜底，但别指望兜底。

#### 11.2.1 在右侧预览面板开自己的标签页

```ts
activate(ctx) {
  const key = ctx.previewTabs.open({
    id: 'report',                 // 插件内唯一；同一个 id 再 open 等于就地更新并重新激活
    title: '评审报告',
    iconPath: 'M4 4h16v16H4z',    // 可选，24x24 描边路径
    data: {reportId: 42},         // 任意数据，渲染器从 owner.tab.data 取
  });
  ctx.previewTabs.update('report', {title: '评审报告（已更新）'});  // 不动位置、不重新激活
  return () => ctx.previewTabs.closeAll();
}
```

内容自己画：往 `preview.panel.content`（`chain`）贡献一个渲染器，`select` 认领自己的标签。

```ts
ctx.slots.contribute('preview.panel.content', {
  key: 'report-view',
  priority: 10,
  // select 必须是纯函数且返回稳定值（null 或常量对象），每次新建对象会让组件重复重挂
  select: owner => (owner.tab?.kind === 'plugin' && owner.tab.pluginId === ctx.pluginId ? STABLE : null),
  component: ReportView,        // 从 props.matched / props.tab 取数据
});
```

标签在标签条里的顺序、激活、关闭、面板宽度与动画都归宿主：你只管增改关。
插件停用/卸载时宿主会回收你留下的标签（漏写 `closeAll` 也不会留孤儿），但别指望兜底。

**要跨标签保住编辑态（未保存草稿、撤销栈）就挂常驻层**：内容区只渲染当前激活标签，切走即卸载。
`preview.panel.overlay`（`list`）是内容列里始终挂载的一层，插件在里面 `v-for` 自己的视图并按
owner 的 `activeTabKey` 自己 `v-show`：

```ts
ctx.slots.contribute('preview.panel.overlay', {
  key: 'canvas-host',
  component: CanvasOverlay,   // 根元素记得 pointer-events: auto（外层默认 none）
});
```

「替换当前新标签页而不是并排多开」用 `replaceKey`：键从 `preview.panel.content` 的 `owner.tabs`
里找那张 `kind === 'new'` 的标签。

第三方依赖（`moveable` 之类）可以直接 `import`：构建期按宿主 `frontend/package.json` 的解析规则找包，
命中后打进单文件产物。**`vue` 例外**：`import ... from 'vue'` 被映射到宿主运行时替身，
所有导出都指向 `globalThis.LingXi.vue` —— 不打包 Vue，但 SFC 编译产物照常能跑。




### 11.3 宿主样式锚点（`data-slot`）

插件 CSS 想命中宿主组件，宿主必须先留 `data-slot` 锚点（`data-lx-region` 是历史名字，严格模式仍接受，
但宿主现在只写 `data-slot`，别在新代码里用它）。宁可提需求让宿主补锚点，也不要靠 `.bg-zinc-200`
这类字面 class 去猜 —— 宿主做一次样式微调，你的选择器就静默失效，而且不会有任何报错。

已承诺的锚点（`frontend/tests/hostStyleAnchors.test.ts` 逐个守着，删了会变红）——
**这份表在源码里没有第二份副本，本表没列的锚点就是没承诺过的锚点**：

| 区域 | 锚点 |
| --- | --- |
| 设置页外壳 | `settings-modal-shell`、`settings-modal-header`、`settings-nav`、`settings-content` |
| 设置页页签 | `settings-tab-<key>`，key 就是 `data-settings-content` 的值（`profile` / `general` / `models` / `security` …） |
| 设置页导航项 | `[data-slot="settings-nav"] button[data-settings-tab="<key>"]`（复用导航已有的属性，没另加锚点） |
| 轮次底栏 | `message-actions-bar`，内部 `message-action-copy` / `-status` / `-usage` / `-duration` / `-time` |
| 用量审计面板 | `token-audit-panel`、`-header`、`-body`、`token-audit-section-context` / `-messages` / `-overhead` |
| 任务进度坞 | `task-progress-dock`、`task-progress-row` |
| 任务清单 | `checklist`、`checklist-toggle`、`checklist-panel`、`checklist-header`、`checklist-steps`、`checklist-step` |
| 后台任务 | `background-tasks`、`-toggle`、`-panel`、`-header`、`-list`、`-row`、`-output` |
| 团队协作面板 | `team-collab`、`-toggle`、`-panel`、`-header`、`-list`、`-row` |
| 输入区 | `chat-input-shell`、`chat-input-card`、`chat-input-command-menu`、`chat-input-agent-menu`、`chat-input-plus-menu`、`chat-input-plus-submenu`、`chat-input-effort-trigger`、`chat-input-effort-menu`、`chat-input-access-menu`、`chat-input-file-mention-menu`、`chat-input-usage-tip`、`context-usage`、`model-selector`、`send-button` |
| 会话与侧栏 | `sidebar`、`sidebar-new-session`、`sidebar-scheduled-tasks`、`sidebar-filter-input`、`sidebar-footer-bar`（底部固定条，`sidebar.footer` 槽位就挂在它里面）、`workspace-tree`、`workspace-row`、`workspace-group`、`session-rows`、`session-row`、`session-row-actions`、`batch-operation` / `-bar` / `-exit`、`tree-menu` |
| 消息区 | `message-item`、`user-message-bubble`、`assistant-body`、`process-panel`、`process-segment` |

写法约束：

- 锚点只描述「这是哪一块」，**不承载状态**。状态各有属性：页签用 `data-settings-content`，
  任务/步骤用 `data-status`。要按状态上样式就写 `[data-slot="checklist-step"][data-status="FAILED"]`。
- 一个元素只挂一个 `data-slot`。需要「大区域里的小块」就再挂一层，别用逗号式的复合名字。
- 可被槽位整体替换的组件（比如轮次底栏的默认实现 `MessageActionsBar`），容器锚点留在宿主，
  明细锚点留在默认实现里：你替换了默认实现，就自己补明细锚点，宿主只保证容器永远在。

---

## 12. node 运行时（`runtime.node` + `ctx.runtime`）

带原生依赖的插件（终端要 `node-pty`）在渲染进程里没有入口：`nodeIntegration` 关着，拿不到 `child_process`。
声明 `runtime.node` 后，宿主会在**你自己的插件目录里** fork 一个 `utilityProcess`：

```json
{
  "runtime": { "node": "runtime/host.cjs" },
  "permissions": ["native"]
}
```

启动时宿主只传白名单环境变量（`PATH` / `TEMP` / `USERPROFILE` 这类），再补三个：

| 变量 | 含义 |
| --- | --- |
| `LX_PLUGIN_ID` | 插件 id |
| `LX_PLUGIN_DIR` | 插件目录绝对路径（进程 cwd 也是它） |
| `LX_PLUGIN_DEPS` | `deps/node_modules`，自带依赖从这里 `createRequire` 解析 |

子进程协议只有三种消息（宿主侧校验在 `frontend/electron/plugin-runtime.cjs`）：

```js
// 插件入口 runtime/host.cjs
const {parentPort} = process;
parentPort.on('message', event => {
  const msg = event.data;
  if (msg?.t !== 'req') return;
  if (msg.method === 'ping') parentPort.postMessage({t: 'res', id: msg.id, ok: true, result: 'pong'});
  else parentPort.postMessage({t: 'res', id: msg.id, ok: false, error: `未知方法：${msg.method}`});
});
parentPort.postMessage({t: 'evt', event: 'ready', payload: {}});   // 主动推事件
```

渲染层：

```ts
await ctx.runtime.start();                        // 幂等；没声明 runtime.node 或没 native 权限会抛错
const pong = await ctx.runtime.request('ping');   // 单次 30 秒超时；超时/子进程退出都会 reject
ctx.runtime.on('ready', () => {});                // 插件自推事件，返回退订函数
ctx.runtime.onExit(info => { /* info.code / info.stderrTail */ });
```

约束与回收：

- **它不是沙箱**：进程跑在本机用户权限下，能读写用户的文件。这条必须让用户看得见 ——
  写进 manifest 的 `description`（设置 → 插件列表里直接显示），在面板头部再挂个徽标也行，别一句话都不说。
- 同时在跑的插件运行时最多 4 个；插件停用、覆盖安装、刷新快照、卸载、窗口销毁、页面重载
  （宿主与渲染层各兜一处）都会停掉对应进程，插件不必自己管。
- 崩溃不自动重启：`onExit` 会区分「没起来就挂」（`starting: true`）与「跑挂了」，
  并带 5 行 stderr 尾部 —— 重启与否是插件的产品决定。
- `start()` 之前会跑一遍安装器那套体检（清单、`deps` 依赖版本、`runtime.node` 文件、`native` 权限），
  任何一项不过就不起进程。

## 13. 参考实现：`lingxi-terminal`（自带原生依赖 + 面板常驻层）

`plugins/lingxi-terminal` 是「插件自己带原生模块」的完整样板，抄它比读规范快：

```json
{
  "frontend": { "main": "dist/index.js", "styles": "dist/index.css", "module": "package" },
  "runtime": { "node": "runtime/terminal.cjs" },
  "dependencies": { "node-pty": "1.1.0" },
  "permissions": ["native", "storage", "slots", "settings"]
}
```

自带依赖的放法（**唯一的正确位置**）：

```text
deps/
  package.json          # 只放运行期依赖，版本与 manifest 的 dependencies 对齐
  package-lock.json     # 锁死，宿主体检按它比对 installed 版本
  node_modules/node-pty # npm install 后跑 node prune.cjs 裁掉源码/pdb/其它平台
  prune.cjs
```

- 运行时用 `createRequire(path.join(process.env.LX_PLUGIN_DEPS, 'noop.js'))` 解析依赖；
  插件根**没有**顶层 `node_modules`，直接 `require('node-pty')` 会一路向上找到宿主的包，等于偷偷换了版本。
- `deps/node_modules` 随 zip 分发，`pack-plugins.mjs` 只排除**插件根**的 `src` / `node_modules` / `.git`。
- 依赖是 vendored（已入库、已裁剪）：干净 checkout 也能直接 `plugins:pack`，不需要网络与 node-gyp。
  升级 node-pty 的流程是 `cd deps && npm install node-pty@x.y.z && node prune.cjs`，
  同时改 `manifest.dependencies` 与 `deps/package.json`，再跑 `plugins:build:check`。

三个会咬人的点：

1. **vendored CSS 不能进制物样式表**（C-3 判裸类名红），xterm 的主题样式要 `import css from '@xterm/xterm/css/xterm.css?inline'`
   再用 `ctx.styles.add(css)` 运行时注入。
2. **node-pty 自然退出不释放 conpty 句柄**：`onExit` 里补一次 `child.kill()`，否则长命的插件进程每次
   「用户敲 exit」都漏一对 socket。kill 会 fork `conpty_console_list_agent`，pid 已消失时上游会在 stderr
   打 `AttachConsole failed` 的栈，无害。
3. **shell 只用绝对路径**（`ProgramFiles\PowerShell\7\pwsh.exe` 等），不做 PATH 查找 —— PATH 里同名程序
   等于给终端换了个假入口。找不到就报「未安装」，由用户在终端面板头部的下拉里选别的。

---

## 14. 命令与验收

```bat
cd frontend                       :: 仓库根下的前端目录
npm run plugins:build             :: 构建全部插件
npm run plugins:check             :: 只跑产物契约
npm run plugins:build:check       :: 构建 + 契约（提交前必跑）
npm run plugins:docs              :: 重写 §6.3 的槽位总表
npm run plugins:docs:check        :: 校验槽位表是否落后于 `SlotMap` / props 接口
```

槽位表不是手写的：改了 `src/extensions/points/*.ts` 或 `src/types/*Slots.ts` 就必须重跑 `plugins:docs`，
`plugins:docs:check` 会在表与契约不一致时报错（适合挂在提交前）。

插件单测（每个插件一份，文件名 `tests/<插件名>Plugin.test.ts`）是**唯一**能守住「产物真的能被宿主装上并回收」的看守：
视觉基线场景不加载第三方插件，`visual:components:check` 对插件是空条件，不要拿它当插件验收。

```bat
npx tsx --test tests/claudeCodePlugin.test.ts tests/liquidGlassPlugin.test.ts tests/wallpaperEnginePlugin.test.ts
node --test tests/lingxiTerminalPlugin.test.ts
```

`lingxiTerminalPlugin.test.ts` 额外在**普通 Node** 里加载真实的 `runtime/terminal.cjs`（假 `parentPort` 冒充宿主，
node-pty 是 N-API + 自带 prebuilds，Node 与 Electron 加载同一份二进制），真起一条 cmd 验输出与退出码。

新增插件记得把测试文件手动加进 `frontend/package.json` 的 `test` 枚举 —— 那是显式清单，漏了等于没写。
现状是**部分插件单测还没接进枚举**（如 `liquidGlassPlugin.test.ts`），所以「`npm test` 全绿」不等于插件都被验过；
接新插件时顺手把已有遗漏一起补齐，别继续加债。

插件验收要覆盖四件事，缺一项就等于没验：**能被装上**（构造成立）、**贡献真的生效**（槽位/命令/主题各自一条）、
**停用后完全回收**（样式节点、槽位条目、设置页 Tab、窗口、进程）、**产物与源码一致**（C-1…C-8）。
动效类插件再加一条：`prefers-reduced-motion` 生效时不得有常驻动画。


发布链路：内置插件必须**在 CI 里从源码重建**。

```bat
npm run plugins:pack        :: 内部先跑 plugins:build:check，再从源码打 zip
```

`plugins-dist/` 是 .gitignore 目录，干净 runner 上本来就不存在，而 electron-builder 的
`extraResources` 从 `../plugins-dist/builtin` 取 `*.zip`（外部分发包输出到 `../plugins-dist/market`）—— 少一步 plugins:pack，打出来的包一个内置插件都没有，
而所有闸门照样全绿。`release.yml` 在 electron-builder 之前显式跑它并核对 zip 非空；
`tests/pluginReleasePipeline.test.cjs` 守着这条链（含每个 `app:build*` 都必须经过 plugins:pack）。

### 14.1 没有源码仓库时能做什么

上面那些命令属于**宿主源码仓**：`npm`、`vite`、`tsx`、门禁脚本都装在那个仓里，
拿到的是安装包、手边只有 `%APPDATA%\LingXi\plugins` 的场景下，它们一条也跑不了。边界是这样的：

| 要做的事 | 仓库内 | 只有安装包 |
| --- | --- | --- |
| 写插件 | `src/*.ts` + `*.module.css`，构建出 `dist/` | 只能手写单文件 `index.js`（§1 兼容路线），入口 `frontend.main = "index.js"` |
| 样式隔离 | 构建期 CSS Modules 哈希 + C-3 门禁 | 自己 `ctx.styles.add(css, {scoped: true})`：**不含锚点的选择器会直接抛错**（运行时保障） |
| 产物契约 C-1…C-8 | `npm run plugins:check` | **没有**。等价自查：单文件 ESM、无 `import` / `require()` / `import()`、JS ≤ 5MB、CSS ≤ 1MB、无 `!important`、无 `--lx-*` 声明、`url()` 只用 `data:` 或 `#fragment` |
| 插件单测 | `tests/<插件>Plugin.test.ts` | **没有**。装进客户端手点一遍，控制台看 `[pluginHost]` 前缀日志（§15.2） |
| 打内置 zip | `npm run plugins:pack` | **没有**。内置身份由宿主打包流程授予，用户装进去的永远是第三方插件 |
| 槽位与 owner props | `src/extensions/points/*.ts` + `src/types/*Slots.ts` | 本文档 §6.3 的生成表就是它们的直接投影，字段全在里面，**不需要源码** |

所以「必须有源码仓库」这件事只对**随包内置插件**成立（它要求 `dist/` 产物过 C-1…C-8 且由 CI 从源码重建）。
第三方插件永远能用手写单文件做出来，代价是没有构建期门禁兜底，质量靠 §3.3 的自觉和 §15.2 的错误面板。

**无仓库时最容易踩的一条**：`ctx.styles.add(css, {scoped: true})` 只校验「每条选择器含 `[data-slot]` 或
`[data-lx-region]`」；锚点名字写错（比如写出宿主根本没有的 `[data-slot="sidebar-footerr"]`）照样过校验，
样式只是静默不生效 —— 这是「装了插件一点反应也没有」的头号原因。锚点清单以 §11.3 为准，
排查时在 DevTools 里 `document.querySelector('[data-slot="..."]')` 先确认节点存不存在。

---

## 15. 安装与调试

- 安装是**目录快照复制**到 `<userData>/plugins/<id>/`，不是软链。改仓库里的插件**不会**进入正在运行的应用。
  调试时用设置 → 插件 → 「从目录安装」重装，或把文件覆盖到快照目录后 停用 → 启用。
- 开发态 `userData` = `%APPDATA%\LingXi-development`，打包态 `%APPDATA%\LingXi`
  （目录名派生自 `package.json` 的 `name`；从旧版升级时 `electron/user-data-dir.cjs` 把旧目录
  `%APPDATA%\aether-agent-chat*` 直接改名接管过来，接管后旧名字不再存在）。
- 「重新扫描」只重读 manifest，不复制文件；`refreshFromSource` 需要快照里的 `.source.json`（老快照没有，会拒绝）。

### 15.1 「我改了代码但没生效」的排查顺序

1. `npm run plugins:build:check` 过了吗？C-7 就是专门拦「忘了 build」的。
2. 生效的是**快照**不是仓库目录：要么走「从目录安装」，要么直接覆盖 `<userData>/plugins/<id>/`。
3. 内置插件是 zip 解压到 `userData/plugins-builtin/<id>/`（按 sha256 判重解），改源码同样要重新 pack/装。
4. 改动若涉及**页面级副作用**（捕获监听、全局样式、注入的第三方脚本），停用插件不会解绑，**必须重启窗口/应用**。

### 15.2 插件出错时去哪儿看

- 渲染层异常被 `PluginErrorBoundary` 兜住，**不会白屏但也不会弹窗**：插件管理页会显示 `error`，
  同时 `ctx.events` 监听器抛错被降级成 `console.error('[pluginHost] 插件 <id> 事件监听异常: …')`。
- 加载失败（入口解析不到、语法错）落进 `installedPlugins` 的 `loadFailures`，管理页能看到失败原因；
  打开 DevTools 时注意插件模块是 Blob / `lx-plugin://` 来源，堆栈里的文件名不可点。
- 启停偏好落库在 `user_configs.plugin_prefs_json`（`{active, singleSelections}`），前端去抖 350ms 落盘；
  单槽位被谁占着看 `singleSelections`，不是看安装顺序。
- `globalThis.LingXi.hostApiVersion` 当前是 `'3'`，**只是暴露、没有校验**：别指望它兜兼容，破坏性改动只能靠插件自己适配。


---

## 16. 桌面悬浮窗口与托盘贡献（`contributes.windows` / `contributes.tray`）

需要独立桌面悬浮窗口（便签、计时器等）的插件可在 `manifest.json` 声明 `window` 权限与窗口规格，无需自己启动 Electron 进程：

```json
{
  "schemaVersion": 3,
  "id": "my-widget",
  "permissions": ["window", "storage"],
  "contributes": {
    "windows": [{
      "id": "float",
      "title": "悬浮挂件",
      "entry": "dist/window.js",
      "defaultVisible": false,
      "window": {
        "width": 360, "height": 540,
        "transparent": true, "frame": false, "focusable": false,
        "hasShadow": false, "resizable": false, "movable": false,
        "skipTaskbar": true, "alwaysOnTop": true,
        "placement": "bottom-right", "clickThrough": "manual"
      }
    }],
    "tray": [
      { "id": "toggle", "label": "显示挂件", "type": "checkbox", "target": "window:float" }
    ]
  }
}
```

- **窗口入口**：在 `src/window.ts` 导出 `activateWindow(ctx)`，`plugins:build` 会自动编译为 `dist/window.js` 与 `dist/window.css`；窗口页由宿主 `plugin-window.html` 通过 `lx-plugin://` 加载。
- **窗口能力（`ctx.window`）**：提供 `show` / `hide` / `toggle` / `isVisible`、`setClickThrough(ignore, { forward })`、`setPosition` / `getBounds` / `beginDrag` / `endDrag` / `animateTo`、`onCursor`（多窗口共享采样器，全部隐藏自动停表）、`onCommand`、`onVisibilityChange`、`openContextMenu`。
- **安全与配额**：`window` 为安装期强确认权限；单插件最多 4 窗、全局最多 8 窗；宽高上限 1200×1200，禁止自定义 `webPreferences` 或全屏；内置插件不得声明 `defaultVisible: true`；`contributes.tray` 引用 `window:<id>` 时必须在 `contributes.windows` 中先声明；停用或卸载时宿主自动销毁全部窗口与托盘项（位置状态保留于 `<userData>/plugin-window-state/`）。
