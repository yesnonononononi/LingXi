# 插件构建模板（`_template`）

带构建链的插件样板。**目录名以下划线开头**：宿主要求 `manifest.id` 等于安装目录名，而 manifest id 不合法（下划线不在 `^[a-z0-9](?:[a-z0-9.-]{0,61}[a-z0-9])?$` 里），所以它即使被误装进 `<userData>/plugins/` 也不会出现在插件列表里。

## 结构

```
_template/
  manifest.json        frontend.main   = dist/index.js
                       frontend.styles = dist/index.css   ← 宿主据此注入样式
  src/
    index.ts           插件入口（单文件 ESM，无外部 import）
    template.module.css  CSS Modules，构建期哈希
    css-modules.d.ts   *.module.css / *?inline 的类型声明
  dist/                构建产物（不要手改）
```

## 构建

```bat
cd /d D:\Code\LingXi\frontend
npm run plugins:build                 :: 构建全部插件
npm run plugins:build:check           :: 校验产物符合契约 + 与源码哈希一致
```

配置全部内联在 `frontend/scripts/plugin-build.mjs`，插件目录**没有** `vite.config.ts`、**没有** `node_modules`。

## 产物契约（违反任一条，`plugins:build:check` 直接红）

| 约束 | 说明 |
| --- | --- |
| 单 chunk、无 `import`/`require` | 宿主用 Blob/data URL 执行，外部 import 解析不到 |
| JS ≤ 5 MB、CSS ≤ 1 MB | 宿主入口上限 `MAX_ENTRY_BYTES` |
| CSS 只许哈希类名 | 裸类名（`.card{}`）说明 CSS Modules 没生效，会污染宿主 |
| CSS 不得声明 `--lx-*` | 令牌真源归宿主主题服务；插件只能**消费** |
| CSS 不得出现 `!important` | 层叠战争禁止，改宿主外观请用槽位 |
| `url()` 只许 `data:` / `#fragment` | CSS 从 data URL 加载，相对路径必裂图 |

## 拷贝这份模板时改什么

1. `manifest.json` 的 `id` / `name` / `version` / `description`；
2. `src/index.ts` 里的槽位贡献（`ctx.slots.contribute` / `registerSettingsTab` …）；
3. `src/template.module.css` 改名成你的模块名（记得同步 import）。

## 设置页 Tab 的字段名

`ctx.registerSettingsTab({id, title, component, iconPath?, order?})`：`id` 在插件内唯一（宿主拼成 `plugin:<插件 id>:<id>` 当 Tab 键），
导航条显示 `title`，图标画 `iconPath`（24x24 描边 path），`order` 决定排在内置 Tab 之后的先后。

别写成 `{key, label}`：那是槽位条目的字段名，注册表这条 API 只认 `{id, title}`，串了会注册出 `id`/`title` 为 `undefined` 的 Tab。
设置页**没有**槽位入口（`settings.section` 已下线），`registerSettingsTab` 是唯一的 Tab 贡献方式。

## 两条约定（完整说明见 `plugins/README.md`）

- **配置值走自定义变量**：圆角、透明度、调色板这些进不了 CSS Modules，挂成 `--<插件缩写>-*`
  （如 `--lg-*` / `--cc-*` / `--we-*`）在根元素上，CSS 里 `var()` 消费。**别声明 `--lx-*`**，那是宿主令牌。
- **资源用 `import x from '../assets/x.svg?inline'`**：构建期内联成 data URL。CSS 里写相对 `url()`
  会因为「CSS 从 data URL 加载、没有基准路径」而裂图，门禁 C-6 也会红。
- 改了 `src/` 一定要 `npm run plugins:build`，否则门禁 C-7（源哈希）红，插件单测也会按旧产物跑。
