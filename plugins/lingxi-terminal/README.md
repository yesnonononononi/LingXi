# 终端（lingxi-terminal）

在**右侧预览面板**里开一个交互式终端。底层由后端 `pty4j` 驱动，前后端通过全站统一的 WebSocket 鉴权链路（`POST /remote/ws-ticket` 换一次性票据 + `GET /ws/terminal?ws_ticket=...`）建立双工通道；前端插件本身不包含任何原生模块或 Node 子进程。

## 它是什么、不是什么

- **不是 Agent 沙箱**：命令以**后端运行用户权限**执行，跟后端 Agent 那条带 `/task/runtime` 审计的执行链没有关系，也不会有审计记录。
- 可多开：一页标签对应一条独立 WebSocket 连接和一个后端 PTY 进程，关掉哪页只结束那一页的会话；切走标签只是 `v-show` 隐掉，scrollback 不丢。
- 远程一致：连接局域网或 SSH 远端后端时，终端直接打开在远端宿主机上。
- 生命周期自动收尾：插件停用、页面卸载、设备撤销或后端停机都会自动关闭 WebSocket 并销毁对应 PTY 进程树。

## 快捷键

| 动作 | 默认键 | 作用范围 |
| --- | --- | --- |
| 打开/切换终端 | Mod + 反引号 | 全局，任何页面都能按 |

## 结构

| 位置 | 干什么 |
| --- | --- |
| `manifest.json` | 声明 `terminal` / `storage` / `slots` / `settings` 权限，无 `runtime` 与 `dependencies` |
| `src/index.ts` | 注册 `preview.panel.overlay` 常驻层、新标签页入口卡片、命令、快捷键与设置页 |
| `src/terminals.ts` | 终端标签的唯一口径（新建 / 幂等打开 / 注销 / 代码块命令派发） |
| `src/TerminalLayer.vue` | 面板常驻层：按标签渲染多个 `TerminalPane` 并按激活标签 `v-show` |
| `src/TerminalPane.vue` | xterm + FitAddon + ResizeObserver，通过 `ctx.terminal`（`listShells` / `connect`）与后端 `pty4j` 会话交互，并基于 `xterm.write` 回调回报信用流控 `ack` |

## 构建与验收

```powershell
cd frontend
npm run plugins:build -- --filter lingxi-terminal
npm run plugins:check
node --test tests/lingxiTerminalPlugin.test.ts tests/lingxiTerminalEnhancements.test.ts
```
