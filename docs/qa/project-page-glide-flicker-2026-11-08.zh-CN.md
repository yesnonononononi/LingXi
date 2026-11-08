# Glide 画布闪烁：验收与根因记录

日期：2026-11-08。对象：`feature/project-page-designer-phase2` 工作树的 Electron 演示客户端，Glide 1.1.2，用户项目服务 `http://localhost:5199/`。

## 结论

现场黑白闪烁来自内部 iframe 的无限重载。根因是宿主错误地把内部项目页面的加载完成事件报告成编辑器加载完成，触发重复地址预填。现已完善主进程归因并增加同代预填去重，重启演示客户端后现场稳定性和相关交互通过。

本次仅签收闪烁修复及相关回归，不据此签收阶段二全部能力。工作树已有的开发服务 HMR 配置、样板源码和诊断用硬编码目录不属于本次新增改动，也未被清理或一并提交。

## 根因与现场证据

Glide 外壳为 `http://127.0.0.1:7800/`，内部项目页为 `http://127.0.0.1:7800/__glide_proxy__/`。二者同源，不能只靠 origin 区分。

已有未提交补丁按代理路径区分了导航开始事件，但 `did-frame-finish-load` 仍忽略事件携带的 `frameProcessId` / `frameRoutingId`，遍历 frame 时优先返回编辑器外壳。结果为：

```text
内部项目页加载完成
  → 扫描 frame，优先返回编辑器
  → 宿主上报 did-finish-load / editor
  → useGlideEditor 调用 runPrefill
  → glide:prefill 在编辑器中执行 loadApp
  → 内部项目页重新导航
  → 再次错误上报 editor，循环继续
```

修复前的连续观测：4.5 秒中 `loadApp` 调用 126 次、Document 请求 126 次、导航完成 125 次。调用栈来自主进程预填脚本，不是 Vite 客户端发起的 reload。

主窗口收到的事件反复交替为：

```text
did-start-loading / page   / http://127.0.0.1:7800/__glide_proxy__/
did-finish-load   / editor / http://127.0.0.1:7800/
```

临时阻断重复 `loadApp` 调用后，3.5 秒内自动 Document 请求为 0，形成因果对照。该临时探针仅存在于旧窗口的运行时；停止 Glide 并重启演示客户端后已消失，没有写入上游产物。

本轮无需调整 GPU、硬件加速或配色。现有样板已带 HMR 端口配置，本轮没有撤销它，也不把本结论外推为任意 Vite 项目均已解决热更新代理问题。

## 修复范围

- `frontend/electron/project-page-preview.cjs`：沿用已有代理路径归类修正，补充路径边界；完成事件按进程 ID 与 routing ID 找到实际触发的 frame。未知、已销毁、无身份或不属于当前目标的 frame 不借用编辑器身份回报。
- `frontend/src/composables/useGlideEditor.ts`：同一 generation 的初始化预填只执行一次，在途请求也去重；显式重试换代后仍可初始化新编辑器。
- `frontend/tests/projectPagePreviewMain.test.cjs`：增加同源嵌套 frame、相同 routing ID / 不同进程、无关或已销毁 frame、直接浏览回归。
- `frontend/tests/glideEditor.test.ts`：增加预填在途重复事件、成功后重复事件、换代后重新初始化回归。
- `frontend/tests/glidePhase2.driver.cjs`：真实内层加载后必须进入 `editing`；初始化导航稳定后连续观察 2 秒，断言无额外导航且 `performance.timeOrigin` 不变，再验证元素选择和属性面板。旧连接测试同步采用实际可用状态 `editing`。

## 验证结果

| 验证 | 结果 |
| --- | --- |
| `node --test tests/projectPagePreviewMain.test.cjs` | 10 项通过；新增归因用例修复前 2 项失败 |
| `npx tsx --test tests/glideEditor.test.ts tests/projectPagePreview.test.ts` | 39 项通过；重复预填回归修复前失败 |
| `node --test tests/glideService.test.cjs` | 33 项通过 |
| `npx vue-tsc -b` | 通过 |
| `npx electron tests/projectPagePreview.smoke.cjs` | 真实渲染、点击、输入、滚动、路由、保活、最大化、重新加载、失败反馈通过 |
| `glidePhase2.driver.cjs --sections=2` | 真实面板、preload、IPC、Glide 服务与现有 5199 样板通过；测试后端仅提供会话到样板目录的测试映射 |
| 非等价变异 | 仅在模块加载时移除进程 ID 匹配，保留 routing ID 匹配；同 routing ID、不同进程的回归立即失败。未改动磁盘上的实现 |
| 重启后的实际演示窗口 | 主动刷新正对照记录到 1 次 Document 请求；随后 8 秒观测 0 次自动 Document 请求、0 次导航，宿主处于 `editing` |
| 实际窗口元素检查 | 16 个源码标记元素；按钮可从 Layers 选中，文字及圆角属性正确显示 |

稳定性回归允许有界的初始化导航：Glide 可能先加载默认页，再载入预填的深层路由。驱动先要求连续 1 秒稳定，且总等待不超过 10 秒，再观察 2 秒；无限重载不能通过该等待。首次未区分初始化导航时捕获了 1 次启动导航，调整判据后通过，不是取消稳定性断言。

## 仍未签收的事项

1. 工作树原有 `glide-service.cjs` 把 cwd 临时硬编码为样板目录。这不是多项目可用的正式方案，本次未改动或提交；正式接入仍需真实项目根解析。
2. 本次执行 `glideEditor.smoke.cjs --gate-only`：编辑器可嵌入、对照端口仍被拒绝、frame 无 Node 能力的检查通过，但收尾要求样板目录不存在 `glide-components.json`，现场已有该文件，因此最终退出码为 1。文件可能由当前运行的演示服务维护，不能为跑绿删除；测试需隔离目录并区分既有文件与本次创建的文件。
3. 本轮未重新验收全部源码写入、撤销及 Agent 协作能力，未覆盖安装版打包链路。

## 本地证据

- 修复前导航与调用摘要：`.run/glide-flicker-audit-20261108/before.json`。
- 修复后稳定性、状态与元素检查：`.run/glide-flicker-audit-20261108/after.json`。
- 修复后实际窗口截图：`.run/glide-flicker-audit-20261108/after.png`。
- Electron 回归结果及截图：`frontend/node_modules/.tmp/glide-flicker-regression/result.json` 与同目录 `artifacts/`。

以上为当前工作树的本地验收产物，不随代码提交；源代码修复和本报告单独提交。
