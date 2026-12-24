---
name: browser-control
description: Control guidelines for the built-in browser (lingxi-browser MCP): ref semantics, incremental snapshots, high-frequency tool signatures, and browser_batch hard constraints; read this before navigating, filling forms, clicking, waiting, or reading pages with browser_* tools.
---

# Built-In Browser Control Guidelines

Applies when using `browser_*` tools to navigate, fill forms, click, wait, and debug pages in the built-in browser.

## Goal

A browser task should take at most **4 model turns** by default. Slowness usually comes from calling `search_tool` or spending a thinking turn on each step, not from the tools themselves.

## High-Frequency Tool Reference (Do Not Call `search_tool` One by One)

The signatures below are authoritative: **invoke them directly via `call_tool` without re-probing with `list_mcp_tools` or `search_tool`**. Only when you need tools outside this table (`browser_console` / `browser_network` / `browser_network_detail` / `browser_screenshot` / `browser_tabs`), fetch them in a single `search_tool` call on turn 1:

- `mcp_lingxi-browser_browser_navigate`: `{ action?: "goto"|"back"|"forward"|"reload", url?, newTab?: false, waitUntilLoad?: true, returnSnapshot?: true, tabId? }`
- `mcp_lingxi-browser_browser_query`: `{ selector?, limit?: 60, includeDetails?: false, tabId? }` (returns interactive element `ref`s, scroll position, and full-page `textExcerpt`)
- `mcp_lingxi-browser_browser_fill`: `{ ref?, selector?, value, clear?: true, submit?: false, returnSnapshot?: true, dialogAction?: "dismiss"|"accept", tabId? }`
- `mcp_lingxi-browser_browser_click`: `{ ref?, selector?, index?: 0, returnSnapshot?: true, dialogAction?: "dismiss"|"accept", tabId? }`
- `mcp_lingxi-browser_browser_wait`: `{ selector?, text?, stableMs?: 1200, returnText?: true, timeoutMs?: 20000, ms?, tabId? }` (for streaming/SPA responses, pass `stableMs` to wait until text stops changing and return `textExcerpt` directly; max `timeoutMs` is 30000)
- `mcp_lingxi-browser_browser_batch`: `{ items?: [{...}, ...], actions: [{ tool: "browser_fill", args: {...} }, ...], defaultDelayMs?: 0, snapshotAtEnd?: true, stopOnError?: true, dialogAction?: "dismiss"|"accept", tabId? }` (inner `tool` uses short names like `browser_fill` / `browser_wait`; plain mode max 100 steps, or pass `items` up to 100 rows × template `actions` up to 300 expanded steps using `{{key}}` / `{{json:key}}` / `{{index}}` / `{{item}}`)
- `mcp_lingxi-browser_browser_evaluate`: `{ expression, world?: "isolated"|"main", dialogAction?: "dismiss"|"accept", tabId? }`

## Hard Constraints

1. **Whenever 2+ steps are known in advance, send them in a single `browser_batch`.** Supports click / fill / type / press_key / wait / scroll / navigate / query / screenshot / evaluate / console / network / network_detail up to 100 steps in plain mode, or up to 100 `items` × template `actions` (max 300 expanded steps) in data-driven mode; nesting `browser_batch` or `browser_tabs` is not allowed. The batch ends with an incremental change snapshot (`snapshotAtEnd` defaults to true), so the batch itself is the observation step.
2. **Action results already include observations—do not re-verify.** The `snapshot` returned by `browser_click` / `browser_fill` / `browser_scroll` / `browser_batch` contains only elements **added, changed, or removed** since the previous snapshot (`changedOnly: true`): elements carry their `ref` and latest state (`checked` / `expanded` / `value`, etc.), and departed refs appear in `removedRefs`. Use those refs directly for the next step; do not call `browser_query`, `browser_wait`, or `browser_screenshot` just to confirm the outcome. Pass `returnSnapshot: false` to suppress it.
3. **`ref` values are stable across queries.** The same element always keeps the same ID (`e1`, `e2`...), strictly increasing and never recycled; once an element leaves the DOM, its old ref raises `REF_STALE` instead of pointing to another element. Do not re-query the page just to "refresh refs".
4. **Use `browser_query` to locate elements, not screenshots.** `browser_query` returns visible interactive elements, scroll position, and a page text excerpt. Reserve `browser_screenshot` for visual/layout inspection; if clicking by coordinates, call `browser_screenshot({viewportWidth: 0})` first and compute coordinates against the actual preview viewport.
5. **Always use `browser_fill` for input fields.** It locates by `ref` / `selector`, clears and fills the value, and reads back `valueLength` (`submit: true` submits in the same call). Reserve `browser_type` for canvas / noVNC / non-DOM targets, and `browser_press_key` only when a non-Enter key (Escape, ArrowDown, etc.) is genuinely needed.
6. **Wait conditionally; use `stableMs` + `returnText` for streaming responses.** After submitting a prompt or triggering async rendering, use `browser_batch([browser_fill(..., submit: true), browser_wait({ stableMs: 1200, timeoutMs: 25000, returnText: true })])` to get the full response in one step; do not blind-sleep with `ms` and do not spend a separate turn between `fill` and `wait`.
7. **Avoid fragile last-node selectors when reading body text.** Prefer `textExcerpt` from `browser_wait(..., returnText: true)` or `browser_query`. When `browser_evaluate` is genuinely required, collect the full container or the tail of `document.body.innerText` in one call—**never** use `[class*="..."]` with `els[els.length - 1]` (which easily hits citation badges or nested children).
8. **Read logs only when full history is needed.** Action results already include `newErrors` (filtered to exclude noisy third-party connection resets). Use `browser_console` / `browser_network` for the full buffer; `browser_network_detail` only accepts IDs returned by `browser_network`.
9. **For iframe / frameset wrapper pages, use piercing lookup instead of raw DOM queries.** Frame piercing works on `browser_query`, snapshots, and `lx.find` / `lx.findAll`; raw `document.querySelectorAll` only scans the top document and finds nothing inside frames—use `lx.findAll(selector)` for links and form controls.
10. **Pack all inspection of the same page into one `browser_evaluate`.** When inspecting a static form, fetch radio/checkbox groups (values and labels), hidden inputs, submit handler name, and whether `confirm` / `alert` is called in a single call; do not send multiple single-point probes to the same page.
11. **Use data-driven `items` in `browser_batch` for homogeneous repeated tasks (≥3 items).** Pass the dataset once in `items` and write the per-item step sequence once in `actions` using `{{key}}` (exact value or string interpolation) and `{{json:key}}` (safe JS literal inside `browser_evaluate`); never copy-paste the same JS snippet across 10–30 steps or split homogeneous rows across multiple turns. When navigating between pages inside a batch, rely on `browser_click(..., waitForNavigation: true)` or `browser_wait({selector/text})`—never stack blind `browser_wait({ms})` with an in-script polling loop.

## Execution Worlds and Page Dialogs

- **Execution world (`browser_evaluate`)**: Defaults to `world: "isolated"` (isolated world with built-in `lx.*` and stable `ref`s). Use `world: "main"` to inspect or invoke functions and globals attached to the page's main `window`; the main world does not inject the `lx` SDK (no `lx` lookup or `ref`), and the response reports `world` and `lxAvailable: false`. Invalid `world` values fail with `INVALID_ARGUMENT`.
- **Page dialogs (`confirm` / `alert` / `prompt` / `beforeunload`)**: `browser_click`, `browser_fill`, `browser_evaluate`, and `browser_batch` support `dialogAction?: "dismiss" | "accept"`. A top-level `dialogAction` on `browser_batch` applies to child actions that omit it, while a child action's explicit value takes precedence. While under agent control, omitting `dialogAction` or setting `"dismiss"` auto-dismisses dialogs without timing out—no need to override `window.confirm`; pass `dialogAction: "accept"` explicitly when confirming a dialog. Native browser dialogs remain active when not under agent control. Triggered dialogs are returned in the response `dialogs` array (each with `type` / `message` / `accepted`).

## Standard Workflow

1. Open the page directly with `browser_navigate` (includes load wait and initial `snapshot`) to obtain `ref`s.
2. Combine the next 2..N known steps into a single `browser_batch` (e.g., `fill(submit: true)` + `wait(stableMs: 1200, returnText: true)`).
3. Decide the next action directly from `textExcerpt` or `snapshot.elements`; do not click refs listed in `removedRefs`.
4. Check error codes first on failure: `REF_STALE` means the element left the DOM or the page navigated—call `browser_query` once and continue.

## Anti-Patterns (Each Wastes a Full Turn)

- Calling `search_tool` before every single `browser_*` step.
- Doing click / fill → think → wait → think → evaluate one step at a time.
- Calling `browser_query` again just to verify a checkbox is checked (the click `snapshot` already includes `checked`).
- Using screenshots to find buttons or links.
- Splitting form entry into "click to focus + `browser_type`" when `browser_fill` does it in one step.
- Blind-waiting with `browser_wait({ms: 6000})` for streaming answers instead of `stableMs` + `returnText`.
- Calling `search_tool` for `browser_*` signatures already documented in this skill.
- Using `document.querySelectorAll` instead of `lx.findAll` on frameset/iframe pages.
- Sending 3–4 separate `browser_evaluate` turns against the same form (radios → hidden inputs → script → score).
- Splitting 4 homogeneous pages into 2 separate `browser_batch` calls.
