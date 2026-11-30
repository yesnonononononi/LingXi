# 插件编写指南（前端）

本文是**前端插件**的作者文档：怎么把一份插件写成宿主能加载、样式不外溢、能被门禁守住的样子。
后端插件（`backend` 段）不在本文范围。放在 `plugins/` 下是因为 `docs/` 整体不入库（`.gitignore` 明确忽略），
而这份文档必须跟代码一起走版本。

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
| 门禁 | `npm run plugins:build:check`（C-1…C-7） | 只有运行时严格模式校验 |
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
  runtime/               可选：插件自己的 node 入口（见 §5.3 / §5.4）
  deps/                  可选：插件自带的 node 依赖（见 §5.4，随 zip 分发）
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
  （见 §5.3），并且**必须在 `permissions` 里声明 `native`**，否则安装后调 `ctx.runtime.*` 一律报错。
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

---

## 3. 样式规则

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

## 4. 产物契约（C-1…C-7）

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

构建配置**只**在 `frontend/scripts/plugin-build.mjs`（Vite build API，配置内联）。
插件目录刻意没有 `vite.config.ts`、没有 `node_modules`、没有 `package.json`：配置就是产物契约，
散到每个插件里迟早被改坏，而改配置的人看不见门禁红。

---

## 5. 运行时能力速查

`activate(ctx)` / `apply(ctx)` 拿到的 `ctx`（按需增补，别假设全都存在）：

| 能力 | 用途 |
| --- | --- |
| `ctx.slots.contribute(name, {key, component, order?})` | 往槽位挂组件，返回 dispose |
| `ctx.registerSettingsTab({id, title, component, iconPath?, order?})` | 设置页加一个自己的 Tab（**设置页不走槽位**，只有这一条入口） |
| `ctx.theme.overrideTokens(tokens, layerKey)` | 覆盖语义令牌（明暗两值一起给） |
| `ctx.theme.getSnapshot()` / `subscribe(fn)` | 读主题快照（`scheme`）并跟随切换 |
| `ctx.styles.add(css, {key, scoped})` | 手写插件的样式注入入口 |
| `ctx.storage.get/set` | 插件私有配置（落 `plugin-data`） |
| `ctx.resolveAsset(rel)` | 取包内资源 data URL |
| `globalThis.LingXi.vue` | 唯一的 Vue 来源（`defineComponent` / `h` / `ref` / `computed` / `watch`） |
| `globalThis.LingXi.hostFs` | 受控本地文件能力（需目录授权 grant） |
| `ctx.previewTabs.open/update/close/closeAll` | 在右侧预览面板开自己的标签页（见下） |
| `ctx.theme.getTokensCss()` | 令牌表 CSS 原文（与宿主 `theme/tokens.css` 同字节），要整体注入产物时用 |
| `globalThis.LingXi.components.LxSelect` | 宿主通用下拉（主题/键盘/无障碍与宿主一致），只读白名单 |
| `globalThis.LingXi.components.LxInput` | 宿主通用输入框（无边框无焦点环的单一外观契约，`variant`/`size`/`multiline` 三个开关），只读白名单 |
| `ctx.workspace.writeDesignDocument({sessionId, path, content})` | 工作区落盘（主进程白名单：仅 `.lingxi/design/*.html`）。**仅内置受信插件** |
| `ctx.workspace.watchFile({sessionId, path}, onChange)` | 监听工作区文件，返回 `{content, dispose}`：Agent 改完自动重载靠它。**仅内置受信插件** |
| `ctx.designCanvas.onRequest(fn)` / `respond(payload)` | 应答主进程 `design_get_state` / `design_resolve_comment`。**仅内置受信插件** |
| `ctx.runtime.start/stop/request/on/onExit/status` | 插件自己的 node 进程（`utilityProcess`，**本机用户权限，不是沙箱**），见 §5.3 |

> **受信插件（内置）才有 `ctx.workspace` 与 `ctx.designCanvas`。** 判定来自宿主登记方（随包内置根），
> 不读 manifest——插件自称受信就等于自我授权写盘。第三方插件里这两个字段是 `undefined`，
> 用了要显式判空。停用插件时宿主会摘掉 IPC 订阅，插件不用（也不能）管。

### 5.1 内置（随包分发）插件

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
- 随仓入库的内置插件：`design-prototype`、`lingxi-terminal`（自带 node-pty，带 `runtime/` 与 `deps/`，看 §5.4）。
  主题/壁纸这类可外部迭代的插件（`claude-code-theme`、`liquid-glass-theme`、`wallpaper-engine`）**不入库**，
  在 `.gitignore` 里逐目录排除，按 §5.1 的 zip 机制单独分发与安装；本地若留了目录，开发态照旧能看到。

### 5.2 新标签页卡片接管（`preview/new-tab`）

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

#### 在右侧预览面板开自己的标签页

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
插件停用/卸载时宿主会回收你留下的标签（漏写 `closeAll` 也不会留孤儿），但别指望兜底。标签在标签条里的顺序、激活、关闭、面板宽度与动画都归宿主：你只管增改关。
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




### 覆盖宿主组件外观的前提：宿主要有锚点

插件 CSS 想命中宿主组件，宿主必须先留 `data-slot` 锚点（`data-lx-region` 是历史名字，严格模式仍接受，
但宿主现在只写 `data-slot`，别在新代码里用它）。宁可提需求让宿主补锚点，也不要靠 `.bg-zinc-200`
这类字面 class 去猜 —— 宿主做一次样式微调，你的选择器就静默失效，而且不会有任何报错。

已承诺的锚点（`frontend/tests/hostStyleAnchors.test.ts` 逐个守着，删了会变红）：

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
| 输入区 | `chat-input-shell`、`chat-input-card`、`chat-input-command-menu`、`chat-input-plus-menu`… |
| 会话与侧栏 | `sidebar`、`session-row`、`session-row-actions`、`workspace-tree`、`message-item`、`assistant-body`… |

写法约束：

- 锚点只描述「这是哪一块」，**不承载状态**。状态各有属性：页签用 `data-settings-content`，
  任务/步骤用 `data-status`。要按状态上样式就写 `[data-slot="checklist-step"][data-status="FAILED"]`。
- 一个元素只挂一个 `data-slot`。需要「大区域里的小块」就再挂一层，别用逗号式的复合名字。
- 可被槽位整体替换的组件（比如轮次底栏的默认实现 `MessageActionsBar`），容器锚点留在宿主，
  明细锚点留在默认实现里：你替换了默认实现，就自己补明细锚点，宿主只保证容器永远在。

---

### 5.3 node 运行时（`runtime.node` + `ctx.runtime`）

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

### 5.4 参考实现：`lingxi-terminal`（自带原生依赖 + 面板常驻层）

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

## 6. 命令与验收

```bat
cd /d D:\Code\LingXi\frontend
npm run plugins:build          :: 构建全部插件
npm run plugins:check          :: 只跑产物契约
npm run plugins:build:check    :: 构建 + 契约（提交前必跑）
```

插件单测（每个插件一份，文件名 `tests/<插件名>Plugin.test.ts`）是**唯一**能守住「产物真的能被宿主装上并回收」的看守：
视觉基线场景不加载第三方插件，`visual:components:check` 对插件是空条件，不要拿它当插件验收。

```bat
npx tsx --test tests/claudeCodePlugin.test.ts tests/liquidGlassPlugin.test.ts tests/wallpaperEnginePlugin.test.ts
node --test tests/lingxiTerminalPlugin.test.ts
```

`lingxiTerminalPlugin.test.ts` 额外在**普通 Node** 里加载真实的 `runtime/terminal.cjs`（假 `parentPort` 冒充宿主，
node-pty 是 N-API + 自带 prebuilds，Node 与 Electron 加载同一份二进制），真起一条 cmd 验输出与退出码。

新增插件记得把测试文件手动加进 `frontend/package.json` 的 `test` 枚举 —— 那是显式清单，漏了等于没写。

发布链路：内置插件必须**在 CI 里从源码重建**。

```bat
npm run plugins:pack        :: 内部先跑 plugins:build:check，再从源码打 zip
```

`plugins-dist/` 是 .gitignore 目录，干净 runner 上本来就不存在，而 electron-builder 的
`extraResources` 从 `../plugins-dist/builtin` 取 `*.zip`（外部分发包输出到 `../plugins-dist/market`）—— 少一步 plugins:pack，打出来的包一个内置插件都没有，
而所有闸门照样全绿。`release.yml` 在 electron-builder 之前显式跑它并核对 zip 非空；
`tests/pluginReleasePipeline.test.cjs` 守着这条链（含每个 `app:build*` 都必须经过 plugins:pack）。

---

## 7. 安装与调试

- 安装是**目录快照复制**到 `<userData>/plugins/<id>/`，不是软链。改仓库里的插件**不会**进入正在运行的应用。
  调试时用设置 → 插件 → 「从目录安装」重装，或把文件覆盖到快照目录后 停用 → 启用。
- 开发态 `userData` = `%APPDATA%\aether-agent-chat-development`，打包态 `%APPDATA%\LX`。
- 「重新扫描」只重读 manifest，不复制文件；`refreshFromSource` 需要快照里的 `.source.json`（老快照没有，会拒绝）。

---

## 8. 桌面悬浮窗口与托盘贡献（`contributes.windows` / `contributes.tray`）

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
