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
  Conversations, memory, audit records and data stay on this machine
</p>

<p align="center">
  <a href="README.md">简体中文</a> | <strong>English</strong>
</p>

<p align="center">
  <a href="https://github.com/yesnonononononi/LingXi/releases/latest">
    <img src="https://img.shields.io/badge/Release-v0.0.42-0078D4?style=flat-square" alt="Release v0.0.42" />
  </a>
  <img src="https://img.shields.io/badge/Platform-Windows%20x64-1D1D1F?style=flat-square" alt="Platform: Windows x64" />
  <img src="https://img.shields.io/badge/Data-Local--first-2F6F4F?style=flat-square" alt="Local-first" />
  <a href="#license">
    <img src="https://img.shields.io/badge/License-MIT-blue?style=flat-square" alt="License: MIT" />
  </a>
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> ·
  <a href="#external-agents-and-teams">External agents &amp; teams</a> ·
  <a href="#core-capabilities">Core capabilities</a> ·
  <a href="#permissions-and-security">Permissions &amp; security</a> ·
  <a href="#plugins-and-customization">Plugins</a> ·
  <a href="#models">Models</a> ·
  <a href="#data-and-privacy">Data &amp; privacy</a> ·
  <a href="#license">License</a>
</p>

---

**LingXi** is a desktop Agent workbench that runs on your own machine: state the task in one sentence and the model plans
the steps, calls tools, rewrites files and runs checks locally — every step leaves a record you can review afterwards.
Conversations, memory, audit records and data live in your local user directory; nothing is uploaded to a cloud.

It is built for people who connect AI to their own code and files: developers, technical roles that must verify results,
and teams that want their data to stay local. Install and go — nothing to prepare beforehand. Installers are published on
[GitHub Releases](https://github.com/yesnonononononi/LingXi/releases/latest) as a per-user install with no administrator
rights needed.

---

## Quick start

1. Download `LX.Setup.0.0.42.exe` from [GitHub Releases](https://github.com/yesnonononononi/LingXi/releases/latest)
   and install it — per-user, no administrator rights needed.
2. Launch `LX`, pick a model provider and enter your API key.
3. Bind the session to a project workspace, choose a permission tier (Approval mode is the recommended default) and
   describe the task in the input bar.
4. Execution streams in real time; commands and operations that need your decision pause and then resume from the
   interruption point, with results and changes reviewable turn by turn.

---

## External agents and teams

LingXi can bring external agents straight into one place — any agent speaking standard ACP works, for example Codex (the
official ACP adapter of OpenAI Codex CLI), Google Antigravity (native ACP) and Claude Code.

External agents keep their own harness. LingXi does not intrude on or rework their internals or tuning: it only speaks the
standard protocol for sessions, capability discovery and permission policy — what input an agent accepts and whether it can
receive tool capabilities is settled in the handshake, and the agent keeps working its own way, so upgrades stay independent.

The benefits are concrete:

- **No more jumping between windows**: external agents and local agents run in the same interface — sessions, progress,
  approvals and artifacts in one place, instead of cross-checking a terminal, an IDE, a browser and several agent clients.
- **Teams across harnesses**: agents from different harnesses join the same team, delegating, messaging and accepting each
  other's work to finish one task — instead of working separately and being stitched together by hand.
- **External agents can command too**: once the handshake succeeds, an external agent can assemble a mixed local/external
  team or an all-external team and act as its commander, distributing and tracking work the same way.

Team size and membership are freely configurable, with local agents and external agents mixed at will. Collaboration happens
through collaboration files and messages: the commander can delegate subtasks, send collaboration mail, inspect a
teammate's execution state and terminate an unsuitable teammate, with no manual relay. Delivery is accepted against
artifacts and verification records, not verbal claims; a stalled or drifting member gets reassigned, and work stops
explicitly once the budget is exhausted.

The direction can be reversed: external agents, scripts or host programs can drive LingXi on this machine over a command
line, an ACP bridge or the local interface. Approvals are never decided on your behalf — unattended runs require explicitly
granting approval-free execution.

---

## Core capabilities

**Execution and intervention.** Thinking, tool calls and file changes stream in real time rather than waiting for the turn
to end. Risky operations pause for confirmation and resume from the interruption point once approved; a crash, a dropped
connection or a restart resumes from the checkpoint. Every turn records which files were touched, what the diff looks like
and whether it can be reverted — rollback covers changes made by tools, not changes produced by terminal commands. Any
turn can be forked into a new session, a side chat can run next to the main task, and specific lines in the file preview
can be commented on and sent as one targeted request.

**Autonomous progress.** When acceptance criteria are explicit, goal mode keeps advancing until they are met, with budgets
and stall detection. Multi-step work is tracked by a checklist that records progress without blocking execution, and
scheduled tasks run unattended on a cadence with results pushed to the desktop. Input accepts images, documents, long pasted
text and workspace file references, and with a speech model configured you can dictate and listen to replies.

**Workspaces and version control.** Sessions bind to a project workspace; the file tree, preview, branch diffs, staging and
commits, pulls, and worktrees for parallel tasks all live in the same interface, with a local interactive terminal opened in
the preview panel and following the workspace directory.

**Context and knowledge.** Three-tier memory carries user preferences, project knowledge and daily work memory separately,
each with its own capacity watermark and automatic trimming. Workflows become skills loaded on demand while behavioral
preferences are injected every turn, and an agent library stores different personas and tool scopes. Context usage is
visible in real time, with explicit boundaries on what gets packed in, when compaction happens and what survives it; usage
is attributed per turn and rolled up into daily consumption stats.

---

## Permissions and security

| Tier | Files and search | Command execution |
| :--- | :--- | :--- |
| **Read-only access** | Read and search only; file writing disabled | Not available |
| **Approval mode** | Writes confined to the workspace; out-of-scope paths rejected | Every command needs confirmation |
| **Risky approval** | Writes confined to the workspace; out-of-scope paths rejected | Only risky commands need confirmation |
| **Full access** | Absolute paths outside the workspace become readable and writable | No per-command approval; custom deny rules still apply |

Tiers apply per turn, and a rule layer sits above them: files are allowed or denied by path priority, commands are allowed,
queried or denied by prefix with deny taking precedence. The execution environment can switch between sandbox and local;
under the sandbox, file, command and network policy is enforced by the isolation layer. Commands and tool calls get a risk
judgment first, and anything risky waits for a human decision; a rejection explains why and leaves a way back — switch
tiers or adjust rules and continue, nothing gets permanently locked.

Updates and their manifest are signature-checked, so tampered updates are refused, with forced updates and a minimum
runnable version supported.

---

## Plugins and customization

Plugins are how the interface and capabilities you want get built in: themes, backgrounds, input bar and message rendering,
settings pages, preview panel tabs, shortcuts, floating windows and custom commands — and they can publish tools to the
model, so an agent can call capabilities that live inside your plugin. Plugins are separated from the host and their styles
are isolation-constrained, so the host UI stays clean.

The bigger point: **plugins can be written for you by an agent**. Describe the effect you want and the agent produces a
plugin against the host plugin contract — personalized UI and parts of the behavior tailored to your habits, without
waiting on an official release. Bundled plugins already cover a terminal, wallpaper, themes, a desktop pet, a usage
dashboard and a 3D viewer.

---

## Models

Multiple providers are supported, with model lists fetched automatically or entered manually. Models are routed by purpose:
besides chat, context compaction, instruction prediction, session naming and memory distillation share one bypass model,
while image generation and speech input / read-aloud take their own. Thinking effort and context window tier are adjustable
per session and take effect immediately; prompt prefix caching can be enabled so cached requests cost less.

---

## Data and privacy

Local-first: there is no account system and no cloud sync, and sessions, memory and audit records live on this machine by
default. Nothing is uploaded by LingXi — requests only go to addresses you configured yourself, such as a remote backend or
an external service. The data directory can move to another drive, cleanup runs per category with sizes shown first, and
configuration can be packed into a passphrase-encrypted bundle for another machine, with no server side and no way to
recover a lost passphrase. Remote access needs explicit authorization: only registered devices can reach this machine, and
devices can be revoked at any time.

---

## Docs and feedback

- In-app guides ship with the installer, covering model configuration, MCP setup and other operational details.
- Mechanism docs (for contributors and reviewers): [docs/README.md](docs/README.md) indexes topics such as the turn
  pipeline, tool approval, context compaction, memory and skills, and sub-agent delegation and team collaboration.
- Plugin authoring guide: [plugins/README.md](plugins/README.md); `plugins/_template` is the smallest starting point.
- Building from source: follow the mechanism docs under `docs/` and the repository scripts; a local JDK 21 and Node.js 22
  are required.
- Feedback and issues: [GitHub Issues](https://github.com/yesnonononononi/LingXi/issues).

---

## License

This project is distributed under the [MIT License](LICENSE).
