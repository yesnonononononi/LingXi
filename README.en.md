<p align="center">
  <img src="frontend/src/assets/lingxi-agent-logo.png" width="120" height="120" alt="LingXi Logo" />
</p>

<h1 align="center">LingXi</h1>

<p align="center">
  <strong>A desktop Agent workbench that runs on your own machine</strong><br/>
  Describe the task once — the model plans, calls tools, edits files and runs checks locally, with every step on record
</p>

<p align="center">
  A local-execution desktop agent for <strong>Windows x64</strong><br/>
  Conversations, memory, audit records and the database never leave this machine
</p>

<p align="center">
  <a href="README.md">简体中文</a> | <strong>English</strong>
</p>

<p align="center">
  <a href="https://github.com/yesnonononononi/LingXi/releases/latest">
    <img src="https://img.shields.io/badge/Release-v0.0.40-0078D4?style=flat-square" alt="Release v0.0.40" />
  </a>
  <img src="https://img.shields.io/badge/Platform-Windows%20x64-1D1D1F?style=flat-square" alt="Platform: Windows x64" />
  <img src="https://img.shields.io/badge/Stack-Tauri%20v2%20%7C%20Vue%203%20%7C%20Spring%20Boot%203.5-4B5563?style=flat-square" alt="Tauri v2, Vue 3, Spring Boot 3.5" />
  <img src="https://img.shields.io/badge/Runtime-JDK%2021%20%7C%20Node%2022-2F6F4F?style=flat-square" alt="JDK 21 and Node 22" />
  <a href="#license">
    <img src="https://img.shields.io/badge/License-MIT-blue?style=flat-square" alt="License: MIT" />
  </a>
</p>

<p align="center">
  <a href="#quick-install">Quick install</a> ·
  <a href="#core-features">Core features</a> ·
  <a href="#architecture-overview">Architecture</a> ·
  <a href="#model-and-permission-configuration">Model &amp; permissions</a> ·
  <a href="#build-from-source">Build from source</a> ·
  <a href="#docs-and-plugin-development">Docs &amp; plugins</a> ·
  <a href="#versioning-and-releases">Releases</a> ·
  <a href="#license">License</a>
</p>

---

**LingXi** is a desktop Agent workbench that runs on your own machine: state the task in one sentence and the model
plans, calls tools, rewrites files and runs checks locally — every step leaves a trace you can review afterwards.
Conversations, memory, audit data and the database all live in your local user directory; nothing is uploaded.

It is packaged as a desktop app with **Tauri v2**, embedding a **Spring Boot backend** and an **H2 database**, and ships
with a trimmed JRE, a Python runtime and the CLI, so users do not have to prepare an environment themselves. Release
builds close the browser access entry — only the desktop shell can reach the local service. No multi-user, no cloud, and
no ops team to grow your disk for you.

## How it differs from web chat

| | LingXi | Web chat |
| :--- | :--- | :--- |
| Data location | Local `~/.lingxi` | Vendor servers |
| Can it touch your code | Yes, bounded by the permission tier | No |
| Extensibility | Plugins + your own MCP servers | Whatever the vendor ships |
| Execution record | Every tool call, file change and token count is auditable | Usually not |

---

## Quick install

### Option 1: Download the official installer

1. Open [GitHub Releases](https://github.com/yesnonononononi/LingXi/releases/latest) and download `LX.Setup.0.0.40.exe` (about 135 MB).
2. Run it. The installer is an NSIS per-user install; it lands under your user directory and needs no administrator rights.
3. Launch `LX`. The client starts the bundled backend itself; closing the window is all it takes to finish.

> The same release also ships `latest.yml` (the manifest the client reads when checking for updates) plus
> `backend-runtime-*-win-x64` / `-linux-x64` (backend runtime bundles, used for remote backend deployment).

### Option 2: Run from source

See [Build from source](#build-from-source). One `.\mvnw.cmd spring-boot:run` plus `npm run app:dev` puts you in
development mode.

### Where your data lives after install

| Location | Contents |
| :--- | :--- |
| `~/.lingxi/config/*.json` | Model and provider settings, MCP, personalization, agents, workspaces, teams, ACP peers |
| `~/.lingxi/data` | H2 database files: sessions, messages, audit and token usage |
| `~/.lingxi/skill` | Your skill directory (bundled skills rank after it; same-named skills resolve to your directory) |
| `~/.lingxi/logs` | Runtime logs |

> Runtime configuration always lives outside the install directory, so updates (NSIS clears the install directory)
> never overwrite your settings or data. The whole state root can be relocated with the `LINGXI_HOME` environment
> variable or the `--lingxi.home` startup argument.

---

## Core features

### Execution and intervention

- **Streaming execution**: thinking, tool calls and file changes render as live events instead of waiting for the turn to end.
- **Tool approval**: risky operations pause for your decision, then resume from the interruption point rather than starting over.
- **Interrupt and recovery**: after a crash, a dropped connection or a restart, execution resumes from the checkpoint.
- **Session branching and resend**: fork a new path at any turn, or rewrite a message and run again.
- **Side chat**: open a parallel conversation next to the main task — it inherits context without interfering.
- **Auditable file changes**: which files a turn touched, what the diff looks like and whether it can be reverted all live in one record.

### Autonomous progress

- **Goal loop**: when acceptance criteria are explicit, keep advancing automatically with budgets and stall detection.
- **Checklist**: progress tracking for multi-step tasks (it records progress, it does not block execution).
- **Scheduled tasks**: unattended recurring runs.
- **Inline comment review**: comment on specific lines of a file and turn it into one targeted request.

### Collaboration

- **Sub-agent delegation**: hand well-scoped work to other agents in the team and let them run asynchronously; delivery is accepted against artifacts.
- **Team collaboration**: team size is configurable, members negotiate through collaboration files and mail, and the commander accepts against artifacts and verification records.

### Context and knowledge

- **Three-tier memory**: user-level preferences, project wiki and daily work memory, each in its own directory with its own watermark.
- **Skill system**: behavioral preferences are injected every turn; workflows are loaded on demand.
- **Context assembly and compaction**: what gets packed in, when compaction happens and what survives it all have explicit boundaries.
- **Usage audit**: how much a turn spent and which segment it went to.

### Integrations

- **MCP**: connect stdio / HTTP external tool servers, with OAuth support.
- **Built-in browser**: `browser_*` tools drive page interactions; when a page needs a human (login, CAPTCHA, 2FA, payment), the run suspends in place and continues in the same turn once you finish inside the built-in browser.
- **Plugins**: bundled plugins such as terminal, wallpaper, themes and desktop pet, plus manifest-based installation of third-party plugins with sources and artifacts kept separate.
- **lx CLI and ACP**: external agents can drive this machine through the `lx` CLI, and this machine can delegate work to external ACP agents.
- **Multiple models**: several providers with usage-based routing, compaction included as its own route.
- **Remote access**: a one-time pairing code exchanges for a bearer token so a phone or remote backend can connect; pairing codes live 5 minutes and lock out after repeated failures.
- **Configuration migration**: pack models, agents and keys into a password-encrypted bundle — no server side, no recovery.

### Security boundaries

- **Three permission tiers**: read-only, workspace read-write and full access, applied per turn (see [Model and permission configuration](#model-and-permission-configuration)).
- **Command and tool approval**: each execution gets a risk judgment first; anything risky waits for your go-ahead.
- **Sensitive path and command rules**: command risk classification and file rule matching, with customizable rule sets.
- **Update signature**: the client reads `latest.yml` from the release and verifies it with Ed25519; tampering with any field makes the update get rejected.

---

## Architecture overview

| Module | Implementation | Responsibility |
| :--- | :--- | :--- |
| **Desktop shell** | Tauri v2 (Rust, `frontend/src-tauri/`) | Windows and tray, in-page floating cards, backend process supervision, update download and signature checks |
| **UI layer** | Vue 3 · Vite · TypeScript · Pinia · Tailwind CSS 4 | Streaming turn rendering, approval and question cards, settings, plugin windows and theming |
| **Backend** | Spring Boot 3.5 · JDK 21 (`src/main/java/com/summit/lx`, port 8088) | Turn pipeline, tools and approval, context assembly and compaction, memory and skills, MCP, scheduled tasks, team collaboration |
| **Persistence** | H2 + MyBatis-Plus (PO + BaseMapper + repository implementation) | Sessions, messages, audit, usage and configuration, with the database under `~/.lingxi/data` |
| **Agent framework** | `lingxi-harness-starter` 1.1.9 + `dev-framework-ddd-starter` 1.1.0 | Loop and budgets, tool kernel, context assembly, audit events |
| **Bundled runtimes** | trimmed jlink JRE · embedded Python 3.13 · `packages/lx-cli` · builtin plugin zips | Backend, scripts and CLI run without users pre-installing anything |
| **Builtin plugins** | `plugins/` (terminal, wallpaper engine, glass themes, desktop pet, usage dashboard …) | Slot in through a manifest; sources and artifacts stay separate |

> Both framework versions are pinned by commit in `framework-deps.lock.json`: lock with `npm run framework:lock`, check
> with `npm run framework:doctor`.

---

## Model and permission configuration

### Three permission tiers

| Tier | Files and search | Command execution |
| :--- | :--- | :--- |
| **Read-only** | Read and search only; file-writing tools unavailable | Not available |
| **Workspace read-write** | Writes confined to the workspace; out-of-scope paths rejected | Whether a command runs is decided by product-side approval |
| **Full access** | Absolute paths outside the workspace become readable and writable | No per-command confirmation |

On top of the tiers there is a rule layer: command risk classification and sensitive path blocking, with customizable
rule sets. A permission rejection always explains why and leaves a way back — switch tiers and continue; nothing gets
permanently locked.

### Models and routing

- Multiple providers, routable by purpose, compaction included as its own route.
- Models and providers live in `~/.lingxi/config/models.json` and `providers.json`; changes take effect immediately.
- Prompt prefix caching is a toggle (once enabled, the system prompt and tool definitions carry cache markers).

---

## Build from source

Requirements: **JDK 21**, **Node.js 22**, Windows (the release target platform). Maven comes from the bundled `mvnw`,
no separate install needed.

```powershell
# Backend: defaults to port 8088, data under ~/.lingxi/data
.\mvnw.cmd spring-boot:run

# Frontend + desktop shell: Vite on 5174 proxying to the backend
cd frontend
npm install
npm run app:dev
```

Package the desktop installer (bundles the jlink backend runtime, Python, lx CLI and builtin plugins):

```powershell
cd frontend
npm run app:build            # NSIS installer
```

Minimal verification after a change:

```powershell
npx vue-tsc -b                              # frontend type check (run inside frontend)
.\mvnw.cmd -q -DskipTests test-compile      # backend compile
```

---

## Docs and plugin development

How the system works is documented in [docs/](docs/README.md): the turn pipeline, tool approval, context assembly and
compaction, execution recovery, goal loop, sub-agent delegation, memory and skills, MCP authorization, permission tiers,
storage evolution … pick the entry that matches your question instead of reading front to back. Everything under
`docs/product/` is user- and model-facing guidance, and ships inside the client with the installer.

Plugin authoring is documented in [plugins/README.md](plugins/README.md): how to write something the host can load,
whose styles cannot leak out and that the gates can hold. `plugins/_template` is the smallest starting point.

---

## Versioning and releases

- The version number has a single source of truth in `frontend/package.json` (`src-tauri/tauri.conf.json`,
  `src-tauri/Cargo.toml` and `src-tauri/src/updater.rs` are forced in line by `npm run check:version`); tags look like `v0.0.40`.
- Releases are triggered manually through `.github/workflows/release.yml`, which produces the NSIS installer; the client
  reads `latest.yml` from the GitHub Release via the shell's `updater.rs` to check for updates, with Ed25519 signature
  verification, forced updates and a minimum runnable version.
- `backend-ci.yml` / `frontend-ci.yml` / `plugin-ci.yml` guard the backend framework lock and trimmed-JRE module coverage,
  the frontend build and host gates, and plugin artifacts and slot gates respectively.

---

## License

This project is distributed under the [MIT License](LICENSE).
