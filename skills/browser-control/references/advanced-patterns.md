# Advanced Browser Control Reference

Detailed rules for data-driven `browser_batch` (`items`), mid-task user handoff (`browser_wait_user` / `require_choice`), execution worlds, and JS dialogs.

## User Handoff & Mid-Task Questions (Three-Exit Contract)

Every browser task turn has **only three valid exits**:
1. **Manual page interaction required** (login/QR sign-in, SMS/email code, 2FA, CAPTCHA/slider, password entry, payment, or page review) → **immediately call `mcp_lingxi-browser_browser_wait_user({ instruction, tabId? })`** to suspend execution in place.
   - **Never** end your turn with a plain-text reply asking the user to act and message back later.
   - Do **not** ask via `require_choice` or plain text whether the user wants to log in first, and **never** mention `browser_wait_user` / `require_choice` as UI buttons.
   - Write one concise, actionable sentence in `instruction` (e.g., `"请在当前页面完成登录，完成后点击「已完成」"`), and pass the current `tabId` whenever known.
   - After resuming: read the returned user note + page context (`title`/`url`/`tabId`), continue on that `tabId`, call `browser_query` once if the page changed, and finish the original task. Follow the user's note if they cancelled or changed direction.
   - `browser_wait_user` cannot be placed inside `browser_batch`.
2. **Missing user input or mid-task decision** (account name, email/region, or branch choice not solved by handing over the page) → **immediately call `require_choice`** so execution pauses and resumes in the same run. Omit `options` for free-text fields; emit multiple `require_choice` calls in the same turn for multiple independent fields.
3. **Final plain-text reply** → allowed **only** when the goal is completed and verified on the page, an unrecoverable blocker prevents progress (e.g. `browser_wait_user` rejected in unattended mode), or the user explicitly cancels/stops.

## Data-Driven `browser_batch` (`items`)

For homogeneous repeated tasks (≥3 items), pass `items` (up to 100 rows) + template `actions` (up to 30 steps; `items × actions ≤ 300` expanded steps):
- `{{key}}` / `{{nested.key}}` / `{{index}}` / `{{item}}`: exact value when occupying the whole string, or interpolated substring.
- `{{json:key}}` / `{{json:item}}`: safe JSON/JS literal inside `browser_evaluate` expressions.
- Never copy-paste the same JS snippet across 10–30 steps or split homogeneous rows across multiple turns.
- Rely on `browser_click(..., waitForNavigation: true)` or `browser_wait({ selector / text / urlContains })` between pages instead of blind `ms` + in-script polling loops.

## Execution Worlds & Page Dialogs

- **`browser_evaluate` world**:
  - Defaults to `world: "isolated"` (injects `lx.*`: `lx.ref`, `lx.find`, `lx.findAll`, `lx.click`, `lx.fill`, `lx.waitFor`, `lx.snapshot`, `lx.text`, piercing open Shadow DOM and same-origin iframes).
  - Pass `world: "main"` to inspect or invoke page globals on `window` without injecting `lx` (`lxAvailable: false`). Invalid values fail with `INVALID_ARGUMENT`.
- **Page dialogs (`alert` / `confirm` / `prompt` / `beforeunload`)**:
  - `browser_click`, `browser_fill`, `browser_evaluate`, and `browser_batch` accept `dialogAction?: "dismiss" | "accept"`.
  - Under agent control, omitting `dialogAction` or passing `"dismiss"` auto-dismisses dialogs without timing out; pass `"accept"` explicitly to confirm.
  - Triggered dialogs are returned in `dialogs` (`{ type, message, accepted }`).

## URL Safety

- Tool results clip page-state URLs to 200 chars and set `urlTruncated` / `urlLength`.
- Never transcribe long verification URLs, JWTs, or signed links by hand into `browser_navigate`: navigate inside the page (`location.href = ...`) or click the anchor directly.
