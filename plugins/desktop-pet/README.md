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
```

## 安装与卸载

1. 打开桌面端「设置 → 插件」，点击「从 zip 安装」选择 `desktop-pet.zip`（或「从目录安装」选择 `plugins/desktop-pet`）。
2. 在权限确认弹窗中确认 `window` 权限（「可创建置顶悬浮窗口并读取光标位置」）。
3. 启用后可通过系统托盘「显示桌宠」开关显隐，或右键桌宠打开菜单切换「跟随鼠标」「自由漫游」「关闭桌宠」。
4. 停用或卸载时，宿主会自动销毁桌宠窗口并移除托盘菜单项。
