---
name: browser-control
description: Control guidelines for the built-in browser (lingxi-browser MCP): ref semantics, incremental snapshots, high-frequency tool signatures, browser_batch hard constraints, and mid-task user handoff (browser_wait_user / require_choice); read this before navigating, filling forms, clicking, waiting, or reading pages with browser_* tools.
---

# Built-In Browser Control Guidelines

Applies when using `browser_*` tools to navigate, fill forms, click, wait, and debug pages in the built-in browser.

## Goal

A browser task should take at most **4 model turns** by default. Slowness usually comes from calling `search_tool` or spending a thinking turn on each step, not from the tools themselves.

## High-Frequency Tool Reference (Do Not Call `search_tool` One by One)

The signatures below are authoritative: **invoke them directly via `call_tool` without re-probing with `list_mcp_tools` or `search_tool`**. Only when you need tools outside this table (`browser_console` / `browser_network` / `browser_screenshot` / `browser_tabs` / `browser_scroll` / `browser_press_key`), fetch them in a single `search_tool` call on turn 1:

- `mcp_lingxi-browser_browser_navigate`: `{ action?: "goto"|"back"|"forward"|"reload", url?, newTab?: false, waitUntilLoad?: true, returnSnapshot?: true, tabId? }`
- `mcp_lingxi-browser_browser_query`: `{ format?: "tree"|"json", within?, selector?, limit?: 60, includeDetails?: false, tabId? }` (returns interactive element `ref`s, scroll position, and full-page `textExcerpt`)
- `mcp_lingxi-browser_browser_fill`: `{ ref?, selector?, label?, placeholder?, within?, value?, fields?, clear?: true, delayMs?, submit?: false, fallbackSetter?: false, returnSnapshot?: true, dialogAction?: "dismiss"|"accept", tabId? }` (omit locators to type directly into the currently focused element/canvas)
- `mcp_lingxi-browser_browser_click`: `{ ref?, selector?, role?, text?, within?, index?: 0, returnSnapshot?: true, dialogAction?: "dismiss"|"accept", tabId? }`
- `mcp_lingxi-browser_browser_wait`: `{ selector?, text?, stableMs?: 1200, returnText?: true, timeoutMs?: 20000, ms?, tabId? }` (for streaming/SPA responses, pass `stableMs` to wait until text stops changing and return `textExcerpt` directly; do **not** use for manual user actions)
- `mcp_lingxi-browser_browser_batch`: `{ items?: [{...}, ...], actions: [{ tool: "browser_fill", args: {...} }, ...], defaultDelayMs?: 0, snapshotAtEnd?: true, stopOnError?: true, dialogAction?: "dismiss"|"accept", tabId? }` (inner `tool` uses short names like `browser_fill` / `browser_wait`; plain mode max 100 steps, or pass `items` up to 100 rows × template `actions` up to 300 expanded steps using `{{key}}` / `{{json:key}}` / `{{index}}` / `{{item}}`)
- `mcp_lingxi-browser_browser_evaluate`: `{ expression, world?: "isolated"|"main", dialogAction?: "dismiss"|"accept", tabId? }`
- `mcp_lingxi-browser_browser_wait_user`: `{ instruction, tabId? }` (suspends execution in LingXi sessions and opens a floating browser card so the user can manually complete login/QR/2FA/CAPTCHA/password/payment/review in place and click Done; resumes automatically in the same run with the user's optional note plus the current page title, URL and tab ID). **Pass the current `tabId`** whenever you already have it: it is the only page marker that comes back when the frontend cannot read the active tab.

## User Handoff & Mid-Task Questions (Three-Exit Contract — Do Not End the Turn Early)

Every browser task turn has **only three valid exits**:
1. **Manual page interaction required (login/QR sign-in, SMS/email code, 2FA, CAPTCHA/slider, password entry, payment, or page review)** → **immediately call `mcp_lingxi-browser_browser_wait_user({ instruction, tabId? })`** to suspend execution in place. **Never** end your turn with a plain-text reply asking the user to act and message you back, do **not** first list "option 1/2/3" in plain text or ask via `require_choice` whether they want to log in, and **never** tell the user in plain text to "click `browser_wait_user`"—it is a tool you invoke, not a UI button.
2. **Missing user input, form field values, or mid-task decision (account name, name/email/region, or strategy/branch choice not solved by handing over the page)** → **immediately call `require_choice`** (mirrored as a browser floating card while controlling the browser) so execution pauses and resumes seamlessly in the same run. Omit `options` when collecting free-text fields, and emit multiple `require_choice` calls in the same turn for multiple independent fields instead of stuffing placeholder templates into one option list. **Never** break continuity by ending the turn with plain-text questions.
3. **Final plain-text reply (ending execution)** → allowed **only** when the user's goal is completed and verified on the page, an unrecoverable blocker prevents further progress (e.g., `browser_wait_user` rejected in unattended mode), or the user explicitly cancels/stops.

- **Keep `instruction` concise and actionable**: write one clear sentence telling the user exactly what to do on the current page (shown directly on the browser floating card, e.g., `"请在当前页面完成 DeepSeek 登录，完成后点击「已完成」"`).
- **After `browser_wait_user` resumes**:
  - If the user completed the step, the page may have navigated or re-rendered (old `ref`s can be stale)—read the returned note and page context (title/URL/tabId) and use that `tabId` for the next `browser_*` call so you stay on the page the user actually worked on, call `browser_query` once if needed, and immediately continue finishing the original task.
  - If the user cancelled or gave an alternative instruction in their note, follow their note instead of re-prompting the same step.
  - Only stop and report the blocker in a final reply when `browser_wait_user` itself is rejected because the run is unattended/non-interactive.
- **`browser_wait_user` cannot be placed inside `browser_batch`**: call it as a standalone tool call.

## Hard Constraints

1. **Whenever 2+ steps are known in advance, send them in a single `browser_batch`.** Supports click / fill / press_key / wait / scroll / navigate / query / screenshot / evaluate / console / network up to 100 steps in plain mode, or up to 100 `items` × template `actions` (max 300 expanded steps) in data-driven mode; nesting `browser_batch`, `browser_tabs`, or `browser_wait_user` is not allowed. The batch ends with an incremental change snapshot (`snapshotAtEnd` defaults to true), so the batch itself is the observation step.
2. **Action results already include observations—do not re-verify.** The `snapshot` returned by `browser_click` / `browser_fill` / `browser_scroll` / `browser_batch` contains only elements **added, changed, or removed** since the previous snapshot (`changedOnly: true`): elements carry their `ref` and latest state (`checked` / `expanded` / `value`, etc.), and departed refs appear in `removedRefs`. Use those refs directly for the next step; do not call `browser_query`, `browser_wait`, or `browser_screenshot` just to confirm the outcome. Pass `returnSnapshot: false` to suppress it.
3. **`ref` values are stable across queries.** The same element always keeps the same ID (`e1`, `e2`...), strictly increasing and never recycled; once an element leaves the DOM, its old ref raises `REF_STALE` instead of pointing to another element. Do not re-query the page just to "refresh refs".
4. **Use `browser_query` to locate elements, not screenshots.** `browser_query` returns visible interactive elements, scroll position, and a page text excerpt. Reserve `browser_screenshot` for visual/layout inspection; by default it captures the actual live viewport at 1:1 CSS coordinates (up to 1600px wide), and if `width != panelViewport.width` (e.g., ultra-wide screen or explicit `maxWidth`), scale coordinates by `panelViewport.width / width` before calling `browser_click(x, y)`.
5. **Always use `browser_fill` for input fields.** It locates by `ref` / `label` / `placeholder` / `selector`, clears and fills the value, and reads back `valueLength` (`submit: true` submits in the same call); omit locators to type directly into a focused canvas / non-DOM target, and reserve `browser_press_key` for when a non-Enter key (Escape, ArrowDown, etc.) is genuinely needed. The result reports `channel`: it types through CDP `insertText` first, then through real key events when the element ignores it (masked phone inputs, password-strength widgets). **Never hand-write `HTMLInputElement.prototype.value` + synthetic `input`/`change` through `browser_evaluate`** — that tears React/Vue controlled forms apart; if real typing and key events both leave `valueLength` empty the call already fails with `FILL_VALUE_NOT_STICKY`, and only a plain HTML form that genuinely ignores key events justifies retrying with `fallbackSetter: true`. If filling a password field is rejected with `CONFIRMATION_REQUIRED`, call `browser_wait_user` so the user enters it manually in the page.
6. **Wait conditionally; use `stableMs` + `returnText` for streaming responses.** After submitting a prompt or triggering async rendering, use `browser_batch([browser_fill(..., submit: true), browser_wait({ stableMs: 1200, timeoutMs: 25000, returnText: true })])` to get the full response in one step; do not blind-sleep with `ms` and do not spend a separate turn between `fill` and `wait`. Do **not** pass `text`/`selector` together with `stableMs`: a page holding a per-second countdown never settles, so the call runs to `timeoutMs` and returns `settled: false` for nothing. Use `text`/`selector` alone when you know what to wait for.
7. **Avoid fragile last-node selectors when reading body text.** Prefer `textExcerpt` from `browser_wait(..., returnText: true)` or `browser_query`. When `browser_evaluate` is genuinely required, collect the full container or the tail of `document.body.innerText` in one call—**never** use `[class*="..."]` with `els[els.length - 1]` (which easily hits citation badges or nested children).
8. **Read logs only when full history is needed.** Action results already include `newErrors` (filtered to exclude noisy third-party connection resets). Use `browser_console` / `browser_network` for the full buffer, and pass `requestId` to `browser_network` to inspect a specific request's headers and body.
9. **For iframe / frameset wrapper pages, use piercing lookup instead of raw DOM queries.** Frame piercing works on `browser_query`, snapshots, and `lx.find` / `lx.findAll`; raw `document.querySelectorAll` only scans the top document and finds nothing inside frames—use `lx.findAll(selector)` for links and form controls.
10. **Pack all inspection of the same page into one `browser_evaluate`.** When inspecting a static form, fetch radio/checkbox groups (values and labels), hidden inputs, submit handler name, and whether `confirm` / `alert` is called in a single call; do not send multiple single-point probes to the same page.
11. **Use data-driven `items` in `browser_batch` for homogeneous repeated tasks (≥3 items).** Pass the dataset once in `items` and write the per-item step sequence once in `actions` using `{{key}}` (exact value or string interpolation) and `{{json:key}}` (safe JS literal inside `browser_evaluate`); never copy-paste the same JS snippet across 10–30 steps or split homogeneous rows across multiple turns. When navigating between pages inside a batch, rely on `browser_click(..., waitForNavigation: true)` or `browser_wait({selector/text})`—never stack blind `browser_wait({ms})` with an in-script polling loop.
12. **Never retype a long URL or token by hand.** Verification links, JWTs and signed URLs of a few thousand characters cannot be transcribed through `browser_navigate` without corrupting a character — the failure then surfaces as an unrelated server error and costs a whole re-run. Navigate inside the page instead: assign the string you just read (`location.href = <value>`) or click the link element, so the value never passes through the model. Tool results clip page-state URLs to 200 characters and set `urlTruncated` / `urlLength`; read the full value with `browser_evaluate` (`location.href`, or the anchor's `href`) only when you genuinely need it.

## Execution Worlds and Page Dialogs

- **Execution world (`browser_evaluate`)**: Defaults to `world: "isolated"` (isolated world with built-in `lx.*` and stable `ref`s). Use `world: "main"` to inspect or invoke functions and globals attached to the page's main `window`; the main world does not inject the `lx` SDK (no `lx` lookup or `ref`), and the response reports `world` and `lxAvailable: false`. Invalid `world` values fail with `INVALID_ARGUMENT`.
- **Page dialogs (`confirm` / `alert` / `prompt` / `beforeunload`)**: `browser_click`, `browser_fill`, `browser_evaluate`, and `browser_batch` support `dialogAction?: "dismiss" | "accept"`. A top-level `dialogAction` on `browser_batch` applies to child actions that omit it, while a child action's explicit value takes precedence. While under agent control, omitting `dialogAction` or setting `"dismiss"` auto-dismisses dialogs without timing out—no need to override `window.confirm`; pass `dialogAction: "accept"` explicitly when confirming a dialog. Native browser dialogs remain active when not under agent control. Triggered dialogs are returned in the response `dialogs` array (each with `type` / `message` / `accepted`).

## Standard Workflow

1. Open the page directly with `browser_navigate` (includes load wait and initial `snapshot`) to obtain `ref`s.
2. If the page redirects to login/QR/2FA/CAPTCHA or requires sensitive manual input, call `mcp_lingxi-browser_browser_wait_user` immediately to suspend and let the user act in place; when execution resumes, call `browser_query` if the page changed and continue the task.
3. Combine the next 2..N known steps into a single `browser_batch` (e.g., `fill(submit: true)` + `wait(stableMs: 1200, returnText: true)`).
4. Decide the next action directly from `textExcerpt` or `snapshot.elements`; do not click refs listed in `removedRefs`.
5. Check error codes first on failure: `REF_STALE` means the element left the DOM or the page navigated—call `browser_query` once and continue; `CONFIRMATION_REQUIRED` on a password field means hand off via `browser_wait_user`.

## Anti-Patterns (Each Wastes a Full Turn)

- Ending the turn with a plain-text reply (or numbered 1/2/3 choices) when hitting a login page, QR code, CAPTCHA, 2FA, or password box instead of calling `mcp_lingxi-browser_browser_wait_user` to pause and resume seamlessly, or mentioning `browser_wait_user` / `require_choice` in plain text as if they were buttons for the user to click.
- Asking "do you want to log in?" in plain text or `require_choice` before calling `browser_wait_user`, or polling for manual user actions with `browser_wait`.
- Ending the turn with a plain-text mid-task question (including asking for form field values like account name, name, or email) instead of calling `require_choice` to suspend and continue in the same run.
- Calling `search_tool` before every single `browser_*` step.
- Doing click / fill → think → wait → think → evaluate one step at a time.
- Calling `browser_query` again just to verify a checkbox is checked (the click `snapshot` already includes `checked`).
- Using screenshots to find buttons or links.
- Splitting form entry into "click to focus + separate keystrokes" when `browser_fill` does it in one step.
- Blind-waiting with `browser_wait({ms: 6000})` for streaming answers instead of `stableMs` + `returnText`.
- Calling `search_tool` for `browser_*` signatures already documented in this skill.
- Using `document.querySelectorAll` instead of `lx.findAll` on frameset/iframe pages.
- Sending 3–4 separate `browser_evaluate` turns against the same form (radios → hidden inputs → script → score).
- Splitting 4 homogeneous pages into 2 separate `browser_batch` calls.
