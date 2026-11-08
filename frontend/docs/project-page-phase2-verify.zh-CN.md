# 项目页面设计预览（阶段二）验收入口

本文件说明阶段二**两条验证命令各自的职责**，以及全量验收脚本覆盖的六项内容。
两者都在 `frontend/` 目录下执行。

## 两条命令

| 命令 | 内容 | 大致耗时 | 用途 |
| --- | --- | --- | --- |
| `npm run test:project-page` | 单测（`glideEditor` / `projectPagePreview` / `projectPagePreviewMain` / `glideService`）+ XFO 帧头 gate | 约 25s | 提交前快速回归、CI 前置 |
| `npm run verify:project-page` | `test:project-page` + `scripts/verify-glide-phase2.mjs` 端到端六项 | 约 4min | 全量验收、发版前、QA 复跑 |

设计口径：

- **轻量的不进 e2e**。e2e 要真起 Electron、真起 Vite dev server、真起 Glide 子进程（40s+），
  不适合塞进 `npm test` 主链或每次提交。所以 `test:project-page` 保持轻量，
  「一条命令复跑六项」由 `verify:project-page` 承担。
- `verify:project-page` 是**汇总入口**：先跑单测（红就停），再跑 e2e。
- 判绿只看输出里的 `ℹ fail 0`；`ℹ fail 1` 一律算红，即使退出码为 0。

## 全量验收脚本的六项（计划书第 6 节）

```
node scripts/verify-glide-phase2.mjs              # 全跑（六项 + 四个附加断言）
node scripts/verify-glide-phase2.mjs --section=3  # 只跑第 3 项（窄化：不跑 prefill 附加段）
node scripts/verify-glide-phase2.mjs --keep       # 保留 node_modules/.tmp/glide-phase2 产物
```

脚本分三段跑，因为三段的 dev server 形态互斥：

1. **不带源码标记插件**：分区 1（浏览可交互）+「无源码映射 → 明确拒绝 + 磁盘零差异」。
2. **带插件**：分区 2-6（编辑器内真改文字与圆角、落盘、深层路径、视口、旧连接、进程清理）。
3. **带插件 + 强制 `glide:prefill` 失败**：fail-soft 的界面表现。

分区 1 不能装插件：上游桥接脚本会在**任何** iframe 里激活并吞掉点击，装了之后浏览就不再可交互。

## 四个附加硬断言（不属于六项，但不通过即红）

| 断言 | 口径 |
| --- | --- |
| 无源码映射 → 拒绝写入 | 页面里 `data-gl-source` 数量必须为 0；选中元素后编辑器 banner 必须出现「no editable source mapping / No verified source mapping」；尝试编辑后 `samples/glide-react-sample/src/App.tsx` 必须**逐字节不变**。某个动作确实无法从外部驱动时，输出标 `PARTIAL` 并写明原因，不允许用「应该不会写入」这类软话代替断言。 |
| prefill fail-soft | 强制 `glide:prefill` 返回 `applied:false` 后：`.prefill-hint` 必须真的在 DOM 里且文案含代理路径、`phase` 仍为 `editorReady`、没有 `.editor-failure` / `role=alert` 错误块、地址栏不锁、后续还能手工装载页面。 |
| 旧连接失效 | 切会话（退回浏览通道）后旧编辑器端口必须**真的关闭**、代次递增、过程中 `src/App.tsx` 逐字节不变；旧代次事件喂进状态机后当前状态不变。 |
| 磁盘证据（D6） | 分区 3 写完必须读盘验到文字与圆角差异（`changed/text/radius` 三项），并在验后 `git checkout --` 复原；缺磁盘证据一律失败，禁止静默放行。 |

## 运行时来源与回落

编辑服务**不做 `--version` 预探测**：直接 spawn 真启动，只有真实启动失败
（spawn 报错 / 立刻非 0 退出 / 就绪超时且日志里没有 listening 行）才回落到下一个运行时
（`electron`（`ELECTRON_RUN_AS_NODE=1`）→ `system-node`）。启动结果与日志都如实记录
`runtimeSource` 与回落原因：

```
[glide] 启动 pid=... port=7800 target=5199 cwd=... runtime=electron
[glide] electron 启动失败（SPAWN_FAILED），改试下一个运行时
[glide] 已回落到 system-node，原因：electron(...) SPAWN_FAILED
```

预探测的历史做法会在冷启动偶发超时时把「明明能用的 electron」判死（假阴性），
把用户退化到可能不存在的系统 node —— 这是取消预探测的原因。

## 运行时产物

`verify:project-page` 默认在结束时删掉 `frontend/node_modules/.tmp/glide-phase2`，
并断言 `glide-components.json` 已回收、`.glide-*.tmp` 为 0、dev server 端口与编辑器端口都已释放。
排障时用 `--keep` 保留产物。

## 已知限制

- 打包态（`extraResources` 的 `build/glide → glide`）未做安装包复验。
- `data-gl-source` 是**绝对路径**，脚本按 `src/App.tsx` 后缀匹配，不写死盘符。
- 上游编辑器内部的写入回执拿不到，宿主**不显示**「已保存」：写入成功与否以磁盘差异为唯一判据（D6）。
