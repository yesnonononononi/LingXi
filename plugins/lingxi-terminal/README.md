# 终端（lingxi-terminal）

在**右侧预览面板**里开一个本机终端。三选一的 shell：PowerShell 7 / Windows PowerShell / 命令提示符，
在终端面板头部（状态点旁边）的下拉里换，默认取第一个可用的。

## 它是什么、不是什么

- **不是 Agent 沙箱**：命令以**你自己的用户权限**在本机执行，跟后端 Agent 那条带 `/task/runtime` 审计的执行链
  没有关系，也不会有审计记录。这句告知落在插件清单的 `description` 里（设置 → 插件 → 内置插件，
  卡片上会显示），面板头部不再挂徽标。
- 可多开：一页标签一条 pty，标签开几个就有几个独立 shell，关掉哪页只结束那一页的会话。
  终端标签不复用 id（`terminals.ts` 按 `t1`/`t2`… 递增分配），所以已有终端在跑时仍能从新标签页
  再开一页；`TerminalLayer` 按标签逐个渲染 `TerminalPane`，切走只是 `v-show` 隐掉，scrollback 不丢。
- 终端进程只在插件启用期间存在：停用、卸载、覆盖安装、窗口关闭都会停掉 `utilityProcess` 与它名下的 pty。

## 快捷键

| 动作 | 默认键 | 作用范围 |
| --- | --- | --- |
| 打开/切换终端 | Mod + 反引号（键盘左上角那颗） | 全局，任何页面都能按 |

键位只是默认值：设置 → 个性设置 → 快捷键 → terminal 分组里能改，改完立即生效，不需要重装插件。
终端已打开时再按一次只是切回该标签（openTerminal 幂等：切回最近打开的那一页，不叠出第二条 pty）。
**要多开一页**就点新标签页里的「终端」卡片，那一路走 `createTerminal`，每页各占一个独立标签 id。

## 结构

| 位置 | 干什么 |
| --- | --- |
| `runtime/terminal.cjs` | node 侧：node-pty 驱动。方法 `shells.list` / `pty.spawn` / `pty.write` / `pty.resize` / `pty.kill`，事件 `pty.data` / `pty.exit` / `ready` |
| `deps/` | vendored `node-pty@1.1.0`（已裁剪：只留 `lib/` + win32-x64/darwin prebuilds），随 zip 分发 |
| `src/index.ts` | 注册 `preview.panel.overlay` 常驻层、新标签页入口卡片、命令 `lingxi-terminal.open`，运行时注入 xterm CSS |
| `src/terminals.ts` | 终端标签的唯一口径：`createTerminal` 新建（卡片走这条）、`openTerminal` 幂等打开/切换（命令与快捷键走这条），`releaseTerminal` 由 pane 卸载时注销台账 |
| `src/NewTabCard.vue` | 新标签页工具区的「终端」卡片，与「设计原型」并排 |
| `src/TerminalPane.vue` | xterm + FitAddon + ResizeObserver，管所在那一页的 pty 生命周期、主题令牌与头部的 shell 下拉；卸载时 kill pty 并从终端台账摘掉自己的标签 id |
| `src/TerminalLayer.vue` | 面板里的承载层：有几页终端就渲染几个 pane，按激活标签 `v-show` |
| `src/xtermTheme.ts` | 把宿主主题令牌翻译成 xterm 主题 |
| `src/lxSelect.ts` | 取宿主 `globalThis.LingXi.components.LxSelect`，下拉外观/键盘/aria 与全站一致，插件不重写一份 |

## 构建与验收

```bat
cd /d D:\Code\LingXi\frontend
npm run plugins:build -- --filter lingxi-terminal
npm run plugins:check
node --test tests/lingxiTerminalPlugin.test.ts
npm run plugins:pack -- --filter lingxi-terminal
```

升级 node-pty：改 `manifest.json` 的 `dependencies`、`deps/package.json` 的版本，
在 `deps/` 下 `npm install node-pty@x.y.z` 再 `node prune.cjs`，最后 `plugins:build:check`。

## 已知的上游噪声

用户敲 `exit` 让 shell 自然退出时，node-pty 不会自己释放 conpty 的 socket，所以 `onExit` 里补了一次
`child.kill()`。这次 kill 会 fork 一个 `conpty_console_list_agent` 去找残留子进程，pid 已经没了的时候
它在 stderr 打一段 `AttachConsole failed` 的栈 —— 是 node-pty 自己的诊断输出，不影响终端回收。
