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
  <a href="#quick-install">Quick install</a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="#feature-overview">Features</a> ·
  <a href="#permissions-and-security">Permissions &amp; security</a> ·
  <a href="#models-and-purpose-routing">Models</a> ·
  <a href="#data-and-privacy">Data &amp; privacy</a> ·
  <a href="#extending-lingxi">Extending</a> ·
  <a href="#faq">FAQ</a> ·
  <a href="#license">License</a>
</p>

---

**LingXi** is a desktop Agent workbench that runs on your own machine: state the task in one sentence and the model plans
the steps, calls tools, rewrites files and runs checks locally — every step leaves a record you can review afterwards.
Conversations, memory, audit records and data live in your local user directory; nothing is uploaded to a cloud.

It is built for people who connect AI to their own code and files: developers, technical roles that must verify results,
and teams that want their data to stay local. There is nothing to prepare beforehand — install, configure a model, and start.

## How it differs from web chat products

| | LingXi | Web chat product |
| :--- | :--- | :--- |
| Data location | Local user directory | Vendor servers |
| Can it touch your files and code | Yes, bounded by permission tiers and security rules | No |
| Extensibility | Your own MCP services, plugins and skills | Whatever the vendor ships |
| Execution record | Every tool call, file change and token count is reviewable | Usually not |
| Unattended runs | Scheduled tasks and goal loops | Generally not |

---

## Quick install

### Download the installer

1. Open [GitHub Releases](https://github.com/yesnonononononi/LingXi/releases/latest) and download `LX.Setup.0.0.42.exe`.
2. Run it. The install is per-user and lands under your user directory; no administrator rights are needed.
3. Launch `LX`, pick a model and enter your key to get started.

> The same release also ships the update manifest and backend runtime bundles for remote-backend scenarios.

### Where your data lives after install

| Location | Contents |
| :--- | :--- |
| `~/.lingxi/config` | Models and providers, MCP services, personalization, agents, workspaces, teams, external agents |
| `~/.lingxi/data` | Sessions, messages, audit and token usage |
| `~/.lingxi/skill` | Your skill directory (bundled skills rank after it; same-named skills resolve to your directory) |
| `~/.lingxi/logs` | Runtime logs |

> Configuration and data always live outside the install directory, so updates never overwrite your settings or data.
> The whole data root can be relocated in Settings → Data management, or pinned with the `LINGXI_HOME` environment variable.

---

## Getting started

1. **Pick a workspace**: bind the session to a project directory so the model can read and write there.
2. **Pick a model and permission tier**: choose the model and thinking effort in the input bar, and pick a permission tier
   (Approval mode is the recommended default).
3. **Describe the task**: type the request; attach images or documents, paste long text, or reference workspace files with `@`.
4. **Follow along and approve**: execution streams live; when a command or operation needs your decision, approving resumes
   from the interruption point.
5. **Accept or roll back**: review changed files and their diffs after each turn, revert file by file if needed, or fork a
   new session at any turn.

---

## Feature overview

### Conversation and execution

- **Streaming execution**: thinking, tool calls and file changes render live instead of waiting for the turn to end.
- **Models and thinking effort**: switch between providers, adjust thinking effort and the context window tier.
- **Multimodal input**: images, documents, long pasted text and workspace file references; voice input and read-aloud
  work once a speech model is configured.
- **Prompt optimization**: optimize the current input, preview it, then decide whether to replace.
- **Instruction prediction**: suggests the next input after each turn; press Tab to fill.
- **Search and locate**: in-session search hits jump straight to the message.
- **Interrupt and recovery**: after a crash, a dropped connection or a restart, execution resumes from the checkpoint.
- **Tool approval**: risky operations pause for your decision, then resume from the interruption point instead of restarting.
- **Auditable file changes**: which files a turn touched, what the diff looks like and whether it can be reverted all live in
  one record; rollback covers changes made by tools, not changes produced by terminal commands.
- **Session branching and resend**: fork a new session at any turn, or rewrite a prompt and run again.
- **Side chat**: a parallel conversation next to the main task — inherits context without interrupting the main session.
- **Inline comment review**: comment on specific lines in the file preview and send them as one targeted request.

### Autonomous progress

- **Goal mode**: keeps advancing automatically when acceptance criteria are explicit, with budgets and stall detection.
- **Plan mode**: produce a plan before acting; trigger it with `/plan` in the input bar.
- **Checklist**: progress tracking for multi-step tasks (it records progress, it does not block execution).
- **Scheduled tasks**: unattended recurring runs with a chosen model and attached images; results notify the desktop.

### Collaboration

- **Sub-agent delegation**: hand well-scoped work to other agents in the team and let them run asynchronously; delivery is
  accepted against artifacts.
- **Team collaboration**: team size is configurable, members negotiate through collaboration files and messages, and the
  commander accepts against artifacts and verification records.
- **External agents**: delegate work to external agents (ACP), or drive this machine from external programs via the `lx` CLI.

### Workspaces and version control

- **Multiple workspaces**: one workspace per project, with sessions bound to their directory.
- **File preview**: images, documents, code and diffs open in the right-hand preview panel with search and navigation.
- **Version control view**: review branch diffs, stage changes, commit and pull updates, and create worktrees for parallel
  tasks (Settings → Version control).

### Context and knowledge

- **Three-tier memory**: user-level preferences, project knowledge base and daily work memory live in separate directories,
  each with its own capacity watermark and automatic trimming.
- **Skills**: write recurring workflows as skills loaded on demand; behavioral preferences are injected every turn.
- **Agent library**: store different personas and tool scopes and switch per session.
- **Context assembly and compaction**: what gets packed in, when compaction happens and what survives it all have explicit
  boundaries; context usage is visible in real time.
- **Usage audit**: how much a turn spent and which segment it went to, rolled up into daily consumption stats.

### Integrations

- **MCP services**: connect remote or local external tool services, with static credentials or browser-based OAuth.
- **Browser automation**: let the model operate web pages directly; when a page needs a human (login, CAPTCHA, 2FA,
  payment), the run suspends in place and continues in the same turn once you finish in the built-in browser
  (Settings → Browser & automation).
- **Local terminal**: an interactive terminal inside the preview panel that follows the workspace directory.
- **Purpose-specific models**: besides the chat model, configure a shared bypass model for compaction, instruction
  prediction, session naming and memory distillation, plus separate image and speech models
  (Settings → Other model settings).
- **Remote access**: pair a phone or another device with a one-time access code; every device is registered individually and
  revocation takes effect immediately.
- **Remote backends**: point the UI at a backend on another machine over an SSH tunnel (Settings → Backends).

### Personalization

- **Identity and style**: custom assistant name, form of address and reply style (Settings → Personalization → Identity & style).
- **Appearance**: light/dark or follow-system theme, custom background, font scaling, built-in and plugin themes, plus
  optional widgets such as a desktop pet.
- **Notifications**: desktop notifications and sounds; closing the window can minimize to tray, and the app can stay awake
  while running.
- **Shortcuts**: remap common actions, with conflict detection (Settings → Personalization → Shortcuts).
- **Language**: 简体中文 / English.
- **Plugins**: bundled plugins for terminal, wallpaper, themes, desktop pet, usage dashboard and a 3D viewer, plus support
  for installing third-party plugins.

---

## Permissions and security

### Permission tiers (applied per turn)

| Tier | Files and search | Command execution |
| :--- | :--- | :--- |
| **Read-only access** | Read and search only; file writing disabled | Not available |
| **Approval mode** | Writes confined to the workspace; out-of-scope paths rejected | Every command needs confirmation |
| **Risky approval** | Writes confined to the workspace; out-of-scope paths rejected | Only risky commands need confirmation |
| **Full access** | Absolute paths outside the workspace become readable and writable | No per-command approval; custom deny rules still apply |

### Security center

- **File security**: allow or deny paths by priority (read, write, delete), with presets and custom rules.
- **Command security**: allow, ask or deny by command prefix, deny taking precedence; approval re-checks deny rules.
- **Sandbox**: switch the execution environment between sandbox and local; under the sandbox, file, command and network
  policy is enforced by the isolation layer, while in local mode the permission tiers and security rules still apply.
- **Approval**: commands and tool calls get a risk judgment first; anything risky waits for your decision, and a rejection
  explains why and leaves a way back.

### Updates and credentials

- **Update signature**: the client verifies the signature of the update manifest; tampered updates are refused. Forced
  updates and a minimum runnable version are supported.
- **Keys and tokens**: model keys and MCP credentials are stored only in your local configuration; OAuth tokens are stored
  separately and are not exported in a profile package.

---

## Models and purpose routing

- Multiple model providers; model lists can be fetched automatically or entered manually.
- Route by purpose: chat, context compaction, instruction prediction, session naming, memory distillation, image
  generation, and speech input and read-aloud each take their own model.
- Thinking effort and context window tier are adjustable per session and take effect immediately.
- Prompt prefix caching can be toggled on; cached requests cost less.

---

## Data and privacy

- **Local-first**: no account system and no cloud sync; sessions and audit records stay on this machine by default.
- **Relocatable data**: review per-directory usage in Settings → Data management and move the data root or skill directory
  to another drive.
- **Cleanup**: clear sessions, drafts and caches by category, with sizes shown before you confirm.
- **Profile transfer**: pack models, agents, teams, MCP services, personalization and user-level memory into a
  password-encrypted package and import it on another machine. There is no server side; a lost password cannot be recovered.
- **Explicit remote access**: only devices registered with an access code can reach this machine, and devices can be
  revoked at any time.

---

## Extending LingXi

| Extension | What it does | Where |
| :--- | :--- | :--- |
| **MCP services** | Give the model external tools (docs, code hosting, browser automation services) | Settings → MCP services |
| **Plugins** | Add themes, backgrounds, desktop pet, terminal, dashboards, custom settings pages and UI slots, and publish tools to the model | Settings → Plugin management |
| **Skills** | Encode workflows and behavioral rules as skills loaded on demand | Settings → Skills |
| **External agents / CLI** | Let external agents join this machine, or drive this machine from external programs via the `lx` CLI | Settings → Teams / External connections |

Configuration details ship with the client as in-app guides; plugin authoring is documented in
[plugins/README.md](plugins/README.md).

---

## FAQ

**Does it need the network?**
Yes — model inference and remote MCP services usually need network access. Sessions, memory and audit data still stay on
this machine.

**Is my data uploaded?**
Not by LingXi. Requests only go to addresses you configured yourself, such as a remote backend or an external service.

**What if a permission gets rejected?**
The rejection states the reason. Switch tiers or adjust security rules and continue — nothing is permanently locked.

**How do I move to a new machine?**
Export an encrypted profile package from Settings → Data management → Transfer, then import it on the new machine and
re-enter the passphrase. Session history is not part of the package.

**Can I use it from a phone?**
Yes. Generate a one-time access code in Settings → Access code, pair the phone or another device, and revoke registered
devices at any time in Settings → Devices.

**Where are model keys stored?**
Only in your local configuration under the user directory; the UI shows them masked.

**What if an update fails or a version warning appears?**
The client only accepts a validly signed update manifest. Check the current version and check for updates in
Settings → General → Update.

---

## Docs and feedback

- In-app guides: shipped with the installer, covering model configuration, MCP setup and other operational details.
- Mechanism docs (for contributors and reviewers): [docs/README.md](docs/README.md) indexes topics such as the turn
  pipeline, tool approval, context compaction, memory and skills, and permission boundaries by question.
- Plugin authoring guide: [plugins/README.md](plugins/README.md).
- Building from source: follow the mechanism docs under `docs/` and the repository scripts; a local JDK 21 and Node.js 22
  are required.
- Feedback and issues: [GitHub Issues](https://github.com/yesnonononononi/LingXi/issues).

---

## Releases and updates

- Versions follow the installer published on [GitHub Releases](https://github.com/yesnonononononi/LingXi/releases), tagged
  like `v0.0.42`.
- The client checks for and downloads updates automatically; they take effect after a restart, and mandatory versions are
  announced explicitly.

---

## License

This project is distributed under the [MIT License](LICENSE).
