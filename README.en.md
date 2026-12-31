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
  <a href="#external-agents-and-teams">External agents &amp; teams</a> ·
  <a href="#permissions-and-security">Permissions &amp; security</a> ·
  <a href="#models-and-purpose-routing">Models</a> ·
  <a href="#data-and-privacy">Data &amp; privacy</a> ·
  <a href="#faq">FAQ</a> ·
  <a href="#license">License</a>
</p>

---

**LingXi** is a desktop Agent workbench that runs on your own machine: state the task in one sentence and the model plans
the steps, calls tools, rewrites files and runs checks locally — every step leaves a record you can review afterwards.
Conversations, memory, audit records and data live in your local user directory; nothing is uploaded to a cloud.

It is built for people who connect AI to their own code and files: developers, technical roles that must verify results,
and teams that want their data to stay local. There is nothing to prepare beforehand — install, configure a model, and start.

---

## Quick install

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
3. **Describe the task**: type the request; attach images or documents, paste long text, or reference workspace files with
   `@`; once a speech model is configured you can also dictate and listen to replies.
4. **Follow along and approve**: execution streams live; when a command or operation needs your decision, approving resumes
   from the interruption point, and a crash or restart resumes from the checkpoint.
5. **Accept or roll back**: review changed files and their diffs after each turn, revert file by file if needed (rollback
   covers changes made by tools, not changes produced by terminal commands), or fork a new session at any turn.

Everyday conveniences include in-session search and navigation, a side chat next to the main task, file preview with inline
comment review on the right, checklists and goal mode, unattended scheduled runs, usage audit, plus theme, background,
font scaling, shortcuts, notifications and interface language (简体中文 / English) in settings. When you need external
tools or a custom interface, connect MCP services, install plugins or write skills; workflows captured as skills load on
demand, while project knowledge and personal preferences accumulate through the three-tier memory.

---

## External agents and teams

LingXi does not only work on its own — it can bring **standard ACP external agents** (Google Antigravity, Claude Code and
others) into the same workflow.

### Connecting an external agent

Register the external agent in Settings → External connections: launch command and arguments, environment variables,
default model, approval policy and enabled state. LingXi performs a handshake to discover whether the agent accepts image
input and whether it can receive tool capabilities back, which determines the roles it can take in a team.

Two ways to use an external agent:

- **Direct conversation**: switch the executor in the input bar to an external agent for this turn. External sessions keep
  an independent context; local plan mode, the built-in browser, goal mode, context compaction, local MCP services and local
  permission tiers do not apply — permission is governed by that agent's entry under External connections. Skills can still
  be carried per turn, and session branching depends on what the agent declares.
- **Joining a team**: act as a team member receiving delegated work, or as team commander — see below.

### Teams

Team size and membership are configurable, and members can be local agents, external agents, or a mix of both:

- **How they work together**: members talk through collaboration files and messages; the commander can delegate subtasks,
  send collaboration mail, inspect a teammate's execution state and terminate an unsuitable teammate — no manual relay.
- **External agents can command too**: once the handshake succeeds, an external agent can assemble a mixed or all-external
  team and act as its commander, distributing and tracking work through the same collaboration actions.
- **Acceptance**: delivery is accepted against artifacts and verification records, not verbal claims; when a member stalls
  or drifts, the commander reassigns or retries, and work stops explicitly once the budget is exhausted.

### The other direction: external programs driving this machine

External agents, scripts or host programs can drive LingXi on this machine: the `lx` CLI suits command-line and scripted
agents, `lx acp` provides a standard ACP bridge, and the local HTTP interface is for programs that need their own control
over approvals and event streams. Approvals are never decided on your behalf — unattended runs require explicitly granting
approval-free execution.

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
  explains why and leaves a way back — switch tiers or adjust rules and continue.

### Updates and credentials

- **Update signature**: the client verifies the signature of the update manifest; tampered updates are refused. Forced
  updates and a minimum runnable version are supported.
- **Keys and tokens**: model keys and MCP credentials are stored only in your local configuration; OAuth tokens are stored
  separately and are not exported in a profile package.

---

## Models and purpose routing

- Multiple model providers; model lists can be fetched automatically or entered manually.
- Route by purpose: chat, the shared bypass model for context compaction, instruction prediction, session naming and memory
  distillation, plus separate models for image generation and speech input / read-aloud (Settings → Other model settings).
- Thinking effort and context window tier are adjustable per session and take effect immediately.
- Prompt prefix caching can be toggled on; cached requests cost less.

---

## Data and privacy

- **Local-first**: no account system and no cloud sync; sessions and audit records stay on this machine by default.
- **Relocatable data**: review per-directory usage in Settings → Data management and move the data root or skill directory
  to another drive.
- **Cleanup**: clear sessions, drafts and caches by category, with sizes shown before you confirm.
- **Profile transfer**: pack models, agents, teams, MCP services, external agents, personalization and user-level memory
  into a password-encrypted package and import it on another machine. There is no server side; a lost password cannot be
  recovered.
- **Explicit remote access**: only devices registered with an access code can reach this machine, and devices can be
  revoked at any time; remote backends connect over an SSH tunnel (Settings → Backends / Access code / Devices).

---

## FAQ

**Does it need the network?**
Yes — model inference and remote MCP services usually need network access. Sessions, memory and audit data still stay on
this machine.

**Is my data uploaded?**
Not by LingXi. Requests only go to addresses you configured yourself, such as a remote backend or an external service.

**What if a permission gets rejected?**
The rejection states the reason. Switch tiers or adjust security rules and continue — nothing is permanently locked.

**Can it run unattended?**
Yes: scheduled tasks run on a cadence with a chosen model and attached images, and goal mode keeps advancing against
explicit acceptance criteria with budgets and stall detection. External drivers never get automatic approval — that has to
be granted explicitly.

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
  pipeline, tool approval, context compaction, memory and skills, and sub-agent delegation and team collaboration.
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
