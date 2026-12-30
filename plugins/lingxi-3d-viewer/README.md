# 3D 模型（lingxi-3d-viewer）

在**右侧预览面板**里交互查看与轻量编辑 3D 模型（GLB / GLTF / FBX / OBJ / STL）。纯前端：three.js 构建期内联进 `dist/index.js`，不依赖后端，也不需要 Node 子进程。

## 它是什么、不是什么

- **不是建模软件**：只做视角观察、节点变换（移动/旋转/缩放）、材质四项（颜色/金属度/粗糙度/不透明度）、显隐与动画播放；没有拓扑编辑、没有 UV、没有骨骼编辑。
- **不落盘**：不写回工作区文件。「导出 GLB」走宿主 `ctx.system.saveFile`（桌面端弹系统保存对话框），文件位置由用户选。
- **读文件走受控桥**：`ctx.workspace.readBinaryFile` 复用主进程附件接口的路径白名单与 20MB 上限；读不到就提示用户拖入或手动打开本地文件。
- **切标签不丢状态**：视口挂在 `preview.panel.overlay` 常驻层并用 `v-show` 控显隐，WebGL 上下文、撤销栈与编辑结果跨标签保留。

## 快捷键（焦点不在输入框时生效）

| 动作 | 键 |
| --- | --- |
| 选择 / 移动 / 旋转 / 缩放 | Q / W / E / R |
| 重置视角 | F |
| 撤销 / 重做 | Ctrl+Z / Ctrl+Y（Shift+Ctrl+Z 也可重做） |

## 结构

| 位置 | 干什么 |
| --- | --- |
| `manifest.json` | 内置（`builtin: true`）+ 包形态；声明 `storage` / `slots` 权限 |
| `src/index.ts` | 注册常驻层、内容认领、新标签页卡片与 `/3d` 命令 |
| `src/claim.ts` | `preview.panel.content` 链式槽位的纯选择器（未命中必须返回 `null`） |
| `src/host.ts` | 插件上下文句柄、扩展名判定与标签创建 |
| `src/sceneRenderer.ts` | WebGL 上下文、相机、灯光、环境、网格、轨道与变换控件，按需帧调度 |
| `src/modelIo.ts` | 五种格式解析、落地对齐、资源释放与统计 |
| `src/editHistory.ts` | 撤销/重做栈与变换、材质快照比较 |
| `src/modelEngine.ts` | 编排层：加载、选取、材质编辑、动画、导出与快照 |
| `src/ModelViewport.vue` | 工具栏、空态、拖拽落盘、检查器与键盘交互 |
| `src/i18n.ts` | 复用宿主 `globalThis.LingXi.i18n.t()`，未挂载宿主时回退本文件的中文兜底表 |

## 启动开销

three.js 内联进单文件产物（`dist/index.js` 约 1.38MB，CSS 约 10KB），而内置插件默认启用：
模块加载（含 three 与五个 loader 的求值）实测中位数 **≈ 32ms**（Node 22，本机，`import()` 五次取中位）。
产物契约要求单 chunk（`inlineDynamicImports`），所以「把 three 改成动态 `import()` 只在用到时再求值」实测无效：
打出来的产物仍在模块加载期求值（导入耗时 33.8ms，three 的多次实例化警告依旧在 import 时打出）。

## 构建与验收

```powershell
cd frontend
npm run plugins:build -- --filter lingxi-3d-viewer
npm run plugins:check
npx tsx --test tests/lingxi3dViewerPlugin.test.ts
npx vue-tsc -p tsconfig.plugins.json --noEmit
```
