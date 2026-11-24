# 设计原型（插件版）

设计原型的**插件化实现**（P1 精简版），用来验证「画布能完全活在插件里」这条链：
打开标签 → 编辑 HTML → 落盘到工作区 → 外部改动自动重载 → 发给 AI → 应答设计画布 MCP。

> 现在它和宿主里的完整画布**并存**：完整画布仍带选中/拖拽/批注/版本/变体/大纲，
> 这个插件只覆盖主链。P2 整块迁移之前，宿主的「设计原型」卡片仍归宿主画布。

## 入口

| 入口 | 说明 |
| --- | --- |
| 命令 `设计原型（插件）` | 斜杠命令面板打开画布标签 |
| 新标签页「设计原型」卡片 | 插件监听 `preview/new-tab` 接管，用 `replaceKey` 顶掉空白页 |

## 它用到的宿主契约

| 能力 | 用途 |
| --- | --- |
| `preview.panel.content`（chain） | `select` 只认 `owner.tab.pluginId === 'design-prototype'`，常量对象避免重复重挂 |
| `ctx.previewTabs.open/close` | 开自己的标签，停用回收 |
| `ctx.events.on('preview/new-tab')` | 返回 `true` 表示接管卡片 |
| `ctx.workspace.writeDesignDocument` | 落盘 `.lingxi/design/*.html`（主进程白名单 + 原子写） |
| `ctx.workspace.watchFile` | Agent 改完文件自动重载，`dispose` 释放 watcher |
| owner 上的 `ensureSession` | 无会话时先建真实会话，不造临时 ID |
| `owner.actions.sendToChat` | 把画布 HTML 交给对话 |
| `ctx.designCanvas.onRequest/respond` | 应答 `design_get_state` |

`ctx.workspace` 与 `ctx.designCanvas` **只有内置（受信）插件拿得到**，第三方插件里是 `undefined`。

## 构建与验证

```bash
cd frontend
npm run plugins:build          # 产物写到 plugins/design-prototype/dist/
npm run plugins:check          # C-1…C-7 产物契约
npx tsx --test tests/designPrototypePlugin.test.ts
```

源码是 `.vue` 单文件组件：`plugin-build.mjs` 里装的是 `@vitejs/plugin-vue` 与宿主 Vue 替身，
`import ... from 'vue'` 被映射到 `globalThis.LingXi.vue`，**不会**各打一份 Vue。
样式必须写 `<style module>`：`<style scoped>` 生成的类名不带哈希，会被 C-3 拦下。

## 本机试跑

内置插件只在打包态自动加载。开发态要试，指定一个已构建的根目录再启动客户端：

```bash
set LINGXI_BUILTIN_PLUGINS_ROOT=D:\Code\LingXi\plugins
```

（根目录下的 `<id>/manifest.json` + `dist/` 就是完整布局，与已安装快照同构。）
