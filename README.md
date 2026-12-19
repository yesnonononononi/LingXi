# LingXi

**跑在你自己电脑上的桌面 Agent 工作台。** 一句话派活，模型在本机规划、调工具、改文件、跑验证，全过程留痕；
会话、记忆、审计与数据库都不离开这台机器。

`LingXi` 以 Tauri v2 封装成桌面应用，内置 Spring Boot 后端与 H2 数据库。发布版关闭浏览器访问入口——
只有桌面壳能连上本地服务。没有多用户、没有云端，也没有运维替你扩磁盘。

## 与网页版 Chat 的差别

| | LingXi | 网页版 Chat |
| --- | --- | --- |
| 数据位置 | 本机 `~/.lingxi` | 厂商服务器 |
| 能否动你的代码 | 能，受权限档位约束 | 不能 |
| 扩展方式 | 插件 + MCP 自接 | 官方功能 |
| 执行留痕 | 每轮工具调用、文件变更、用量可回查 | 通常不可 |

## 核心能力

**执行与干预**

- **流式执行**：思考、工具调用、文件变更按实时事件渲染，不必等整轮结束。
- **工具审批**：危险操作先停下等你决策，批准后从断点续跑，不是重新来过。
- **中断与恢复**：崩溃、断线、重启之后从检查点接回执行现场。
- **会话分叉与重发**：以任意一轮为界另开一条路，或改写后重来。
- **侧栏聊天**：主任务旁边开旁路对话，继承上下文又不互相干扰。

**自主推进**

- **目标循环**：验收标准明确时自动反复推进，带预算与停滞检测。
- **执行清单**：多步任务的进度记录（记录进度，不阻塞执行）。
- **定时任务**：无人值守周期执行。
- **行内评论送审**：对文件某几行提意见，转成一次针对性请求。

**协作**

- **子代理委派**：把边界清晰的任务派给团队里的其它 Agent 异步执行，交付需按产物验收。

**上下文与知识**

- **三层记忆**：用户级偏好、项目 wiki、每日工作记忆，各存各的目录。
- **技能系统**：行为偏好每轮注入，工作流程按需加载。
- **上下文装配与压缩**：装了什么、何时压缩、压缩后保住什么，都有明确边界。
- **用量审计**：每轮花了多少、花在哪一段。

**能力集成**

- **MCP**：接入 stdio / HTTP 外部工具服务，支持 OAuth 授权。
- **插件**：内置终端、设计原型等随包插件，并支持按 manifest 安装第三方插件，产物与宿主分离。
- **多模型**：支持多家提供商与按用途路由（含压缩专用模型）。

**安全边界**

- **三档权限**：只读、工作区读写、完全访问。
- 命令与工具审批、敏感路径拦截、远程接入凭证校验。

## 技术栈

| 层 | 选型 |
| --- | --- |
| 桌面壳 | Tauri v2（Rust + WebView2） |
| 前端 | Vue 3 + Vite + TypeScript |
| 后端 | Spring Boot 3.5 / JDK 21 |
| 持久化 | H2 + MyBatis-Plus |
| Agent 框架 | `lingxi-harness-starter` + `dev-framework-ddd-starter`，commit 由 `framework-deps.lock.json` 锁定 |

## 仓库结构

```
src/          后端（Spring Boot，端口 8088）
frontend/     UI 与 Tauri v2 桌面壳（frontend/src-tauri/，Vite 5174，dev 代理到 8088）
plugins/      内置插件源码（含 _template 模板）
docs/         核心机制说明文档
scripts/      环境初始化与数据迁移脚本
```

## 快速开始

前置：Windows（发布目标平台）、JDK 21、Node.js 22。

```powershell
# 后端：默认 8088，数据落在 ~/.lingxi/data
.\mvnw.cmd spring-boot:run

# 前端 + 桌面壳：Vite 起在 5174 并代理到后端
cd frontend
npm install
npm run app:dev
```

打包桌面安装包：

```powershell
cd frontend
npm run app:build            # NSIS 安装包
```

## 文档

系统怎么运转，写在 [docs/](docs/README.md) 里：会话执行主干、工具审批、上下文装配与压缩、执行恢复、
目标循环、子代理委派、记忆与技能、MCP 授权、权限档位、存储演进……按你手上的问题挑入口，不必从头读。

## 插件开发

插件作者文档见 [plugins/README.md](plugins/README.md)：怎么写成宿主能加载、样式不外溢、能被门禁守住的样子。
`plugins/_template` 是最小起点。

## 版本与发布

- 版本号以 `frontend/package.json` 为真源（`src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml` 与 `src-tauri/src/updater.rs` 由 `npm run check:version` 强制保持一致），标签形如 `v0.0.34`。
- 发布由 `.github/workflows/release.yml` 手动触发，产出 NSIS 安装包；
  客户端通过宿主 `updater.rs` 读取 GitHub Release 的 `latest.yml` 检查更新，支持 Ed25519 验签、强制更新与最低可运行版本。

## 许可证

本项目以 [MIT 许可证](LICENSE) 分发。
