# Glide 样板工程（glide-react-sample）

LingXi「项目页面设计预览」阶段二的**写入验收对象**：一个真实的 Vite + React + TS 工程。

为什么需要它：上游 Glide 1.1.2 的事务写入只接受 `.tsx/.jsx/.ts/.js`（`MutationService.resolveFile()`），
LingXi 自己的 Vue 前端**永远写不进去**（会回 `UNSUPPORTED_OPERATION`）。所以「改一次文字 + 改一个样式
并写回源码」这条验收必须落在一个 React 工程上。LingXi 的 Vue 前端继续做「可选中、属性面板可用、写入被拒」
的只读对照。

## 硬约束（不要破坏）

- 本目录**不参与** LingXi 主前端：不进 `frontend/package.json` 依赖、不进 `vue-tsc -b` / `npm run build`、
  不进 Electron `build.files` 白名单。它有自己的 `package.json` 与 `node_modules`。
- 端口固定 `5199` 且 `strictPort`。Glide 的 `targetPort` 必须与地址里的端口一致，否则代理会打到空端口。
- Glide 的源码标记插件只在这里接，只在 `LINGXI_GLIDE_SAMPLE=1` 时接。

## 启动

```bat
cd /d D:\Code\LingXi\frontend\samples\glide-react-sample
npm install                 :: 首次（独立依赖树，约 1 分钟）

:: 普通开发（无源码标记，元素上不会出现 data-gl-source）
npx vite --port 5199 --strictPort

:: 带 Glide 源码标记（需要 Glide 运行时可解析，见下）
set LINGXI_GLIDE_SAMPLE=1
npx vite --port 5199 --strictPort
```

`data-gl-source` 校验：带开关启动后，页面里任意可编辑元素应带
`data-gl-source="src/App.tsx:行:列"`，可以直接查响应：

```bat
curl -s http://localhost:5199/src/App.tsx | findstr /c:"data-gl-source"
```

不带开关时同一条命令**没有输出**——这就是「不污染普通 dev」的证据。

### 让标记插件真的可用

插件来自**仓库里钉死的那一份 Glide 运行时**，样板工程自己不用装 Glide：

```bat
cd /d D:\Code\LingXi\frontend
node scripts\build-glide-runtime.mjs      :: 产出 build/glide（幂等）
```

`vite.config.ts` 按这个顺序解析，用的哪一个会打进 dev server 日志：

1. `frontend/build/glide/node_modules/@srivarsank/glide/dist/vite-plugin.js`（首选，`npm run glide:runtime` 产出）
2. 裸包名 `@srivarsank/glide/vite-plugin`（只有本目录自己装了才走得通）

所以 `package.json` / `package-lock.json` 与本插件无关 —— 不会出现「锁文件里有、依赖里没有」的漂移，
也不会为了一次验收在样板工程里多养一份 113 包的副作用副本。

插件不可用时 `vite.config.ts` 只 `console.warn` 并继续启动（降级为**可浏览、不可写入**），
不会阻断 dev server —— 这是设计要求，不是 bug。

## 已知副作用

1. **`glide-components.json`**：Glide 服务启动时会把组件注册表写到**它的 cwd**（= 本目录），
   并在运行期间持续重写。由 LingXi 的 `GlideServiceManager` 负责回收：
   启动前不存在 ⇒ 停止后删除；本来就有 ⇒ 保留。**手工单独跑 Glide 时请自己删掉它。**
2. **`.glide-*.tmp`**：上游写盘用「同目录临时文件 + rename」，进程被强杀时可能残留，
   停止流程会检查并报出来。
3. 带 `LINGXI_GLIDE_SAMPLE=1` 时上游插件会给本 dev server 加 `cors: true` 并剥掉 framing 头。
   只影响本样板工程，不影响 LingXi 主前端。

## 验收后如何复原

写回验收会真实修改 `src/App.tsx` / `src/components/Card.tsx`。验完必须复原，
否则工作树里会混入「不像代码改动」的差异：

```bat
cd /d D:\Code\LingXi
git -C .lingxi\work\project-page-phase2 checkout -- frontend/samples/glide-react-sample
:: 或者只还原两个被改过的文件
git -C .lingxi\work\project-page-phase2 checkout -- frontend/samples/glide-react-sample/src/App.tsx frontend/samples/glide-react-sample/src/components/Card.tsx
```

复原依据要留证据（设计 §D6）：改动前后各存一份文件内容或 `git diff` 片段，
放进 `frontend/node_modules/.tmp/glide-phase2/`。

## 页面结构（就是验收的操作对象）

| 位置 | 文件 | 可做什么 |
| --- | --- | --- |
| 大标题「项目页面设计预览 · 样板工程」 | `src/App.tsx` | 改文字 |
| 根容器 `borderRadius: '18px'` | `src/App.tsx` | 改圆角 |
| 「点我加一」按钮 + 计数 | `src/App.tsx` | 交互状态，证明是真跑的应用 |
| 两张卡片的标题/说明/圆角 | `src/components/Card.tsx` | 改文字、改圆角（第二层组件） |
