# Glide 运行时补丁记录

## 当前状态：**零源码补丁**

本阶段采用设计文档 §1.4 的 **B 方案**：直接使用 npm 发布产物 `@srivarsank/glide@1.1.2`，
**不改上游任何一行源码**。唯一需要绕过的上游行为是编辑器根响应的
`X-Frame-Options: SAMEORIGIN`，由 Electron 主进程侧解决：

- `frontend/electron/glide-frame-headers.cjs` 的 `installGlideFrameHeaderPolicy(session)`：
  **仅当** `url` 命中 `http://127.0.0.1:<glidePort>` / `http://localhost:<glidePort>` **且**
  `resourceType === 'subFrame'` 时剥掉 `X-Frame-Options` 与 CSP 里的 `frame-ancestors`；
  其它任何请求（别的端口、别的站点、主 frame、脚本/样式/图片资源）原样返回。
- 不关 Electron 全局 `webSecurity`，不给被代理页任何 preload / Node 能力，不做反向代理改写
  Host/Origin（上游 `trustedRequest()` 会对伪造 Host 直接 403）。

因此本文件此刻**没有任何启用中的补丁**，`frontend/vendor/glide/` 下也不存在 `patches/` 目录。

## 若被迫降级 A 方案（vendored 源码 + 单点补丁）

触发条件（设计 §1.4 的失败边界，由 `tests/glideEditor.smoke.cjs --gate-only` 判定）：
即使剥了响应头，嵌套 iframe 仍报 `-27 ERR_BLOCKED_BY_RESPONSE`，或编辑器根仍拒绝被嵌入。
**降级必须先回报主理人，不许自行改方案。**

降级后的补丁清单模板（以下三条**全部未启用**，仅作为落地位置备忘）：

### P1 · 放开编辑器根的框架头（必做）

- 位置：上游 `packages/server/src/ws-server.ts` 第 906 行附近的编辑器根响应分支
  （写死 `X-Frame-Options: SAMEORIGIN` 的那处）。
- 改法：改为可配置——优先读环境变量 `GLIDE_FRAME_ANCESTORS`（默认空），
  为空时**不发** `X-Frame-Options`，非空时下发 `Content-Security-Policy: frame-ancestors <值>`。
  仅在 `LINGXI_GLIDE_EMBED=1` 时生效，避免影响普通独立使用。
- 验证：`tests/glideEditor.smoke.cjs --gate-only` 变绿；且独立打开编辑器（非嵌入）行为不变。

### P2 · 跳过 skills 安装/写盘（可选，收紧副作用）

- 位置：上游 `packages/cli/src/start.ts:20`（`promptOrInstallSkills(cwd, argv)` 无条件调用）
  与 `packages/cli/src/installer.ts:156-161`。
- 改法：已由现成的 `--no-skills` 覆盖时**无需补丁**；只有当上游未来移除该开关时，
  才在这里加 `LINGXI_NO_SKILLS=1` 早退分支。当前 `--no-skills` 实测生效，故 P2 未启用。

### P3 · 元数据文件重定向（可选，避免污染项目根）

- 位置：上游 `packages/server/src/project-paths.ts:70-79` 的 `metadataFile()`（写死项目根下的
  `glide-components.json`）。
- 改法：允许 `GLIDE_METADATA_FILE` 指到项目根之外（如 LingXi 的 `userData`）。
- 当前不启用：现方案用「启动前快照 + 停止后回收」处理（`electron/glide-service.cjs`
  的 `metadataPreexisted` 语义），已能满足「不把临时文件留给用户」。

## 补丁落地纪律（降级时适用）

1. 源码进 `frontend/vendor/glide/src/`（从 pin 提交 `c4d559a8` 导出），补丁以 `.patch` 文件放
   `frontend/vendor/glide/patches/P1-frame-ancestors.patch`，并在本文件登记：日期、
   上游文件、行号、补丁 sha256、回归命令。
2. 每次上游升级必须重新应用并跑 gate，不允许「补丁随升级悄悄消失」。
3. 任何补丁都必须在升到上游主线可用后尽快摘掉——它是技术债，不是特性。
