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
  Conversations, memory, audit records and data stay on this machine by default
</p>

<p align="center">
  <a href="README.md">简体中文</a> | <strong>English</strong>
</p>

<p align="center">
  <a href="https://github.com/yesnonononononi/LingXi/releases/latest">
    <img src="https://img.shields.io/badge/Release-v0.0.44-0078D4?style=flat-square" alt="Release v0.0.44" />
  </a>
  <img src="https://img.shields.io/badge/Platform-Windows%20x64-1D1D1F?style=flat-square" alt="Platform: Windows x64" />
  <img src="https://img.shields.io/badge/Data-Local--first-2F6F4F?style=flat-square" alt="Local-first" />
  <a href="#license">
    <img src="https://img.shields.io/badge/License-MIT-blue?style=flat-square" alt="License: MIT" />
  </a>
</p>

<p align="center">
  <a href="#why-lingxi">Overview</a> ·
  <a href="#quick-start">Quick Start</a> ·
  <a href="#external-agents-and-teams">External Agents &amp; Teams</a> ·
  <a href="#core-workflow">Core Workflow</a> ·
  <a href="#permissions-and-security">Permissions &amp; Security</a> ·
  <a href="#plugins-and-customization">Plugins</a> ·
  <a href="#models-and-privacy">Models &amp; Privacy</a> ·
  <a href="#docs-and-development">Docs &amp; Dev</a>
</p>

---

## Why LingXi

**LingXi** is built for people who connect AI directly to their own code and files — developers, engineers who verify every change, and teams whose data must stay local. Install and run out of the box with a per-user installer that requires no administrator rights or pre-installed runtimes.

| Pillar | What LingXi Does |
| :--- | :--- |
| **Unified Cross-Harness Orchestration** | Run local agents and external ACP agents (Codex, Google Antigravity, Claude Code, and more) in one workbench — team them up together, or let an external agent command the team. |
| **Agent-Authored Plugins** | UI slots, themes, preview tabs, and model tools are exposed through a clean plugin contract; describe what you want and have an agent build the plugin for you. |
| **Controlled, Reversible Local Execution** | Live streaming execution guarded by four permission tiers, allow/deny rules, and sandbox isolation, with per-turn file diffs and one-click rollback. |
| **Local-First & Openly Scriptable** | No accounts, no cloud sync; route multiple models by role and drive LingXi programmatically via `lx` CLI, ACP bridge, or the local HTTP + SSE API. |

---

## Quick Start

1. Download `LX.Setup.0.0.44.exe` from [GitHub Releases](https://github.com/yesnonononononi/LingXi/releases/latest) and install it (per-user install, no administrator rights needed).
2. Launch `LX`, select a model provider, and enter your API key.
3. Bind the session to a project workspace, pick a permission tier (**Approval mode** is recommended to start), and describe your task in the input bar.
4. Watch thinking, tool calls, and file edits stream in real time; risky operations pause for your decision and resume from the exact checkpoint once approved, with every turn auditable afterwards.

---

## External Agents and Teams

Any agent speaking standard **ACP (Agent Client Protocol)** plugs directly into LingXi — including **Codex** (the official ACP adapter for OpenAI Codex CLI), **Google Antigravity** (native ACP), **Claude Code**, and more.

LingXi **never intrudes on or reworks** an external agent's own harness or tuning. It speaks only the standard protocol for sessions, capability discovery, and permission alignment: supported inputs and collaboration tool injection are negotiated during handshake, keeping each agent independent across upgrades.

```mermaid
flowchart LR
  User["User · Unified Control & Approval"] --> Host["LingXi Desktop Workbench"]
  Inbound["Scripts · External Hosts · lx CLI"] -->|"CLI / ACP / Local API"| Host
  Host --> Local["Local Agents"]
  Host -->|"Standard ACP Handshake"| Ext["External ACP Agents (Codex / Antigravity / Claude Code)"]
  Local <-->|"Collab Files & Mail"| Team["Cross-Harness Mixed Team"]
  Ext <-->|"Teammate or Commander"| Team
```

### What This Unlocks

- **No more window hopping**: Local and external agents share one interface for sessions, live progress, approvals, and artifact previews — no bouncing between terminals, IDEs, and separate agent clients.
- **Cross-harness mixed teams**: Combine agents from different harnesses into a single team. Members coordinate via collaboration files and mail to delegate subtasks, inspect teammate status, or terminate drifting runs. Delivery is accepted against real artifacts and verification records rather than verbal claims, with explicit budget bounds.
- **External agents as commanders**: Once handshake confirms capability, an external agent can assemble a mixed or all-external team and serve as its commander using the same delegation and tracking tools.

### Inbound Driving

The direction also works in reverse: external agents, scripts, or host apps can drive LingXi on this machine through the **`lx` CLI**, the **`lx acp` stdio bridge**, or the **local HTTP + SSE control plane** (see [CLI & Local Control Plane Protocol](packages/lx-cli/README.md)). Approvals are never silently decided externally — unattended automation requires explicitly granting approval-free permission.

---

## Core Workflow

### Execution, Intervention & Reversible Edits
- **Streaming & checkpoint recovery**: Thinking, tool calls, and file edits stream live. Risky actions pause for approval and resume in place; crashes, disconnects, or restarts recover from checkpoints.
- **Auditable diffs & rollback**: Every turn tracks touched files and line-by-line diffs with one-click revert (rollback covers file edits made by tools; changes made by terminal commands are excluded).
- **Branching, side chat & line review**: Fork any turn into a new session, open a side chat beside the main task without interference, or comment on specific line ranges in file preview to send a targeted edit request.

### Integrated Workspace, Git & Terminal
- Bind each session to a project workspace with **file tree, code/file preview, Git branch diffs, staging, commits, and pulls** built into the same window.
- Spin up isolated **Git worktrees** for parallel tasks and open a **local interactive terminal** inside the preview panel that tracks the active workspace directory.

### Autonomous Progress & Multimodal Input
- **Goal Mode**: When acceptance criteria are explicit, LingXi iterates autonomously until satisfied, guarded by budget caps and stall detection.
- **Checklists & scheduled tasks**: Track multi-step work with non-blocking checklists, and run unattended scheduled tasks on a cadence with desktop notifications.
- **Rich input & speech**: Attach images, documents, long pasted text, and workspace file references; configure speech models for voice dictation and read-aloud replies.

### Context, Memory & Transparent Usage
- **Three-tier self-trimming memory**: User preferences, project knowledge, and daily work memory are maintained separately with automatic capacity watermarks.
- **Skills & agent library**: Behavioral preferences inject every turn while multi-step workflows load on demand as skills; the agent library isolates personas and tool scopes.
- **Full context & cost visibility**: See what occupies the context window, when compaction triggers, and what survives it; token consumption is attributed per turn and rolled up into daily usage stats.

---

## Permissions and Security

Permissions apply per turn according to the active agent's tier:

| Tier | Files & Search | Command Execution |
| :--- | :--- | :--- |
| **Read-only access** | Read and search only; all file writes disabled | Disabled |
| **Approval mode** | Writes confined to workspace; out-of-scope paths rejected | Confirmation required for every command |
| **Risky approval** | Writes confined to workspace; out-of-scope paths rejected | Confirmation required only for risky commands |
| **Full access** | Read and write paths outside the workspace | No per-command approval (custom deny rules still apply) |

Three additional guardrails sit around the tier model:

- **Granular security rules**: Path-priority allow/deny rules for files and prefix-based allow/ask/deny rules for commands, with **deny rules always taking precedence**.
- **Sandbox and local execution modes**: Switch between sandboxed and local environments; under the sandbox, file, command, and network boundaries are enforced by the isolation layer. Every rejection explains why and leaves a recovery path (switch tiers or adjust rules) rather than locking workflows out.
- **Signed updates**: Installers and update manifests are signature-verified so tampered packages are refused, with support for forced updates and minimum runnable version enforcement.

---

## Plugins and Customization

LingXi's plugin architecture separates extensions from the host with scoped style isolation, covering both UI and agent capabilities:

- **UI & interaction slots**: Themes, dynamic backgrounds, input bar and message renderers, preview panel tabs, settings tabs, keybindings, slash commands, and floating windows.
- **Tools for agents**: Plugins can publish controlled tools to the model, allowing agents to invoke plugin capabilities directly during a turn.

> **The bigger shift: plugins can be written for you by an agent.**
> Describe the interface or capability you want, and an agent can generate a compliant plugin against the host contract — customizing your workspace and workflows to your habits without waiting on an official release.

The installer bundles an **interactive terminal** and a **3D model viewer** out of the box; the repository under `plugins/` also ships themes (Claude Code / Liquid Glass), Steam Wallpaper Engine integration, a desktop pet, a usage dashboard, and the minimal `plugins/_template` starter.

---

## Models and Privacy

### Role-Based Model Routing
- Supports multiple model providers with automatic model discovery or manual configuration.
- **Dedicated routing by role**: Beyond main chat, context compaction, instruction prediction, session naming, and memory distillation share a lightweight bypass model, while image generation and speech-to-text / text-to-speech take their own models.
- Adjust reasoning effort and context window tier **per session with immediate effect**, and enable prompt prefix caching to cut repeated context costs.

### Local-First Data & Authorized Remote Access
- **No accounts, no cloud sync**: Sessions, memory, and audit records stay on your local disk by default. LingXi never uploads your data — traffic only goes to model APIs, remote backends, or external services you explicitly configure.
- **Portable & cleanable**: Relocate the data directory to another drive, inspect per-category disk usage before cleaning up, and pack settings into a **passphrase-encrypted migration bundle** for another machine (no server-side storage; a lost passphrase cannot be recovered).
- **Explicitly authorized remote access**: Pair mobile clients or connect to remote backends over SSH tunnels using device public-key registration and one-time pairing codes; only registered devices are permitted, and access can be revoked at any time.

---

## Docs and Development

| Resource | Audience & Scope |
| :--- | :--- |
| **In-app guides** | Shipped with the installer; covers model setup, MCP, CLI, and plugin usage |
| [Core Mechanism Docs](docs/README.md) | For contributors and reviewers; problem-indexed guides to turn execution, approval, compaction, memory, skills, and team collaboration |
| [Plugin Authoring Guide](plugins/README.md) | Frontend plugin contract, slot catalog, style isolation, and packaging (starter at `plugins/_template`) |
| [CLI & Local Control Plane](packages/lx-cli/README.md) | `lx` CLI, `lx acp` bridge, credential handshake, and full HTTP + SSE contract |
| [GitHub Issues](https://github.com/yesnonononononi/LingXi/issues) | Bug reports, feedback, and feature requests |

**Building from source**: Requires local **JDK 21** and **Node.js 22**. Refer to the repository scripts and mechanism docs under `docs/` for development and packaging workflows.

---

## License

This project is licensed under the [MIT License](LICENSE).
