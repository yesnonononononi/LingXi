# 第三方运行时声明 · Glide

本目录是 LingXi「项目页面设计预览」阶段二编辑通道所使用的 **Glide 运行时**的落盘声明。
这里只有 `package.json` / `package-lock.json` / `NOTICE.md` / `PATCHES.md` / `LICENSE` 入库，
`node_modules/`（约数百 MB）不入库，由 `node scripts/build-glide-runtime.mjs` 复现。

## 上游身份

| 项 | 值 |
| --- | --- |
| npm 包名 | `@srivarsank/glide` |
| 版本（精确钉死，不带 `^`） | **1.1.2** |
| 上游仓库 | https://github.com/SrivarsanK/Glide |
| 上游 pin 提交 | `c4d559a8e102087c2c984bcc640d7b207dfcac08` |
| tarball 地址 | https://registry.npmjs.org/@srivarsank/glide/-/glide-1.1.2.tgz |
| tarball sha512（`dist.integrity`） | `sha512-PpwZn55NnPDP9qDH+djCSyeq5PYV7ujcndYKTHBBtUwEL+MS5wiu7YgqmPJyJv6Qdb8bwRjkVPJlatnskEl1NQ==` |
| 许可证 | **Apache-2.0**（原文见本目录 `LICENSE`） |
| 拉取日期（安装并校验 integrity） | 2026-11-08 |
| 本机安装所用命令 | `npm install --omit=dev --no-audit --no-fund`（首次生成 lock）；复现用 `npm ci --omit=dev` |

## 为什么装在这一棵独立树里

- 上游依赖里带 `vite@^6`、`svelte@^5`、`@vue/compiler-sfc@^3`；主前端是 `vite@7`。
  混在一棵 `node_modules` 里会互相要求不兼容的解析结果，所以 `frontend/package.json` 的依赖里
  **不出现** `@srivarsank/glide`，它只活在本目录。
- 上游编辑器通过 `createRequire().resolve()` 按包名读取运行时静态资源
  （`packages/server/src/editor-assets.ts`）：`lucide`、`@fontsource/inter`。
  它们在上游是普通 `dependencies`，`--omit=dev` 一样会装上；`build-glide-runtime.mjs` 会显式断言二者可解析。

## 使用与分发

- 开发态运行时路径：`frontend/build/glide/node_modules/@srivarsank/glide/dist/cli.js`
- 打包态：`process.resourcesPath/glide/node_modules/@srivarsank/glide/dist/cli.js`
  （由 `frontend/package.json` 的 `build.extraResources` 追加 `{from: 'build/glide', to: 'glide'}` 提供）
- 进程启动：`process.execPath` + `ELECTRON_RUN_AS_NODE=1` 跑上面那个 ESM `cli.js`，
  **不依赖用户机器上装了 Node**。

## 升级步骤（硬性，缺一步不许发版）

1. 改本目录 `package.json` 里的版本号 → `npm install --omit=dev` → 生成新 `package-lock.json`。
2. `npm view @srivarsank/glide@<ver> dist.integrity`，把新 sha512 写回本文件。
3. `node scripts/build-glide-runtime.mjs`（打印新 integrity 与自检结果）。
4. 复跑 `npm run test:project-page`，并**必须**复跑「两层 iframe 加载 + 写回磁盘差异」两条真机用例；
   上游任何升级都会影响这两条，只看单测绿是不够的。
