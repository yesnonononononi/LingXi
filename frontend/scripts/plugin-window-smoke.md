# 插件悬浮窗口人工冒烟清单

OS 级窗口属性（透明合成、点击穿透、不抢焦点、置顶、不占任务栏）在 Tauri 里写在 Rust
`src-tauri/src/plugin_windows.rs` 的窗口创建链上，前端与探针都**回读不到**；鼠标事件是否真的
穿透给下层应用更是只有肉眼能判。因此这条链路分成两半：

| 覆盖 | 手段 | 位置 |
| --- | --- | --- |
| 窗口属性默认值与创建即穿透 | 静态契约守卫，`node --test` 可跑 | `frontend/tests/pluginWindowContract.test.cjs` |
| 资产 / 渲染链路 | 连真机应用 WebView2 的 CDP 探针 | `frontend/scripts/plugin-window-assets-probe.mjs` |
| 透明合成与穿透 | **本清单（人工三步）** | 本文件 |

## 三步人工核对

启动环境（PowerShell，在 `frontend` 目录）：

```powershell
$env:WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS='--remote-debugging-port=9222'
npm run app:dev
```

打开任一声明悬浮窗口的插件窗口（托盘图标或插件面板入口），然后逐条确认：

1. **透明合成**：窗口里只有插件自己画的内容可见，其余区域能透出下方桌面/窗口 —— 不是一块
   黑底或白底的矩形。
2. **点击穿透**：把鼠标移到内容之外的透明区域点击，事件落到下层应用（例如点中背后的桌面图标
   或编辑器），而不是被本窗口吃掉；移到内容上点击时本窗口正常响应。
3. **不抢焦点 + 置顶**：窗口显示时焦点仍留在你正在用的应用（输入框光标没被抢走）；切换到其它
   窗口时插件窗口仍浮在最上层，且任务栏里没有它的一格。

## 资产 / 渲染链路

```powershell
node scripts/plugin-window-assets-probe.mjs --plugin <插件 id> [--window float] [--port 9222]
```

探针挂在真机 WebView2 上、走真实的 `lx-plugin://` 协议，输出每个 `<img>` 的加载结果、body/html
计算背景色、样式表与协议报错；坏图或 `lx-plugin` 请求失败时退出码 1，找不到窗口 target 退出码 2。
