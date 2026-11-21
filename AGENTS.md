# 项目协作规范（用户明确要求，持续适用）

## 改写现有实现前先说明

- 需要重写用户实现，或明显调整代码布局、结构时，先指出已确认的问题、说明拟改范围，再动手；不要让用户打开文件后才发现实现已大变样。
- 默认保留原有布局与结构，围绕已确认的问题做最小修改。
- 项目 wiki 目录在 `BusinessSystemPromptBuilder` 中构建到本次 `AgentRequest.systemPrompt`，不通过循环拦截器追加或替换上下文，避免去重状态和前缀缓存失效。

## 注释与文档：按侧分语言，不要混

- **框架侧保持全英文 doc。** 指的是 `D:\code\starter` 下的框架仓（`lingxi-harness-agent`、`dev-framework-ddd-starter` 等，即 `com.summit.core.*` / `com.summit.runtime.*`），与那里的既有风格保持一致，不要改成中文。
- **业务侧（本项目 `com.summit.dp.*`）全中文 doc，且不能太长。** 一个类几行、一个方法一两句；不要写成大段设计说明，长篇推演放 `AGENTS.md` 或项目记忆里，不塞进代码。
- 不模仿英文注释的写法与语序（例如 `// step one: find the turnId from the table named ... by messageId`），也不要在中文句子里夹英文短句。字段名、类名、专有名词保持英文原样即可。
- 注释只写「为什么」：取舍理由、约束、坑与不变量（谁必须在本方法之前/之后调用、为什么不能反过来）。
- 日志统一 `中文动作: key=value, key=value`。异常消息是给用户看的业务文案，必须说清哪里不对，禁止 `invalid state` 这类无信息量的英文。
- 不留被注释掉的旧代码；要删就删干净，历史在 git 里。

## 参数校验：统一用 `throwIf`

- 业务侧 Service / Validator 里定义一个私有助手：`private void throwIf(boolean condition, String err) { if (condition) throw new ClientException(err); }`。
- **入口校验一律走它**，不写散落的 `if (...) throw new ...`。文案是中文业务提示，说清哪里不对（`"用户输入不能为空"`、`"只有用户提问可以重发"`）。

## 复杂业务入口：事务脚本，但不堆 private 方法

- 直接对接 Service 接口的复杂入口（如 `ChatServiceImpl#resend`）按**事务脚本**写：一个方法从头到尾把顺序讲清楚，步骤之间留空行，用注释标出「哪几步的顺序不能动、为什么」。
- **但不要把编排类堆成一个 private 方法仓库。** 某一步里成块的逻辑抽成独立的协作类（Service / Validator / Resolver），由入口注入、按顺序调用；入口方法里只留下属于「顺序」本身的那几行。
- 判断标准：一个 private 方法如果只为某一个入口服务，它就应该是一个独立类。

## 框架扩展点：一个模块一个实现，不挤在一个类里

- 框架扩展点支持注册**多个** bean，运行时串成一条链：`LoopInterceptor` 由 `DefaultLoopInterceptorProcessor` 按 `order()` 升序调用，值相等的保持注册顺序。每个回调返回 `InterceptorResult`，返回非「继续」即当场终止这一轮，后续实现不再执行。
- **异常默认被吃掉**（`catchErr()` 默认 `true`：只记一条 error 日志，不打失败整轮、也不阻断后面的实现）。会改变业务语义的动作必须显式 `catchErr()` 返回 `false` 让异常上抛 —— 判据是「吞掉之后世界是否还一致」：消费型、投影型动作吞掉等于静默丢数据，必须上抛。
- **每个模块写自己的实现类**（邮箱注入归 `EmailLoopInterceptor`，工具调用收尾之类归各自模块），不要把多个模块的逻辑堆进同一个类。
- `order()` 越小越先；框架自己的 `DefaultLoopInterceptor` 占 `Integer.MIN_VALUE`（信号与预算判定，业务侧不要去抢），业务侧从 -900 起分段：新增实现给出自己的值，不要都取 0 —— 并列时先后只取决于 Spring 的注入顺序，不可依赖。
- 回调签名里的 `LoopContext` 持有的是 `Execution` 实例本身（不是 id），需要执行身份时取 `context.execution()`，不要从 attributes 里绕。

## 前端：工具名一律走枚举

- 后端固定工具名的唯一真源是 `frontend/src/utils/toolNames.ts` 的 `AgentToolName`（对齐后端 `ToolCatalog` + 各 `ToolDefinition` 注册名 + 框架内核工具），前端任何地方**不得再写工具名字面量**（`'read_file'`、`"edit_file"` 这类）。
- 实现用 `as const` 对象 + 派生联合类型，不是 `enum` —— tsconfig 开了 `erasableSyntaxOnly`，enum 语法编译不过。
- MCP 工具名是远端下发的动态集合（`mcp_` 前缀），不入枚举。

## 前端：对话列宽只有单一真源

- 中间对话列（消息列表 / 输入区 / assistant 消息体 / 执行控制条 / 后台任务面板）宽度**只定义一次**：`src/style.css` 的 `@theme inline` 里 `--container-lx-chat`，Tailwind v4 由 `--container-*` 自动派生 `max-w-lx-chat`。任何地方再写 `max-w-3xl` / `max-w-[48rem]` 就是回退缺陷 —— 只改一两处，列表和输入框会左右不对齐。
- 布局宽度是字面量，**不进** `theme/tokens.css` 与 `theme/tokens.ts`（那两处管颜色与形态令牌，要能被主题包覆盖）。
- 守护用例 `frontend/tests/chatColumnWidth.test.cjs` 按消费者签名锚定到承载列宽的那个元素；改这些元素的 class 顺序/命名要同步更新 `anchor`。
- 前端 `package.json` 的 `test` / `test:all` 是**显式枚举**测试文件，新增用例必须手动接进去，否则等于没写（也不会有人因为漏接而变红）。


## 命名：不要 `xxxOf`

- **不用以 `of` 结尾的命名**，方法名与变量名都算：`runStatusOf(...)`、`statusOf(...)`、`kindOf(...)`、`typeOf(...)`、`sessionIdOf(...)`、`taskOf(...)`、`baselineOf(...)` 这类一律不要。
- 改用动词开头或明确的组合：`resolveXxx` / `toXxx` / `parseXxx` / `buildXxx`。
  例：`runStatusOf(states)` → `resolveRunStatus(states)`；`kindOf(json)` → `resolveKind(json)`；`typeOf(message)` → `toMessageType(message)`。
- 兜底判断：名字读起来像「A 的 B」这种名词短语就改掉，写成「做什么动作」。
- 存量代码里这类命名很多，**不强制回头改**；新写的代码和本次改动的行必须遵守。

## Java 类型声明

- 禁止使用 `var`。局部变量、循环变量、try-with-resources 变量及测试代码一律使用显式类型。
- 示例代码同样遵守，不以简洁为由省略类型。

## 持久化技术与 DDD

- 本项目已使用 MyBatis-Plus。新增或改造业务持久化必须复用现有 `PO + BaseMapper + RepositoryImpl` 方式，优先使用 LambdaQueryWrapper / LambdaUpdateWrapper。
- 禁止擅自引入原生 JDBC、JdbcTemplate、手动 Connection/PreparedStatement 或在仓储中拼接 SQL 替代现有 MyBatis-Plus。
- 确需自定义 SQL 时集中在 MyBatis Mapper/XML 中，使用参数绑定；不要绕过 Mapper。固定的锁定/分页尾句可以沿用项目 Wrapper 的既有方式，不能拼接外部输入。
- 应用层依赖领域仓储接口；PO、Mapper 和仓储实现留在基础设施层，领域层不依赖持久化框架。
- 测试中的业务数据准备、查询与修改也通过 Mapper/仓储完成；数据库建表脚本由测试框架的脚本执行器加载。
- 修改前检查现有实现风格；已有遗留 JDBC 不构成新增 JDBC 的理由，避免无关范围重写。

## DDD 开发框架与领域对象规范（用户明确要求，持续适用）

1. **领域对象更新**：更新一律通过领域方法修改非 final 字段；字段限制（如名字不可大于 10 字）以常量定义在领域模型中，rename 等变更方法先校验再赋值。应用层更新数据时，使用 `if (command.getXxx() != null) model.changeXxx(...)` 的逐字段判空结构驱动领域方法，最后统一 `updateById()`。
2. **全类名**：方法代码中尽量不要书写全类名，import 只能出现在文件顶部。
3. **框架源码位置**：本机框架源码位于 `D:\code\starter`（如 `dev-framework-ddd-starter`、`lingxi-harness-agent`），只读参考。
   - 需要改框架时，框架仓自己的 git 提交照常在框架仓做。本机 `D:\code\starter` 对 shell 是只读的（`mvn` 写不进 `target`，报 `createdFiles.lst` 拒绝访问），所以把工作树复制到 `.run/fw-build` 里构建。
   - **本地验证不必等发布**：在副本里跑框架用例，再 `mvn -o -DskipTests -Dgpg.skip=true -Dmaven.javadoc.skip=true install`（`-Dmaven.repo.local` 指业务用的那个本地仓库）装进去，业务侧就能直接编译与回归。
   - **发布才必须锁版本**：动框架仓、走双仓发布流是**必要不充分**条件，`framework-deps.lock.json` 锁定到确定的 commit 才是发布前提。没锁之前业务跑的是本地装进去的 SNAPSHOT，不能当作「已发布」。
4. **仓储层**：必须使用 DDD 开发框架——接口继承 `RepositoryTemplate`，实现继承 `AbstractRepository`。
5. **业务参数校验**：调用仓储层返回 Optional 时，用 `orElseThrow(ClientException::new)` 抛出，由全局异常处理器统一返回错误。
6. **新模块骨架**：新建 DDD 模块优先使用框架的 `DddCodeGenerator` 生成开发骨架，再根据情况改造。

## 前后端契约与缺陷处理原则（用户明确要求，持续适用）

- **禁止前端做兜底降级伪造数据（如临时实体、临时 ID）以兼容后端缺失：** 类似于「未建会话时前端在本地构建 `temp-*` 临时会话实体以兼容后端必须带 sessionId」的设计，一律**直接定义为缺陷，直接上报**，要求按标准流程或由后端补齐规范（如发送前通过标准接口创建真实会话拿权威雪花 ID，或后端规范接口契约），**严禁前端自行优先降级、拼接假数据或设计运行时动态换绑**。
- 前后端交互状态与会话实体必须恒定基于权威事实，确保从第 0 毫秒起标识与状态全链路一致。

## 提交前自检

- 检查本次新增和修改代码中是否残留 `var`、新引入的 JDBC 调用，以及违反 DDD 分层的依赖。
- 检查是否存在前端自行构建临时假实体、临时 ID 以降级兼容后端的不良设计；凡发现接口不契合应直接上报。
- 持久化实现替换后必须运行相关事务、并发与回归测试。
- 对照「DDD 开发框架与领域对象规范」逐条自查：领域方法更新结构、无方法体内全类名、仓储继承框架基类、Optional 校验走 `orElseThrow(ClientException::new)`。
- **「扫一遍确认没有 X」的结论，必须先证明扫描器本身有效（金丝雀正对照）。** `grep` / `rg` 遇到含 `NUL` 的文件会判定为二进制并**直接跳过、且不报错**；因此「没有残留标记」「没有坏字节」「没有 TODO」这类检查可能**假绿**。凡结论是「不存在」，先用一条**故意包含该特征**的样本验证扫描确实能命中，再落结论。**「有效」还包括「覆盖完整」** —— 扫描器不递归子目录、路径写错导致只扫到部分文件，同样会报「0 处」。

## 验证分级与测试克制（禁止过度测试）

- **验证粒度必须匹配改动影响面，禁止为小改动拉起全量测试或重型门禁。**
  - **L0（纯配置 / 文案 / 常量阈值 / 局部样式微调）**：只跑最小类型检查或受影响的单个单测（如 `vue-tsc` 或单个 `.test.ts/.cjs`、后端 `-Dtest=XxxTest`）。**严禁**为此新建静态正则门禁、`.smoke.cjs` 或单元测试；**严禁**重建 `dist`、跑 `gate:theme`、`visual:*`、全量 `npm test` / `mvn test`。
  - **L1（常规功能 / 缺陷修复）**：只跑**受影响模块**的单测或最小测试集合；仅针对核心业务逻辑、状态机或协议契约缺陷补 1 条能因回退变红的用例。
  - **L2（跨模块契约 / 主题令牌 / 公共组件 / 持久化改造）**：按影响面加跑对应专题验证（改 `theme/tokens.*` 或公共样式才跑 `gate:theme` / 相关 `visual:*:check`；改持久化或事务才跑对应事务/并发测试）。
  - **L3（全量回归 / Pitest 变异 / 全量视觉基线重建）**：**仅在发版前、大型重构收口或用户明确要求时**运行；日常开发与单点修复默认**不跑**全量 `npm test` / `test:all` / `mvn test` / `pitest` / `visual:components:baseline`。
- **克制新建门禁测试**：**禁止**为单个按钮文字、局部边距/配色/字号或一次性微调立静态正则门禁或新增 `.smoke.cjs`。测试只守核心架构不变量、跨端契约、数据一致性与高频回归点。

## 验证纪律：断言必须能因缺陷变红

- **测试标题不是证据，只有变异是证据。** 标题写着「按根会话 id 归并」的用例，若两次调用传的都是同一个值，它验证的是别的东西。**在 L1/L2 核心守卫用例新建或修改时**，针对该用例做一次单点变异验证（改一行→目标用例即红→还原），不要为此跑全量套件。
- **等价变异不算验证。** 改动若在语义上与原实现等价（例如条件表达式里某项已被另一项覆盖），测试不会红 —— 此时不能推断「测试无效」，要先确认变异目标是否真的改变了行为。
- **「已修」但没有回归守卫 = 修复不可持续（仅限逻辑/契约缺陷）。** 核心逻辑、状态机或协议契约缺陷同批补一条能因回退变红的用例；文案、样式微调、常量阈值调整不需要额外立守卫。

## 提交纪律：一个逻辑单元一次提交，不留长期挂空的工作树（用户明确要求，持续适用）

- **每完成一块工作就立即提交** —— 代码适配、功能开发、bug 修复、配置与框架锁变更都算。不要攒到发布前一次性提交。判据是「这块改动能不能被独立评审」：能，就当场提交。
- **为什么**：工作树长期挂着大量未提交改动时，`git diff`（相对 HEAD）会把**多个来源的改动合并**，「哪些是我改的」就无法分辨。2026-10-10 出现过 135 条在飞改动叠加，同一文件里两批改动因缩进而**行级归属直接消失**，既切不出干净的提交，也说不清改动范围。
- **这不是洁癖问题**：要回滚、要挑一部分单独提交、要定位回归时，没有提交边界就只能整体回退。**提交边界就是安全边界。**
- **提交前必须剔除编辑器残留**：`.gitignore` 没有 `*.swp` / `*~` / 探针脚本规则，`.application.yaml.swp`、`Xxx.java~`、`tests/.probe-*.mts` 这类会被 `git add -A` 吞进仓库。用 `git add -A -- . ':(exclude)<path>'` 显式排除，别为图省事留下它们。
- **提交信息要能独立读懂**：说清「改了什么 + 为什么」，禁止 `fix` / `update` / `a small modify` 这类无信息量标题。
- **多会话并行时**：报「本次改了哪些文件」必须用 mtime 圈定，不能拿 `git status` 全量当自己的改动；也**绝不要**用 `git stash` / `git checkout --` / `git reset --hard` 去「清干净」——那会不可逆地销毁别人的在飞工作。
