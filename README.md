<p align="center">
  <img src="frontend/src/assets/lingxi-agent-logo.png" width="120" height="120" alt="LingXi Logo" />
</p>

<h1 align="center">LingXi</h1>

<p align="center">
  <strong>跑在你自己电脑上的桌面 Agent 工作台</strong><br/>
  一句话派活，模型在本机规划、调工具、改文件、跑验证，全过程留痕
</p>

<p align="center">
  面向 <strong>Windows x64</strong> 的本地执行型桌面智能体<br/>
  会话、记忆、审计与数据库都不离开这台机器
</p>

<p align="center">
  <strong>简体中文</strong> | <a href="README.en.md">English</a>
</p>

<p align="center">
  <a href="https://github.com/yesnonononononi/LingXi/releases/latest">
    <img src="https://img.shields.io/badge/Release-v0.0.40-0078D4?style=flat-square" alt="Release v0.0.40" />
  </a>
  <img src="https://img.shields.io/badge/Platform-Windows%20x64-1D1D1F?style=flat-square" alt="Platform: Windows x64" />
  <img src="https://img.shields.io/badge/Stack-Tauri%20v2%20%7C%20Vue%203%20%7C%20Spring%20Boot%203.5-4B5563?style=flat-square" alt="Tauri v2, Vue 3, Spring Boot 3.5" />
  <img src="https://img.shields.io/badge/Runtime-JDK%2021%20%7C%20Node%2022-2F6F4F?style=flat-square" alt="JDK 21 and Node 22" />
  <a href="#开源协议">
    <img src="https://img.shields.io/badge/License-MIT-blue?style=flat-square" alt="License: MIT" />
  </a>
</p>

<p align="center">
  <a href="#快速安装">快速安装</a> ·
  <a href="#核心特性">核心特性</a> ·
  <a href="#架构概览">架构概览</a> ·
  <a href="#模型与权限配置">模型与权限配置</a> ·
  <a href="#源码构建">源码构建</a> ·
  <a href="#文档与插件开发">文档与插件开发</a> ·
  <a href="#版本与发布">版本与发布</a> ·
  <a href="#开源协议">开源协议</a>
</p>

---

**LingXi** 是一款运行在你自己机器上的桌面 Agent 工作台：把任务用一句话说清楚，模型就在本机规划、调用工具、改写文件、跑验证，每一步都留下可回查的记录。会话、记忆、审计数据与数据库全部落在本机用户目录，不上传云端。

它以 **Tauri v2** 封装成桌面应用，内置 **Spring Boot 后端**与 **H2 数据库**，随包携带精简 JRE、Python 运行时与 CLI，用户不需要自己准备环境。发布版关闭浏览器访问入口——只有桌面壳能连上本地服务。没有多用户、没有云端，也没有运维替你扩磁盘。

## 与网页版 Chat 的差别

| | LingXi | 网页版 Chat |
| :--- | :--- | :--- |
| 数据位置 | 本机 `~/.lingxi` | 厂商服务器 |
| 能否动你的代码 | 能，受权限档位约束 | 不能 |
| 扩展方式 | 插件 + MCP 自接 | 官方功能 |
| 执行留痕 | 每轮工具调用、文件变更、用量可回查 | 通常不可 |

---

## 快速安装

### 方式一：下载官方安装包

1. 打开 [GitHub Releases](https://github.com/yesnonononononi/LingXi/releases/latest) 下载最新版 `LX.Setup.0.0.40.exe`（约 135 MB）。
2. 双击安装。安装包为 NSIS 的「当前用户」模式，装在用户目录下，不需要管理员权限。
3. 启动 `LX`。客户端会自行拉起内置后端，用完直接关窗口即可。

> 同一 Release 还附带 `latest.yml`（客户端检查更新读取的清单）与 `backend-runtime-*-win-x64` / `-linux-x64`（后端运行时包，供远程后端部署使用）。

### 方式二：从源码跑起来

见 [源码构建](#源码构建)，一条 `.\mvnw.cmd spring-boot:run` 加 `npm run app:dev` 即可进入开发态。

### 安装之后：数据落在哪

| 位置 | 内容 |
| :--- | :--- |
| `~/.lingxi/config/*.json` | 模型与提供商、MCP、个人化、智能体、工作区、团队、ACP 对端等用户配置 |
| `~/.lingxi/data` | H2 库文件：会话、消息、审计与用量 |
| `~/.lingxi/skill` | 用户技能目录（随包内置技能排在它后面，同名以用户目录为准） |
| `~/.lingxi/logs` | 运行日志 |

> 运行期配置一律写在安装目录之外，更新（NSIS 会清理安装目录）不会覆盖你的配置与数据。整个状态根可用环境变量 `LINGXI_HOME` 或启动参数 `--lingxi.home` 换根。

---

## 核心特性

### 执行与干预

- **流式执行**：思考、工具调用、文件变更按实时事件渲染，不必等整轮结束。
- **工具审批**：危险操作先停下等你决策，批准后从断点续跑，不是重新来过。
- **中断与恢复**：崩溃、断线、重启之后从检查点接回执行现场。
- **会话分叉与重发**：以任意一轮为界另开一条路，或改写后重来。
- **侧栏聊天**：主任务旁边开旁路对话，继承上下文又不互相干扰。
- **文件改动可回查**：一轮改了哪些文件、差异长什么样、能不能撤回，都在同一份记录里。

### 自主推进

- **目标循环**：验收标准明确时自动反复推进，带预算与停滞检测。
- **执行清单**：多步任务的进度记录（记录进度，不阻塞执行）。
- **定时任务**：无人值守周期执行。
- **行内评论送审**：对文件某几行提意见，转成一次针对性请求。

### 协作

- **子代理委派**：把边界清晰的任务派给团队里的其它 Agent 异步执行，交付需按产物验收。
- **团队协作**：团队规模可配，成员之间通过协作文件与邮件协商，指挥者按产物与验证记录验收。

### 上下文与知识

- **三层记忆**：用户级偏好、项目 wiki、每日工作记忆，各存各的目录，各有高低水位。
- **技能系统**：行为偏好每轮注入，工作流程按需加载。
- **上下文装配与压缩**：装了什么、何时压缩、压缩后保住什么，都有明确边界。
- **用量审计**：每轮花了多少、花在哪一段。

### 能力集成

- **MCP**：接入 stdio / HTTP 外部工具服务，支持 OAuth 授权。
- **内置浏览器**：`browser_*` 工具驱动页面操作；遇到登录、验证码、2FA、支付等需要人工的页面时原地挂起，等你在内置浏览器里完成后从同一轮继续。
- **插件**：内置终端、壁纸、主题与桌宠等随包插件，并支持按 manifest 安装第三方插件，产物与宿主分离。
- **lx CLI 与 ACP**：外部 Agent 可通过 `lx` CLI 驱动本机，本机也能把任务派给外部 ACP 智能体。
- **多模型**：支持多家提供商与按用途路由（含压缩专用模型）。
- **远程接入**：一次性配对码换取 Bearer token，手机端与远程后端可接入本机服务；配对码 5 分钟有效、连续失败即锁定。
- **配置迁移**：把模型、智能体与密钥打包带走，口令加密、无服务端、无找回。

### 安全边界

- **三档权限**：只读、工作区读写、完全访问，逐轮生效（详见 [模型与权限配置](#模型与权限配置)）。
- **命令与工具审批**：执行前给出分级判断，命中风险就等你点头。
- **敏感路径与命令规则**：命令风险分级、文件规则匹配，可自定义规则集。
- **更新验签**：客户端读取 Release 的 `latest.yml` 并做 Ed25519 验签，擅自改字段会导致更新被拒绝。

---

## 架构概览

| 模块 | 实现 | 职责 |
| :--- | :--- | :--- |
| **桌面壳层** | Tauri v2（Rust，`frontend/src-tauri/`） | 窗口与托盘、页面内悬浮互动卡、后端进程托管、更新下载与验签 |
| **界面层** | Vue 3 · Vite · TypeScript · Pinia · Tailwind CSS 4 | 会话流式渲染、审批与提问卡、设置页、插件窗口与主题体系 |
| **后端** | Spring Boot 3.5 · JDK 21（`src/main/java/com/summit/lx`，端口 8088） | 会话执行主干、工具与审批、上下文装配与压缩、记忆与技能、MCP、定时任务、团队协作 |
| **持久化** | H2 + MyBatis-Plus（PO + BaseMapper + 仓储实现） | 会话、消息、审计、用量与配置落盘，库文件在 `~/.lingxi/data` |
| **Agent 框架** | `lingxi-harness-starter` 1.1.9 + `dev-framework-ddd-starter` 1.1.0 | 循环与预算、工具内核、上下文装配、审计事件 |
| **随包运行时** | jlink 精简 JRE · 内嵌 Python 3.13 · `packages/lx-cli` · 内置插件 zip | 用户不预装环境也能跑起后端、脚本与 CLI |
| **内置插件** | `plugins/`（终端、壁纸引擎、玻璃主题、桌宠、用量看板…） | 按 manifest 接入宿主插槽，源码与产物分离 |

> 两个框架的版本以 `framework-deps.lock.json` 里的 commit 为准，由 `npm run framework:lock` 锁定、`npm run framework:doctor` 体检。

---

## 模型与权限配置

### 三档权限

| 权限档位 | 文件与检索 | 命令执行 |
| :--- | :--- | :--- |
| **只读** | 只能读与检索，写文件工具不可用 | 不可执行 |
| **工作区读写** | 可写范围限工作区内，越界路径被拒 | 是否执行由产品侧审批决定 |
| **完全访问** | 可读写工作区外的绝对路径 | 不再逐条确认 |

三档之上还有一层安全规则：命令风险分级与敏感路径拦截，规则集可自定义。权限拒绝会明确说明原因并留恢复路径——换档位即可继续，不会把功能锁死。

### 模型与路由

- 支持多家提供商，可按用途路由，压缩也有专用模型。
- 模型与提供商分别落在 `~/.lingxi/config/models.json` 与 `providers.json`，改完即时生效。
- 提示前缀缓存可开关（开启后 system prompt 与工具定义会带缓存标记）。

---

## 源码构建

环境要求：**JDK 21**、**Node.js 22**、Windows（发布目标平台）。Maven 用仓库自带的 `mvnw`，不用另装。

```powershell
# 后端：默认 8088，数据落在 ~/.lingxi/data
.\mvnw.cmd spring-boot:run

# 前端 + 桌面壳：Vite 起在 5174 并代理到后端
cd frontend
npm install
npm run app:dev
```

打包桌面安装包（含 jlink 后端运行时、Python、lx CLI 与内置插件）：

```powershell
cd frontend
npm run app:build            # NSIS 安装包
```

改动后的最小验证：

```powershell
npx vue-tsc -b                              # 前端类型检查（frontend 目录内）
.\mvnw.cmd -q -DskipTests test-compile      # 后端编译
```

---

## 文档与插件开发

系统怎么运转，写在 [docs/](docs/README.md) 里：会话执行主干、工具审批、上下文装配与压缩、执行恢复、目标循环、子代理委派、记忆与技能、MCP 授权、权限档位、存储演进……按你手上的问题挑入口，不必从头读。其中 `docs/product/` 下是给用户与模型看的操作口径，会随安装包分发到客户端内。

插件作者文档见 [plugins/README.md](plugins/README.md)：怎么写成宿主能加载、样式不外溢、能被门禁守住的样子。`plugins/_template` 是最小起点。

---

## 版本与发布

- 版本号以 `frontend/package.json` 为真源（`src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml` 与 `src-tauri/src/updater.rs` 由 `npm run check:version` 强制保持一致），标签形如 `v0.0.40`。
- 发布由 `.github/workflows/release.yml` 手动触发，产出 NSIS 安装包；客户端通过宿主 `updater.rs` 读取 GitHub Release 的 `latest.yml` 检查更新，支持 Ed25519 验签、强制更新与最低可运行版本。
- `backend-ci.yml` / `frontend-ci.yml` / `plugin-ci.yml` 分别守住后端框架锁定与精简 JRE 模块覆盖、前端构建与宿主门禁、插件产物与槽位门禁。

---

## 开源协议

本项目以 [MIT 许可证](LICENSE) 分发。
