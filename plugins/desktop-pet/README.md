# Desktop Pet 插件（`plugins/desktop-pet`）

独立外部分发的桌面宠物插件，基于宿主通用多窗口能力（`contributes.windows` / `contributes.tray` / `ctx.window`）运行。

## 构建与打包

在 `frontend/` 目录执行：

```bash
npm run plugins:build -- --filter desktop-pet
npm run plugins:check
npm run plugins:pack
```

打包产物输出至 `plugins-dist/market/desktop-pet.zip`（自动排除 `art/`、`src/`、`tests/`、`scripts/`），**不随主应用安装包分发**。

## 门禁与单测

在 `plugins/desktop-pet/` 目录执行：

```bash
npm run gate
npm test
npm run test:mutate   # 变异自查：改坏关键判据，确认对应用例真的会红
```

`npm run test:mutate` 逐个注入 15 个变异体（几何钳制、图层合成、资源基址、平台白名单等），
每个都要求「先红后绿」；它由 `plugin-ci.yml` 的「变异自查」步骤在每次改动后兜住，
所以新增判据时要在脚本里补一条对应变异体，否则新判据等于没被守。

## 视觉与真机验收

插件化后没有 dev server，原来靠它截图的视觉基线（`guard:pet:face`）无法照搬。
结论：**降级为人工验收**，不接 CDP 截图重做——CDP 方案要求 CI runner 有图形会话，
而插件页的 Live2D 渲染依赖 GPU 合成，headless 下截图与真机不一致，守不住它要守的东西。
人工验收口径见下，改窗口或美术后必须重跑一遍。

在 `frontend/` 目录执行（需要桌面会话，不进 CI）：

```bash
npx electron scripts/plugin-window-smoke.cjs
```

脚本断言 13 项并打印 3 步人工核对。**已核对的结论**：

- 无边框 + 透明 + 置顶到 `screen-saver` 层 + 不抢焦点 + 不占任务栏 + 一开始就穿透，13/13 通过；
- 声明尺寸会多出 2~4px：Windows 给无边框透明窗口补了一圈不可见的非客户区边界
  （实测声明 240x360 得到 244x360），所以断言按「误差 ≤4px」+「页面 `innerWidth/innerHeight`
  与窗口一致」两条判，不做等值断言；`useContentSize: true` 对这里没有任何影响（实测同值）；
- `forward` 计数只有在鼠标真在窗口上方移动时才增长，脚本打印计数供人工确认：
  把鼠标移过圆点上方，计数应从 0 变大，同时点击应落到下层应用。

窗口里出现坏图、只有半张脸或底色不透时，用资产探针而不是肉眼猜：

```bash
npx electron scripts/plugin-window-assets-probe.cjs            # 默认查仓库内 plugins/desktop-pet
npx electron scripts/plugin-window-assets-probe.cjs "<安装副本目录>"  # 对比 userData 下那份
```

它按宿主的真实链路加载容器页（`lx-plugin://` 协议 + 同一个 preload + 同样的查询参数），
逐张打印 `<img>` 的 src / naturalSize / rect、body 与 html 的计算背景色、样式表与失败请求。
判据是「坏图 0、失败请求 0」。一轮实测发现过的真实缺陷：分层图 URL 直接信任清单里的
绝对地址，迁移后 `lxa://` 前缀整片 404（8 张 layer 全坏）；运动事实载荷字段名与消费者
不一致，跟随漫游时每 32ms 被丢弃一条。

## 安装与卸载

1. 打开桌面端「设置 → 插件」，点击「从 zip 安装」选择 `desktop-pet.zip`（或「从目录安装」选择 `plugins/desktop-pet`）。
2. 在权限确认弹窗中确认 `window` 权限（「可创建置顶悬浮窗口并读取光标位置」）。
3. 启用后可通过系统托盘「显示桌宠」开关显隐，或右键桌宠打开菜单切换「跟随鼠标」「自由漫游」「关闭桌宠」。
4. 停用或卸载时，宿主会自动销毁桌宠窗口并移除托盘菜单项。
