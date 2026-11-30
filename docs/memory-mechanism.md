# 记忆维护机制

本文件描述 `LingXi` 当前的三层记忆与自动沉淀链路：内容存在哪、什么时候被读进请求、谁能写、超限怎么办。
所有结论都对应 `src/main/java/com/summit/dp/workflow/infrastructure/memory/` 与
`src/main/java/com/summit/dp/workflow/infrastructure/tools/memory/` 的现有实现。

## 一、设计边界（先看这三条，否则后面全是误读）

1. **记忆不进系统提示词**。系统提示词必须逐字恒定才能命中前缀缓存，而记忆每轮都可能变；
   所有记忆正文走 `ContextSpec.memory`（动态上下文块）。
2. **读不到不算失败**。未绑定工作区、文件缺失、路径非法一律降级为「本轮不参与」，
   不允许把一次请求受理变成错误。
3. **写入一律软约束**。超限只提醒 + 用户级记忆最多一次旁路精简（项目 wiki 只提醒，由主模型精简），不阻断、不循环重试。

## 二、三层存储

| 层 | 位置（配置键） | 默认值 | 上限 | 写入来源 |
| --- | --- | --- | --- | --- |
| 用户级长期记忆（跨项目） | `lingxi.memory.user.location` | `${user.home}/.lingxi/memory/user/memory.md` | `lingxi.memory.user.max-tokens`（3000） | `write_user_memory` 工具、自动沉淀 |
| 项目 wiki（模块长期知识） | `lingxi.memory.wiki.relative-location` | `.lingxi/memory/wiki/模块名.md` | `lingxi.memory.wiki.max-tokens`（默认取 `${lingxi.memory.user.max-tokens:3000}`） | `write_wiki`（整篇）/ `edit_wiki`（局部）工具（主模型） |
| 工作记忆（过程记录） | `lingxi.memory.work.relative-location` | `.lingxi/memory/work/yyyy-MM-dd.md` | 无 | **仅**自动沉淀 |

- 备份：用户记忆覆写 / 精简前存同级 `.backup/memory.md.bak`；项目 wiki 由主模型直接维护，不再由旁路改写或备份。
- 低水位比例：`lingxi.memory.compact-target-percent`（默认 75），代码侧唯一真源是 `MemorySettings#compactTargetPercent`；
  `instructions` 用 `${lingxi.memory.compact-target-percent:75}` 插值，别再在文案或常量里复述这个数字。
- 单篇 wiki 上限的取值顺序：`MemorySettings#effectiveWikiMaxTokens()`（`wiki.max-tokens > 0 ? wiki : user`）。
- 历史留档 `.lingxi/memory/consistent/memory.md` 与 `.lingxi/wikis` 只是迁移来源，不再维护。

## 三、注入链路

```
MemoryLoader.resolve(loaders, workspace, history)   ← 根会话与子 Agent 共用同一入口
  ├─ 历史已有非空 MEMORY 动态块 → 原样沿用，不再读盘（会话内冻结）
  └─ 无（首轮 / 压缩重建后）      → MemoryLoader.collect 现读最新
        ├─ AgentsMdLoader        @Order(10)  项目公约 AGENTS.md
        ├─ UserMemoryLoader      @Order(15)  用户级长期记忆
        └─ MemoryWikiIndexLoader @Order(20)  项目 wiki 目录（仅名字，不预载正文）
              ↓
         ContextSpec.memory
```

- `MemoryLoader` 是 `@FunctionalInterface`，返回空列表表示本轮不参与；`collect` 是唯一汇总入口，
  禁止在别处再写一遍 flatMap（两边各写一遍迟早漂移）。
- **会话内冻结**：框架 `ContextChangeDiscover` 按整块 `MEMORY` 字符串逐字 diff，
  只要 wiki 目录或用户记忆有一点变化，整段记忆就会作为新块重复追加进上下文。
  所以 `resolve` 在历史里已有非空 `MEMORY` 块时直接原样沿用，只有首轮或上下文压缩把块清空后才重新读盘；
  会话中新写入的知识通过 `search_wiki` / `load_memory` 实时读取，不靠下一轮重新注入。
- 用户记忆按行截断到 `max-tokens` 以内，截断提示里**不写动态 token 数字**：
  写进去等于每轮改一个字节，前缀缓存当场作废。
- wiki 索引只给目录：`### 项目 wiki 索引` + `catalog().wikis()` 的 JSON，最多 30 条、整体不超过 5000 字符。
- 三层记忆的**规则文字**（何时读、何时写、怎么合并）来自 `lingxi.memory.instructions`，
  由 `MemoryWikiPromptLoader`（`ProjectMemoryPrompt`）拼进提示词；未绑定项目时只保留规则、跳过项目 wiki。

## 四、工具契约

| 工具 | 关键参数 | 限额 | 回执要点 |
| --- | --- | --- | --- |
| `load_memory` | `wikiName`（省略＝列目录）、`startLine`、`endLine` | `maxOutput=5000`；正文超 `SAFE_BODY_CHARS=4500` 或显式给行号时按 `N: 内容` 分行输出并续读 | 目录：`{total, returned, wikis, mergeReminder?}`；正文：原文或带行号片段 |
| `search_wiki` | 关键词 | 关键词超 256 字符截断后照常检索；结果最多 30 条；输出 ≤12000 字符 | 命中篇名 + 片段；`total > returned` 表示被裁剪 |
| `write_wiki` | `wikiName`、`content`、`mode`（CREATE/OVERRIDE/APPEND） | `timeout=30s`、`maxOutput=2000` | `{wikiName, mode, created, lines, estimatedTokens, maxTokens, totalWikis, plusLines, minusLines, warnings}`，`toolMetaData.fileEdit` 供前端定位差异 |
| `edit_wiki` | `wikiName`、`type`/`anchor`/`oldText`/`newText`（与 `edit_file` 同名同义） | `timeout=30s`、`maxOutput=2000` | 同上，`mode` 固定为 `EDIT` |
| `write_user_memory` | `content`、`mode` | `timeout=120s`、`maxOutput=2000` | `{mode, lines, estimatedTokens, maxTokens, compacted, warnings}` |

- **`write_user_memory` 的 `timeout` 必须 ≥120s**：落盘后可能同步发起一次旁路精简（压缩模型单次超时 60s），
  30s 会把「已经写成功」误判成超时；`write_wiki` 不触发旁路精简，保持 `30s`。
- **局部修改拆成独立工具 `edit_wiki`**：与 `write_wiki` 的分工是「一段 vs 整篇」，与 `edit_file` 的关系是
  「同一套编辑内核、不同的落盘与提醒」。`MemoryWikiManager#editWiki` 只管路径归属、命名规范与存在性，
  正文计算交给 `FileEditor`（`REPLACE`/`INSERT_*`/`DELETE`，与 `edit_file` 同一套定位与唯一性校验），
  整篇写入走 `FileWriter`；两者都是纯计算，于是定位失败、片段不合法全部发生在落盘之前，磁盘零副作用。
  落盘后的容量估算、超限/目录/重名提醒与差异登记由 `WikiWriteReportAssembler` 拼成回执。
  wiki 侧因此不依赖 `edit_file` 的执行器，两个工具的参数校验与错误文案互不污染；
  拆开后 `write_wiki` 的 schema 不再暴露 `type`/`anchor`/`oldText`/`newText`，`edit_wiki` 也不带 `content`。
- 参数统一走 `ToolArgumentReader` + DTO（`LoadMemoryArgument` / `WriteWikiArgument` / `EditWikiArgument` /
  `WriteUserMemoryArgument`），字段名只写一次。例外：`load_memory` 遇错只能降级不能抛，因此自己判可用性再用 `treeToValue`。
- `write_user_memory` 不需要绑定工作区、不走越界审批（它写的是用户目录而非项目目录）；
  只读档位会把它和 `write_wiki` / `edit_wiki` 一起自动加入禁用工具集。
- 目录回执的 `mergeReminder` 按**实际被裁剪**触发（条数或字符预算），文案给总篇数与本次列出篇数，
  并列出至多 3 组疑似重复篇目、引导 `write_wiki` 合并；目录干净时该字段整个不出现。
  它**只进本次回执**，不进系统提示词索引。
- **写入口收口**（`MemoryWriteGuardPolicy`，`order = -830`）：拦截 `write_file`/`edit_file` 对项目
  `.lingxi/memory/wiki/` 与 `user/memory.md` 的直接写入，在越界审批（`-800`）前明确报错并导流至
  `write_wiki`（整篇）/ `edit_wiki`（局部）/ `write_user_memory`；`delete_file` 放行，保留清理废弃 wiki 的出口。

名称相似度的唯一口径是 `MemoryWikiNames`（纯字符串、无 IO）：`normalize` 去掉目录前缀、`.md`、空白/下划线/连字符并转小写；
`similar` 要求较短一侧 ≥2 字符（否则 `a.md` 与 `ab.md` 会被判成重名）。
写入口的「重名提示」与目录的「重复分组」共用它，改口径只改一处。

## 五、索引与缓存

- `MemoryWikiIndexCache` 按项目缓存目录索引。每次 `load` 列举目录算一份指纹（`md` 相对路径 + size + mtimeMs 的有序摘要），
  指纹一致才复用同一 `Index` 实例，否则重建；写工具落盘后调 `invalidate(directory)` 主动失效。
- 因此**新增 / 修改 / 改名 / 删除都立即可见**，代价只是每次多一轮目录列举（几十个文件量级）。
- 不要退回 `computeIfAbsent`：指纹是唯一正确性来源。指纹不含内容哈希，同尺寸同时间戳的改写看不出来（概率极低，不值得加）。
- 目录条数与 `Map` 迭代序：`Index#wikis` 用 `Collections.unmodifiableMap(new LinkedHashMap<>(…))` 保序，
  `Map.copyOf` 的迭代序每次 JVM 启动随机加盐。

## 六、超限与单次旁路精简

全模块统一采用**高低水位**口径（真源是配置 `lingxi.memory.compact-target-percent`，默认 75，代码侧读
`MemorySettings#compactTargetPercent`）：高水位为各自 `max-tokens`（默认 3000），低水位为上限的该比例
（默认 75%，即 2250）。超过高水位时一次压回低水位，留出增长缓冲，避免刚压到贴线、下一次写入就再次触发压缩。

`MemoryCompactionService` **仅负责用户级长期记忆**超限后的单次旁路精简；项目 wiki 超限时只会在 `write_wiki`
回执的 `warnings` 中给出高水位超限与低水位目标提醒（`N token 以内（低水位目标）`，`N` 由配置比例算出），
由主模型自行精简或按子域拆分，不再触发旁路压缩：

- 仅当估算 token 超过高水位上限才发起请求；**最多 1 次**，失败或精简后仍超限只 `warn`，不重试。
- **保留语义**：精简成功就写回，即便写回后仍超过上限也**保留这次精简结果**；只有精简产物不合格才放弃改写。
- **提示词给的是高低水位硬目标**：system prompt 里同时给出「当前约 N token（超过高水位 M token）」与
  「请一次精简到目标 token 以内（低水位目标）」，并写明「只做这一次，超出的部分不会被再次压缩」，避免只压一点刚过线导致次次压缩。
  文案只说目标 token 数、不复述比例，比例只在 `instructions` 里通过配置插值出现，改配置不必改代码文案。
- 精简结果合格判据（`isAcceptableCompaction`）：非空、比原文短、且不少于原文的 25%（下限 20 字符），
  防止小模型只回一句空话把事实压丢；不合格则保留原文。
- 模型来自**专用压缩模型**（`CompactModelClient`）：未配置直接返回空，**绝不回落到主对话模型**，
  避免旁路工作吃掉主力预算。调用参数固定 `maxTokens=4096`、`timeout=60s`、关闭 thinking。

## 七、执行收口后的自动沉淀

```mermaid
flowchart TD
    A[根会话 ExecutionCompleteEvent] --> B[MemoryDistillationListener<br/>单线程 daemon 异步]
    B --> C{autoMemoryDistill 开关}
    C -->|关| X[跳过]
    C -->|开| D{已配置专用压缩模型}
    D -->|无| X
    D -->|有| E[MemoryDistillationContextLoader<br/>读检查点快照]
    E --> F{有文件编辑 或 工具调用 ≥ min-tool-calls 20}
    F -->|否| X
    F -->|是| G[MemoryDistillationPrompt<br/>压缩模型吐 JSON]
    G --> H{payload.skip}
    H -->|是| X
    H -->|否| I[MemoryDistillationWriter 分流落盘]
    I --> J[work 追加 / 用户记忆追加]
    J --> K[用户记忆超限则单次精简]
```

- 只对**根会话**正常收口触发；子 Agent 委派执行（`rootSessionId != sessionId`）跳过，避免一次任务写多份。
- 门禁三项缺一不可：开关开启（`user_configs.auto_memory_distill`，个性化设置页底部开关）、
  专用压缩模型可用、本次有文件编辑或工具调用达阈值。
  开启开关时若没有可用压缩模型，保存配置会被直接拒绝，不会留下「开了但永远不生效」的状态。
- 触发来源是**真实证据**：`ExecutionContextExtractor` 从执行检查点仅截取**最后一条用户消息起**的本轮增量上下文与工具调用数（不把历史轮次的旧结论与旧调用反复送入沉淀池），
  以及 `FileRecordManager` 里真实改动的去重文件列表，不靠模型自述。
- 输入侧给足判断依据（`MemoryDistillationPrompt#buildUserInput`）：现有用户记忆的正文 + 真实占用刻度
  （约 N / 上限 M / 剩余多少）、本轮真实改动文件清单。
  用户记忆正文按 `max-tokens` 按行截断后才进输入（截断处写明被截掉的量），
  所以「记忆越写越长 → 沉淀输入跟着膨胀」不会发生；刻度仍报真实总量，模型据此知道已超预算并自行收敛。
- **职责边界：旁路只写工作记忆与用户长期记忆，项目 wiki 归主模型。**
  主模型持有完整会话上下文与篇目正文，判重质量远高于只看摘要的旁路；旁路曾按「篇名 + 小节标题」的大纲判重，
  实测在长调研轮里 5 条写入全是既有正文的同义改写（判重依据是骨架、落盘去重只挡逐字），故整体摘除 wiki 写入职责。
  模型若仍吐出旧版 `projectWikis` 字段，由宽容绑定（`FAIL_ON_UNKNOWN_PROPERTIES=false`）忽略，不落盘。
- **长任务收尾轻提醒**（`WikiUpdateReminderInterceptor`，`order = -500`）：跟随 `autoMemoryDistill` 开关，
  前置拦截所有子会话（依次校验 `ROOT_EXECUTION_ID`、`ROOT_SESSION_ID`、`eventMetaData` 与 `Session#isSubSession()`，
  防止子会话收尾后再追加新轮次掩盖原本返回的结论），仅在根会话绑定工作区、具备 `write_wiki` 或 `edit_wiki` 权限、
  本轮尚未调用过任一 wiki 写工具且本轮工具调用总数 **达到** `min-tool-calls`（20，与沉淀门禁同口径 `≥`）时，
  注入一次带 `markPendingCompaction()` 的轻提醒并续轮（每轮至多 1 次，无新长期知识可直接结束回复、禁止凑数）。
- 分流与去重规则：`work` 只记关键进展/决策（`facts`）与真正未完待办（`pending`），不设容易诱发臆测的纠偏栏，也禁止写入「创建/回读通过」类流水账；
  `userMemories` 落盘前对既有正文做一次行级归一化去重，直接跳过重复条目；模型也可返回 `skip` 表示本次无需沉淀。
  **跨库门槛靠提示词**：`userMemories` 只收「换个完全不同的项目/技术栈依然成立」的条目，
  含具体类名、框架、接口形态、路径或本仓库约定的规则由主模型写进 wiki，旁路一律不写。
  行级去重只挡逐字/近似逐字，同义改写拦不住（实测「返回值统一用 Result 包装」的两种措辞互不可见）。
  提示词另要求每条结论一行、80 字以内、每类最多 5 条 —— 沉淀是追加写，
  一次啰嗦就是长期超限的源头。
- 失败处理：任何异常都只 `warn`，不影响主会话终态通知与 SSE。队列只有一条线程，
  长会话连发时沉淀会排队；进程退出时 `@PreDestroy` 会 `shutdownNow` 中断进行中的沉淀。

### 链路日志（审计口径）

沉淀是异步旁路、默认无感知，所以每个阶段打一条带统一归并键的日志，按 `exec=` 即可还原一次沉淀的全过程；
门禁未通过的跳过只留在 **DEBUG**，开关关着时不会刷屏。

| 位置 | 级别 | 输出 | 用途 |
| --- | --- | --- | --- |
| `MemoryDistillationListener` | DEBUG | `记忆沉淀入队` / `记忆沉淀跳过：非根会话收口` | 确认是否被事件触发、是否被子会话规则挡掉 |
| `MemoryDistillationContextLoader` | DEBUG | `记忆沉淀上下文缺失：<原因>` / `上下文就绪` | 区分「会话不存在 / 子会话 / 无执行快照」 |
| `MemoryDistillationService` | INFO | `step=start` | 门禁已过：workspace、toolCalls、editedFiles、conversationChars |
| 同上 | INFO | `step=input` | 喂给模型的规模：userMemoryTokens=当前/上限、outlineWikis、inputChars |
| 同上 | INFO | `step=done` | result=`persisted`/`skip`/`parse-failed`，modelMs、rawChars、costMs（端到端） |
| `MemoryDistillationWriter` | INFO | `step=persist` | 实际落了什么：work 的 facts/pending 条数、user 条数与精简结果 |

- 精简结果直接挂在落盘行上：`compact→2800token` 表示已精简且写回后的 token 数，`compact-skipped` 表示发起过精简但产物不合格、保留原文；若与既有条目完全撞车会显示 `DEDUP` / `dedup`。
- `costMs` 与 `modelMs` 的差是提取 + 判重 + 落盘 + 精简的真实耗时；`input.userMemoryTokens` 超过上限说明该次判重只看到截断后的部分。
- 排查顺序：没有 `step=start` 就往前翻 DEBUG（入队 / 上下文 / 阈值）；有 `start` 无 `done` 说明卡在模型调用或落盘。`local` / `dev` 配置下 INFO 及以上全量日志额外滚动写入 `${LOG_DIR}/backend-dev.log`（`warn-error.log` 仍保持 WARN+ 专供错误日志面板）。

## 八、配置项一览

```yaml
lingxi:
  memory:
    compact-target-percent: 75    # 高低水位：超过 max-tokens 后一次精简回上限的该比例（%）
    user:
      location: ${user.home}/.lingxi/memory/user/memory.md
      max-tokens: 3000
    wiki:
      relative-location: .lingxi/memory/wiki
      max-tokens: ${lingxi.memory.user.max-tokens:3000}
    agents:
      max-tokens: 3000          # 项目公约注入上限
    work:
      relative-location: .lingxi/memory/work
    distill:
      min-tool-calls: 20         # 无文件编辑时的工具调用触发阈值
    instructions: |              # 三层记忆的读写规则文字
      ...
```

## 九、已知限制

- **3000 token 的单篇上限偏紧**：存量多数模块 wiki 超限，`write_wiki` 回执会持续带超限提醒。
  这是提醒不是阻断，取决于主模型是否按低水位目标精简、以及人工合并是否真的跑起来。
- 用户记忆的精简与覆写会在 `user/.backup/` 留备份文件，长期不清理会累积；不影响用户记忆正文加载，但会占磁盘。
- 自动沉淀是单线程串行 + 异步，没有「正在沉淀」的可观测状态；需要排障时只能看日志
  （`memory-distill-worker`）。
- 记忆正文与目录都在**每个请求的动态上下文**里，记忆写得多会直接吃上下文预算；
  写入口的软上限就是为此设的，不要靠「多写点总没错」绕过。

## 十、验证方式

- 后端定向用例：`MemoryWikiToolTest`、`MemoryWikiSearchTest`、`MemoryWikiWriterTest`、
  `MemoryWikiIndexCacheTest`、`MemoryWikiIndexLoaderTest`、`MemoryWikiPromptTest`、
  `MemoryDistillationServiceTest`、`WikiUpdateReminderInterceptorTest`、
  `MemoryWriteGuardPolicyTest`、`UserMemoryLoaderTest`、`UserMemoryWriterTest`、
  `UserConfigAutoMemoryDistillTest`。
- 前端：`frontend/tests/toolDisplayNames.test.ts`（「读取记忆/检索记忆/写入记忆」展示名唯一性）、
  `frontend/tests/personalizationTabContract.test.cjs`（个性化页开关契约）。
