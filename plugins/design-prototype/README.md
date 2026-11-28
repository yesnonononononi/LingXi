# 设计原型（插件版）

设计原型的**完整实现**：整块画布（选中 / 拖拽 / 改样式 / 批注 / 版本 / 变体 / 大纲 / 调参）
已经搬进插件，宿主侧不再保留设计标签、也不再有内置画布兜底。

> 宿主旧的 `components/chat/DesignCanvasPreview.vue` 及配套 composable / helpers 已删除，
> 唯一的实现在这里。宿主只留槽位与动作袋。

## 入口

| 入口 | 说明 |
| --- | --- |
| 新标签页「设计原型」卡片 | 插件贡献 `preview.newTab.cards`，点下用 `replaceKey` 顶掉空白页 |

斜杠命令面板不再提供设计原型入口（原先的「设计原型（插件）」命令已移除），
画布只从右侧预览面板的新标签页卡片进入。

## 它用到的宿主契约

| 能力 | 用途 |
| --- | --- |
| `preview.panel.content`（chain） | `select` 只认 `owner.tab.pluginId === 'design-prototype'`，常量对象避免重复重挂；内容区只放占位骨架 |
| `preview.panel.overlay`（list） | **画布本体挂这里**：内容区切走即卸载，挂常驻层才能保住未保存画稿与撤销栈 |
| `preview.newTab.cards`（list） | 新标签页入口卡片由插件声明，停用即消失 |
| `ctx.previewTabs.open/close/closeAll` | 每张画布一个标签 id（`canvas-N`），停用回收 |
| `ctx.workspace.writeDesignDocument` | 落盘 `.lingxi/design/*.html`（主进程白名单 + 原子写） |
| `ctx.workspace.watchFile` | Agent 改完文件自动重载，`dispose` 释放 watcher；变体方案文件只读一次也用它 |
| owner 上的 `ensureSession` | 无会话时先建真实会话，不造临时 ID |
| `owner.actions.sendToChat` | 把画布 HTML 交给对话 |
| `ctx.designCanvas.onRequest/respond` | 应答 `design_get_state` / `design_resolve_comment`，多开时只有激活标签应答 |
| `LingXi.i18n.t` | 文案复用宿主同一份字典（key 体系与宿主一致） |
| `LingXi.components.LxSelect` | 下拉复用宿主组件，不重写第二套外观 |
| `ctx.theme.getTokensCss()` | 设计令牌 CSS 原文，用于「注入项目令牌」；插件不 import 宿主源码 |

`ctx.workspace` 与 `ctx.designCanvas` **只有内置（受信）插件拿得到**，第三方插件里是 `undefined`。

## 目录

```
src/
  index.ts              装配：三个槽位
  designTabs.ts         画布标签的打开口径（id 分配、图标、data 形状）
  host.ts               ctx 的唯一持有处（activate 时绑定）
  contract.ts           插件消费的宿主契约子集（本地声明）
  DesignCanvasLayer.vue 常驻层：一页画布一个视图，按 activeTabKey 做 v-show
  DesignCanvasStage.vue 内容区占位骨架
  NewTabCard.vue        新标签页入口卡片
  canvas/               整块搬来的画布与纯逻辑（helpers / 3 个 composable / i18n / LxSelect 适配）
```

## 构建与验证

```bash
cd frontend
npm run plugins:build          # 产物写到 plugins/design-prototype/dist/
npm run plugins:check          # C-1…C-7 产物契约
npx tsx --test tests/designPrototypePlugin.test.ts tests/designCanvasEnhancements.test.ts
```

源码是 `.vue` 单文件组件：`plugin-build.mjs` 里装的是 `@vitejs/plugin-vue` 与宿主 Vue 替身，
`import ... from 'vue'` 被映射到 `globalThis.LingXi.vue`，**不会**各打一份 Vue。

样式必须写 `<style module>`：`<style scoped>` 生成的类名不带哈希，会被 C-3 拦下。
画布那 6 个视图的模板因此全部改成 `$style.x` 绑定；`is-*` 这类**拼出来的**状态类名要走
`useCssModule()` 现查哈希（`resolveStateClass` / `stateClass`），不能拼字符串。

第三方裸包按宿主的解析口径走：优先 `package.json` 的 `module`（ESM）入口，找不到才退回 `main`。
只认 `main` 会把 CJS 包装层打进产物，那句 `exports.default = X` 在函数对象上撞只读属性，一 import 就抛错。

## 本机试跑

开发态（`npm run app:dev`）内置根就是仓库 `plugins/`，**构建一次产物后直接启动即可**：

```bash
cd frontend
npm run plugins:build     # 改了 src 必须重建，否则跑的是旧 dist
npm run app:dev
```

产物缺失的目录会被 `plugins:list` 跳过（主进程日志：`内置插件跳过: id=…`）。
「改了源码忘了 build」由 C-7 产物门禁兜（`npm run plugins:check`，CI 已接入），不靠关掉加载来防。

要试别处的内置根（例如另一份打包产物），用 `set LINGXI_BUILTIN_PLUGINS_ROOT=<绝对路径>` 覆盖，
根目录下的 `<id>/manifest.json` + `dist/` 与已安装快照同构。

## 手动回归清单

多开两张画布切标签 → 编辑态与撤销栈都还在；保存 → 落盘 `.lingxi/design/`；
Agent 改文件 → 画布自动重载；发给 AI → 带截图与样式摘要；
`design_get_state` → 只有激活标签应答；停用插件 → 标签与卡片一起消失，工作区文件仍在。
