---
name: browser-control
description: Control guidelines and complete 14-tool signature reference for the built-in browser (lingxi-browser MCP): ref semantics, incremental snapshots, SPA waits, browser_batch, and browser_wait_user handoff; read this before using browser_* tools (no need to call list_mcp_tools or search_tool).
---

# Built-In Browser Control Guidelines

Applies when controlling the built-in browser via `lingxi-browser` MCP (`browser_*` tools).

## Goal

Finish standard browser tasks in **≤4 model turns**. Slowness comes from extra tool-discovery calls, redundant single-step turns, or writing multi-turn DOM probes instead of using snapshot `ref`s and `browser_batch`.

## Complete Tool Reference (All 14 Tools — Do Not Call `list_mcp_tools` or `search_tool`)

Invoke directly via `call_tool`. Unknown parameter names are rejected with `INVALID_ARGUMENT`.

- `mcp_lingxi-browser_browser_navigate`: `{ action?: "goto"|"back"|"forward"|"reload", url?, newTab?: false, waitUntilLoad?: true, waitTimeoutMs?, returnSnapshot?: true, tabId? }` (automatically waits briefly if an SPA lands on an empty 0-element shell)
- `mcp_lingxi-browser_browser_query`: `{ format?: "tree"|"json", within?, selector?, onlyInViewport?: false, limit?: 60, includeDetails?: false, tabId? }` (returns interactive `ref`s with `testid`/`state` hints, active scroll container status, and viewport `textExcerpt`)
- `mcp_lingxi-browser_browser_fill`: `{ ref?, selector?, label?, placeholder?, within?, value?, fields?, index?: 0, clear?: true, delayMs?, submit?: false, fallbackSetter?: false, returnSnapshot?: true, dialogAction?: "dismiss"|"accept", tabId? }` (omit locators to type into the focused element/canvas)
- `mcp_lingxi-browser_browser_click`: `{ ref?, selector?, role?, text?, within?, x?, y?, button?: "left"|"right"|"middle", clickCount?: 1, dragTo?: {x,y}, index?: 0, hoverOnly?: false, waitForNavigation?: true, returnSnapshot?: true, dialogAction?: "dismiss"|"accept", tabId? }`
- `mcp_lingxi-browser_browser_wait`: `{ selector?, text?, urlContains?, stableMs?, returnText?, timeoutMs?, ms?, tabId? }` (use `urlContains` or `selector` for SPA route/modal transitions; `stableMs` + `returnText` for streaming text)
- `mcp_lingxi-browser_browser_batch`: `{ items?, actions: [{ tool: "browser_fill", args: {...} }, ...], defaultDelayMs?: 30, snapshotAtEnd?: true, stopOnError?: true, dialogAction?: "dismiss"|"accept", tabId? }` (short inner tool names; plain max 100 steps; `items` max 100 rows × template ≤300 steps)
- `mcp_lingxi-browser_browser_evaluate`: `{ expression, world?: "isolated"|"main", dialogAction?: "dismiss"|"accept", tabId? }` (`isolated` injects `lx.*` helpers penetrating Shadow DOM & same-origin iframes)
- `mcp_lingxi-browser_browser_wait_user`: `{ instruction, tabId? }` (suspends in place with a floating browser card for manual login/QR/2FA/CAPTCHA/password/payment/review; pass `tabId` whenever known)
- `mcp_lingxi-browser_browser_scroll`: `{ direction?: "down"|"up"|"top"|"bottom", amount?, selector?, returnSnapshot?: true, tabId? }` (auto-detects the main SPA scroll container when `selector` is omitted and returns a fresh viewport snapshot)
- `mcp_lingxi-browser_browser_press_key`: `{ key, modifiers?: ["control"|"shift"|"alt"|"meta"], ref?, selector?, tabId? }`
- `mcp_lingxi-browser_browser_screenshot`: `{ maxWidth?, viewportWidth?, viewportHeight?, fullPage?: false, format?: "jpeg"|"png"|"webp", quality?: 80, savePath?, tabId? }` (1:1 CSS viewport coords by default up to 1600px)
- `mcp_lingxi-browser_browser_tabs`: `{ action?: "list"|"activate"|"close", tabId? }`
- `mcp_lingxi-browser_browser_console`: `{ level?: "all"|"error"|"warning"|"info"|"verbose", limit?: 50, clear?: false, tabId? }`
- `mcp_lingxi-browser_browser_network`: `{ requestId?, offset?, maxLength?: 8000, urlContains?, resourceTypes?: ["xhr","fetch","document"]|["all"], onlyErrors?: false, limit?: 30, includeHeaders?: false, bodyPreviewLength?: 300, clear?: false, tabId? }`

## Hard Constraints

1. **Batch 2+ known steps into one `browser_batch`.** Plain mode up to 100 steps; for ≥3 homogeneous items use `items` + template `actions` (see `references/advanced-patterns.md`). `browser_batch`, `browser_tabs`, and `browser_wait_user` cannot be nested inside `browser_batch`.
2. **Action results already return observations.** `click` / `fill` / `batch` return a delta `snapshot` (`changedOnly: true`) plus `removedRefs` and `newErrors`; `scroll` returns a fresh viewport snapshot (`onlyInViewport: true`). Use returned `ref`s directly; do not re-query or screenshot just to confirm.
3. **`ref` IDs are stable and never recycled.** Only re-query on `REF_STALE`. Check `testid`, `state`, `pressed`, and `current` markers in tree lines to identify icon/toggle controls directly (e.g. `button [ref=e5] testid="like" pressed`).
4. **Combine `selector` + `text` in `browser_click` for non-semantic SPA cards.** `browser_click` auto-scrolls into view and dispatches real CDP clicks—do not spend an `evaluate` turn just to locate a card and compute coordinates/index. Note `selector` accepts standard CSS selectors only (not Playwright `:has-text()`).
5. **Always use `browser_fill` for inputs.** It types via CDP `insertText` → real key events and fails with `FILL_VALUE_NOT_STICKY` if neither sticks; never hand-write prototype value setters in `browser_evaluate` (pass `fallbackSetter: true` only for plain HTML forms). On password `CONFIRMATION_REQUIRED`, call `browser_wait_user`.
6. **Choose the right wait condition.**
   - SPA route transition waiting for new results to render: combine `urlContains` + short `stableMs` (e.g. `browser_wait({ urlContains: "search", stableMs: 800 })`).
   - Video/live/modal pages: use `browser_wait({ urlContains })` or `browser_wait({ selector })`, **not** un-scoped `stableMs`.
   - Streaming text answers: use `browser_batch([browser_fill(..., submit: true), browser_wait({ stableMs: 1200, timeoutMs: 25000, returnText: true })])`. Do not combine `text`/`selector` with `stableMs` on countdown pages.
7. **User handoff (Three-Exit Contract).** Hit login/QR/2FA/CAPTCHA/password/payment → call `browser_wait_user({ instruction, tabId })` immediately (never end the turn asking the user to act and reply). Missing user fields/decisions → call `require_choice`. Read `references/advanced-patterns.md` for full handoff, `items`, `world`, and `dialogAction` details.
8. **Use `browser_query` + `lx.findAll` for inspection, not screenshots or multi-turn JS probes.** Pack static page inspection into one `browser_evaluate`; use `lx.findAll` on iframe/frameset pages; never retype long URLs/tokens by hand.
9. **Filter `browser_network` narrowly.** Pass `urlContains` (not `filter`) and inspect a single request's full headers/body via `requestId`.

## Standard Workflow

1. `browser_navigate({ url })` → inspect initial `snapshot` (`ref`s, `testid`, `textExcerpt`).
2. If blocked by login/QR/CAPTCHA/2FA/password → immediately call `browser_wait_user({ instruction, tabId })`, then continue on the returned `tabId`.
3. Chain the next 2..N actions in a single `browser_batch` (e.g. `fill(submit: true)` + `wait({ urlContains / selector / stableMs })`).
4. Act directly on the delta `snapshot` refs (`browser_click` / `browser_fill`), and finish with verified page state.
