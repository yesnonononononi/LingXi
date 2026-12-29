/**
 * 内置浏览器 Agent 虚拟鼠标指针 + 协作状态气泡 + 可拖动悬浮互动表单（Closed Shadow DOM 隔离注入）。
 *
 * 设计约束：
 * 1. 挂在 document.documentElement 下且使用 closed ShadowRoot，完全隔绝页面样式，
 *    也不被 query.js 的 document.querySelectorAll / TreeWalker(document.body) 扫到。
 * 2. 样式通过 Constructable Stylesheets（CSSStyleSheet + adoptedStyleSheets）注入，
 *    DOM 通过 createElement / createElementNS 构建，彻底免疫目标页严格 CSP
 *    （如 style-src 'self' 'nonce-...'）与 Trusted Types 拦截。
 * 3. 指针移动使用 Web Animations API（合成器线程驱动）+ 距离自适应时长 + 轻微二次贝塞尔弧线
 *    + easeOutCubic，到达目标后再触发点击按压与波纹，支持 waitForArrival 返回 Promise 供
 *    CDP 点击/输入同步等待。
 * 4. 悬浮互动卡仅卡片本体开启 pointer-events: auto，其余整层保持 pointer-events: none；
 *    支持按标题栏拖动并自动钳制在视口内、支持一键收起为胶囊、阻断键盘事件冒泡防止触发页面快捷键；
 *    用户操作通过仅存在于 CDP 隔离世界的 __lx_hud_emit__ 绑定安全回传宿主。
 * 5. 截图前通过 screenshotHidden: true 立即隐藏（无淡出延迟），截完立即恢复。
 */
(function (args) {
  const HOST_ID = '__lx_agent_hud__';
  const API_KEY = '__lx_agent_hud_api__';
  const BINDING_KEY = '__lx_hud_emit__';
  const SVG_NS = 'http://www.w3.org/2000/svg';
  const CURSOR_PATH_D = 'M2.6 2.2L16.4 8.2C17 8.5 16.9 9.4 16.2 9.6L10.5 11.1L8.9 16.7C8.7 17.4 7.8 17.5 7.5 16.8L1.8 3.2C1.5 2.5 2 1.9 2.6 2.2Z';
  const HUD_CSS = `
    :host {
      all: initial;
      display: block;
      position: fixed;
      inset: 0;
      z-index: 2147483647;
      pointer-events: none;
      overflow: hidden;
      contain: layout style paint;
    }
    .layer {
      position: fixed;
      inset: 0;
      pointer-events: none;
      opacity: 0;
      transition: opacity 160ms ease;
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif;
    }
    .layer.is-active {
      opacity: 1;
    }
    .edge-glow {
      position: fixed;
      inset: 0;
      pointer-events: none;
      box-sizing: border-box;
      box-shadow:
        inset 0 0 0 2px rgba(59, 130, 246, 0.58),
        inset 0 0 24px 4px rgba(59, 130, 246, 0.34),
        inset 0 0 56px 10px rgba(96, 165, 250, 0.18);
      opacity: 0.85;
      will-change: opacity;
      transition: box-shadow 220ms ease;
    }
    .layer.is-active .edge-glow {
      animation: lx-edge-breathe 2.4s ease-in-out infinite;
    }
    .layer.is-active .edge-glow.is-paused {
      animation: none;
      opacity: 0.88;
      box-shadow:
        inset 0 0 0 2px rgba(245, 158, 11, 0.56),
        inset 0 0 24px 4px rgba(245, 158, 11, 0.28),
        inset 0 0 52px 8px rgba(251, 191, 36, 0.14);
    }
    .layer.is-active .edge-glow.is-waiting {
      animation: lx-edge-breathe 2.6s ease-in-out infinite;
      box-shadow:
        inset 0 0 0 2px rgba(254, 240, 138, 0.62),
        inset 0 0 26px 5px rgba(253, 224, 71, 0.24),
        inset 0 0 56px 10px rgba(254, 249, 195, 0.14);
    }
    @keyframes lx-edge-breathe {
      0%, 100% { opacity: 0.72; }
      50% { opacity: 1; }
    }
    @media (prefers-reduced-motion: reduce) {
      .layer.is-active .edge-glow,
      .layer.is-active .edge-glow.is-waiting {
        animation: none;
        opacity: 0.9;
      }
    }
    .cursor-anchor {
      position: fixed;
      left: 0;
      top: 0;
      width: 20px;
      height: 20px;
      will-change: transform;
      pointer-events: none;
      transition: opacity 150ms ease;
    }
    .cursor-anchor.is-hidden {
      opacity: 0;
    }
    .cursor-svg {
      display: block;
      width: 20px;
      height: 20px;
      max-width: 20px;
      max-height: 20px;
      transform-origin: 2px 2px;
      filter: drop-shadow(0 2px 5px rgba(37, 99, 235, 0.32));
      will-change: transform;
    }
    .cursor-path {
      fill: #2563eb;
      transition: fill 180ms ease;
    }
    .cursor-anchor.is-paused .cursor-path {
      fill: #d97706;
    }
    .cursor-anchor.is-paused .cursor-svg {
      filter: drop-shadow(0 2px 5px rgba(217, 119, 6, 0.32));
    }
    .ripple {
      position: fixed;
      left: 0;
      top: 0;
      width: 32px;
      height: 32px;
      margin-left: -16px;
      margin-top: -16px;
      border-radius: 999px;
      border: 2px solid rgba(37, 99, 235, 0.82);
      box-shadow: 0 0 14px rgba(59, 130, 246, 0.32);
      pointer-events: none;
      opacity: 0;
      will-change: transform, opacity;
      transform: translate3d(-999px, -999px, 0) scale(0.3);
    }
    .bubble {
      position: absolute;
      left: 11px;
      top: 13px;
      max-width: 220px;
      padding: 4px 10px;
      border-radius: 4px 12px 12px 12px;
      background: linear-gradient(135deg, #2563eb 0%, #1d4ed8 100%);
      color: #ffffff;
      border: 1.5px solid rgba(255, 255, 255, 0.92);
      box-shadow: 0 6px 16px rgba(37, 99, 235, 0.34);
      box-sizing: border-box;
      pointer-events: none;
      transition: opacity 140ms ease, background 180ms ease, box-shadow 180ms ease;
    }
    .cursor-anchor.is-paused .bubble {
      background: linear-gradient(135deg, #d97706 0%, #b45309 100%);
      box-shadow: 0 6px 16px rgba(217, 119, 6, 0.32);
    }
    .bubble.is-empty {
      display: none;
    }
    .bubble.flip-x {
      left: auto;
      right: 11px;
      border-radius: 12px 4px 12px 12px;
    }
    .bubble.flip-y {
      top: auto;
      bottom: 11px;
      border-radius: 12px 12px 12px 4px;
    }
    .bubble.flip-x.flip-y {
      border-radius: 12px 12px 4px 12px;
    }
    .row-head {
      display: flex;
      align-items: center;
      font-size: 12px;
      line-height: 16px;
      font-weight: 500;
      letter-spacing: 0.01em;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }
    .label {
      overflow: hidden;
      text-overflow: ellipsis;
    }

    /* ========== 可拖动中性悬浮互动表单 ========== */
    .float-layer {
      position: fixed;
      inset: 0;
      pointer-events: none;
      z-index: 2;
    }
    .float-card {
      position: fixed;
      left: 50%;
      bottom: 16px;
      transform: translateX(-50%);
      width: min(440px, calc(100vw - 24px));
      pointer-events: auto;
      box-sizing: border-box;
      border-radius: 14px;
      border: 1px solid #e4e4e7;
      background: #ffffff;
      color: #0a0a0a;
      box-shadow: 0 14px 36px -10px rgba(15, 23, 42, 0.24), 0 2px 8px rgba(15, 23, 42, 0.08);
      padding: 12px 14px;
      display: flex;
      flex-direction: column;
      gap: 10px;
      user-select: none;
      -webkit-font-smoothing: antialiased;
    }
    .float-card.is-dark {
      border-color: rgba(255, 255, 255, 0.14);
      background: #141416;
      color: #f4f4f5;
      box-shadow: 0 16px 40px -8px rgba(0, 0, 0, 0.62), 0 2px 8px rgba(0, 0, 0, 0.40);
    }
    .float-card.is-positioned {
      bottom: auto;
      transform: none;
    }
    .float-card.is-pill {
      width: max-content;
      max-width: min(308px, calc(100vw - 24px));
      height: 36px;
      border-radius: 10px;
      padding: 4px 4px 4px 8px;
      flex-direction: row;
      align-items: center;
      gap: 6px;
      cursor: grab;
      touch-action: none;
      box-shadow: 0 10px 26px -8px rgba(15, 23, 42, 0.20), 0 2px 6px rgba(15, 23, 42, 0.07);
    }
    .float-card.is-dark.is-pill {
      box-shadow: 0 12px 30px -6px rgba(0, 0, 0, 0.56), 0 2px 6px rgba(0, 0, 0, 0.36);
    }
    .float-bar-grip {
      color: #a1a1aa;
      display: inline-flex;
      align-items: center;
      flex-shrink: 0;
      pointer-events: none;
    }
    .float-card.is-dark .float-bar-grip {
      color: #71717b;
    }
    .float-bar-summary {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      min-width: 0;
      flex: 1;
      overflow: hidden;
    }
    .float-bar-tag {
      font-size: 11.5px;
      font-weight: 600;
      line-height: 1;
      color: inherit;
      white-space: nowrap;
      flex-shrink: 0;
    }
    .float-bar-snippet {
      font-size: 11.5px;
      line-height: 1.2;
      color: #71717a;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
      min-width: 0;
      flex: 1;
    }
    .float-card.is-dark .float-bar-snippet {
      color: #9f9fa9;
    }
    .float-bar-divider {
      width: 1px;
      height: 16px;
      background: #e4e4e7;
      flex-shrink: 0;
    }
    .float-card.is-dark .float-bar-divider {
      background: rgba(255, 255, 255, 0.14);
    }
    .float-tooltip {
      position: absolute;
      bottom: calc(100% + 8px);
      right: 0;
      width: min(320px, calc(100vw - 24px));
      padding: 8px 10px;
      border-radius: 10px;
      border: 1px solid #e4e4e7;
      background: #ffffff;
      color: #0a0a0a;
      box-shadow: 0 12px 32px -10px rgba(15, 23, 42, 0.22), 0 2px 8px rgba(15, 23, 42, 0.08);
      font-size: 12px;
      line-height: 1.5;
      word-break: break-word;
      white-space: normal;
      pointer-events: none;
      opacity: 0;
      transform: translateY(4px) scale(0.98);
      transform-origin: bottom right;
      transition: opacity 140ms ease, transform 140ms cubic-bezier(0.22, 1, 0.36, 1);
    }
    .float-card.is-dark .float-tooltip {
      border-color: rgba(255, 255, 255, 0.14);
      background: #141416;
      color: #f4f4f5;
      box-shadow: 0 16px 40px -8px rgba(0, 0, 0, 0.62), 0 2px 8px rgba(0, 0, 0, 0.40);
    }
    .float-tooltip.flip-down {
      bottom: auto;
      top: calc(100% + 8px);
      transform: translateY(-4px) scale(0.98);
      transform-origin: top right;
    }
    .float-tooltip.flip-left {
      right: auto;
      left: 0;
      transform-origin: bottom left;
    }
    .float-tooltip.flip-down.flip-left {
      transform-origin: top left;
    }
    .float-card.is-pill:not(.is-dragging):hover .float-tooltip {
      opacity: 1;
      transform: translateY(0) scale(1);
    }
    .float-card.is-dragging,
    .float-card.is-dragging .float-head {
      cursor: grabbing;
    }
    .float-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: 10px;
      cursor: grab;
      touch-action: none;
    }
    .float-title-block {
      min-width: 0;
      flex: 1;
    }
    .float-title {
      margin: 0;
      font-size: 13px;
      font-weight: 600;
      line-height: 1.45;
      color: inherit;
      word-break: break-word;
      max-height: 120px;
      overflow-y: auto;
    }
    .float-sub {
      margin: 2px 0 0;
      font-size: 11.5px;
      line-height: 1.4;
      color: #71717a;
      word-break: break-word;
    }
    .float-card.is-dark .float-sub {
      color: #9f9fa9;
    }
    .float-head-right {
      display: inline-flex;
      align-items: center;
      gap: 4px;
      flex-shrink: 0;
    }
    .float-pager {
      font-size: 11px;
      font-weight: 500;
      color: #71717a;
      padding: 0 4px;
      font-variant-numeric: tabular-nums;
    }
    .float-card.is-dark .float-pager {
      color: #9f9fa9;
    }
    .float-icon-btn {
      width: 24px;
      height: 24px;
      border-radius: 7px;
      border: 0;
      background: transparent;
      color: #71717a;
      display: grid;
      place-items: center;
      cursor: pointer;
      padding: 0;
      font: inherit;
      font-size: 14px;
      line-height: 1;
      transition: background-color 120ms ease, color 120ms ease;
    }
    .float-icon-btn:hover {
      background: rgba(0, 0, 0, 0.05);
      color: #0a0a0a;
    }
    .float-card.is-dark .float-icon-btn {
      color: #9f9fa9;
    }
    .float-card.is-dark .float-icon-btn:hover {
      background: rgba(255, 255, 255, 0.08);
      color: #f4f4f5;
    }
    .float-row {
      display: flex;
      align-items: center;
      gap: 8px;
    }
    .float-input {
      flex: 1;
      min-width: 0;
      height: 32px;
      padding: 0 10px;
      box-sizing: border-box;
      border-radius: 8px;
      border: 1px solid #e4e4e7;
      background: #fafafa;
      color: #0a0a0a;
      font: inherit;
      font-size: 12px;
      outline: none;
      user-select: text;
      transition: border-color 130ms ease;
    }
    .float-input:focus {
      border-color: #a1a1aa;
    }
    .float-card.is-dark .float-input {
      border-color: rgba(255, 255, 255, 0.14);
      background: #1d1d20;
      color: #f4f4f5;
    }
    .float-card.is-dark .float-input:focus {
      border-color: rgba(255, 255, 255, 0.34);
    }
    .float-btn-ghost {
      height: 32px;
      padding: 0 10px;
      border-radius: 8px;
      border: 0;
      background: transparent;
      color: #71717a;
      font: inherit;
      font-size: 12px;
      font-weight: 500;
      cursor: pointer;
      flex-shrink: 0;
      transition: background-color 120ms ease, color 120ms ease;
    }
    .float-btn-ghost:hover:not(:disabled) {
      background: rgba(239, 68, 68, 0.09);
      color: #dc2626;
    }
    .float-card.is-dark .float-btn-ghost {
      color: #9f9fa9;
    }
    .float-card.is-dark .float-btn-ghost:hover:not(:disabled) {
      background: rgba(239, 68, 68, 0.16);
      color: #fb2c36;
    }
    .float-btn-primary {
      height: 32px;
      padding: 0 14px;
      border-radius: 8px;
      border: 0;
      background: #0a0a0a;
      color: #ffffff;
      font: inherit;
      font-size: 12px;
      font-weight: 600;
      cursor: pointer;
      flex-shrink: 0;
      transition: background-color 120ms ease, opacity 120ms ease;
    }
    .float-btn-primary:hover:not(:disabled) {
      background: #262626;
    }
    .float-card.is-dark .float-btn-primary {
      background: #ffffff;
      color: #0a0a0a;
    }
    .float-card.is-dark .float-btn-primary:hover:not(:disabled) {
      background: #e4e4e7;
    }
    .float-btn-primary:disabled,
    .float-btn-ghost:disabled {
      opacity: 0.45;
      cursor: not-allowed;
    }
    .float-card.is-pill .float-icon-btn {
      border-radius: 6px;
      flex-shrink: 0;
    }
    .float-card.is-pill .float-btn-primary {
      height: 26px;
      padding: 0 10px;
      border-radius: 6px;
      font-size: 11.5px;
    }
    .float-choices {
      display: flex;
      flex-direction: column;
      gap: 5px;
      max-height: 184px;
      overflow-y: auto;
    }
    .float-choice-opt {
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 7px 9px;
      border-radius: 9px;
      border: 1px solid #e4e4e7;
      background: #ffffff;
      color: #0a0a0a;
      font: inherit;
      font-size: 12px;
      font-weight: 500;
      text-align: left;
      cursor: pointer;
      transition: background-color 120ms ease, border-color 120ms ease;
    }
    .float-choice-opt:hover {
      background: rgba(0, 0, 0, 0.04);
      border-color: #d4d4d8;
    }
    .float-choice-opt.is-selected {
      border-color: #0a0a0a;
      background: rgba(0, 0, 0, 0.04);
    }
    .float-card.is-dark .float-choice-opt {
      border-color: rgba(255, 255, 255, 0.12);
      background: #18181b;
      color: #f4f4f5;
    }
    .float-card.is-dark .float-choice-opt:hover {
      background: rgba(255, 255, 255, 0.06);
      border-color: rgba(255, 255, 255, 0.24);
    }
    .float-card.is-dark .float-choice-opt.is-selected {
      border-color: #ffffff;
      background: rgba(255, 255, 255, 0.08);
    }
    .float-choice-num {
      width: 19px;
      height: 19px;
      border-radius: 5px;
      background: #f4f4f5;
      color: #71717a;
      display: grid;
      place-items: center;
      font-size: 11px;
      font-weight: 600;
      flex-shrink: 0;
    }
    .float-choice-opt.is-selected .float-choice-num {
      background: #0a0a0a;
      color: #ffffff;
    }
    .float-card.is-dark .float-choice-num {
      background: #27272a;
      color: #a1a1aa;
    }
    .float-card.is-dark .float-choice-opt.is-selected .float-choice-num {
      background: #ffffff;
      color: #0a0a0a;
    }
    .float-choice-text {
      flex: 1;
      min-width: 0;
      word-break: break-word;
    }
    .float-err {
      margin: 0;
      font-size: 11px;
      line-height: 1.4;
      color: #dc2626;
    }
    .float-card.is-dark .float-err {
      color: #f87171;
    }
  `;

  const existingApi = globalThis[API_KEY];
  if (!existingApi && (!args || (args.active === false && !args.overlay) || typeof args.screenshotHidden === 'boolean')) {
    return {ok: true};
  }

  function buildHudDom(root) {
    const sheet = new CSSStyleSheet();
    sheet.replaceSync(HUD_CSS);
    root.adoptedStyleSheets = [sheet];

    const layer = document.createElement('div');
    layer.className = 'layer';

    const edgeGlow = document.createElement('div');
    edgeGlow.className = 'edge-glow';

    const ripple = document.createElement('div');
    ripple.className = 'ripple';

    const anchor = document.createElement('div');
    anchor.className = 'cursor-anchor';

    const cursorSvg = document.createElementNS(SVG_NS, 'svg');
    cursorSvg.setAttribute('class', 'cursor-svg');
    cursorSvg.setAttribute('width', '20');
    cursorSvg.setAttribute('height', '20');
    cursorSvg.setAttribute('viewBox', '0 0 20 20');
    cursorSvg.setAttribute('fill', 'none');

    const cursorPath = document.createElementNS(SVG_NS, 'path');
    cursorPath.setAttribute('class', 'cursor-path');
    cursorPath.setAttribute('d', CURSOR_PATH_D);
    cursorPath.setAttribute('fill', '#2563eb');
    cursorPath.setAttribute('stroke', '#FFFFFF');
    cursorPath.setAttribute('stroke-width', '1.65');
    cursorPath.setAttribute('stroke-linejoin', 'round');
    cursorSvg.appendChild(cursorPath);

    const bubble = document.createElement('div');
    bubble.className = 'bubble is-empty';

    const rowHead = document.createElement('div');
    rowHead.className = 'row-head';

    const labelEl = document.createElement('span');
    labelEl.className = 'label';

    const floatLayer = document.createElement('div');
    floatLayer.className = 'float-layer';

    rowHead.appendChild(labelEl);
    bubble.appendChild(rowHead);
    anchor.appendChild(cursorSvg);
    anchor.appendChild(bubble);

    layer.appendChild(edgeGlow);
    layer.appendChild(ripple);
    layer.appendChild(anchor);
    layer.appendChild(floatLayer);
    root.appendChild(layer);

    return {layer, edgeGlow, ripple, anchor, cursorSvg, bubble, labelEl, floatLayer};
  }

  function emitHudAction(payload) {
    const fn = globalThis[BINDING_KEY];
    if (typeof fn !== 'function') return false;
    try {
      fn(JSON.stringify(payload));
      return true;
    } catch {
      return false;
    }
  }

  function overlaySignature(overlay) {
    if (!overlay || typeof overlay !== 'object') return '';
    return JSON.stringify(overlay);
  }

  function ensureHud() {
    let api = globalThis[API_KEY];
    const existingHost = document.getElementById(HOST_ID);
    if (api && existingHost && existingHost.isConnected) {
      return api;
    }
    if (existingHost) {
      try { existingHost.remove(); } catch {}
    }

    const host = document.createElement('div');
    host.id = HOST_ID;
    host.setAttribute('aria-hidden', 'true');
    host.style.cssText = [
      'all: initial',
      'display: block',
      'position: fixed',
      'inset: 0',
      'z-index: 2147483647',
      'pointer-events: none',
      'overflow: hidden',
      'contain: layout style paint',
    ].join(';');

    const root = host.attachShadow({mode: 'closed'});
    const {layer, edgeGlow, ripple, anchor, cursorSvg, bubble, labelEl, floatLayer} = buildHudDom(root);

    // 阻断浮卡内的键盘事件向目标网页冒泡，避免输入备注时触发页面快捷键
    for (const evType of ['keydown', 'keyup', 'keypress']) {
      floatLayer.addEventListener(evType, (ev) => {
        ev.stopPropagation();
      });
    }

    (document.documentElement || document.body).appendChild(host);

    const state = {
      active: false,
      initialized: false,
      curX: 0,
      curY: 0,
      anim: null,
      rippleAnim: null,
      pressAnim: null,
      hideDisplayTimer: 0,
      screenshotHidden: false,
      phase: '',
      isDark: false,
      overlay: null,
      overlaySig: '',
      minimized: false,
      dragPos: null,
      waitNote: '',
      choiceStep: 0,
      choiceAnswers: {},
      submitting: false,
      submitError: '',
      floatCardEl: null,
    };

    function viewportSize() {
      return {
        vw: window.innerWidth || document.documentElement.clientWidth || 1280,
        vh: window.innerHeight || document.documentElement.clientHeight || 800,
      };
    }

    function clampCardPosition(x, y, cardEl) {
      const {vw, vh} = viewportSize();
      const rect = cardEl.getBoundingClientRect();
      const w = rect.width || 320;
      const h = rect.height || 80;
      const margin = 12;
      return {
        x: Math.max(margin, Math.min(Math.max(margin, vw - w - margin), x)),
        y: Math.max(margin, Math.min(Math.max(margin, vh - h - margin), y)),
      };
    }

    function syncTooltipFlip(cardEl) {
      if (!cardEl || !cardEl.isConnected) return;
      const tip = cardEl.querySelector('.float-tooltip');
      if (!tip) return;
      const rect = cardEl.getBoundingClientRect();
      tip.classList.toggle('flip-down', rect.top < 140);
      tip.classList.toggle('flip-left', rect.right < 332);
    }

    function applyCardDragPos(cardEl) {
      if (!state.dragPos) {
        cardEl.classList.remove('is-positioned');
        cardEl.style.left = '';
        cardEl.style.top = '';
        syncTooltipFlip(cardEl);
        return;
      }
      cardEl.classList.add('is-positioned');
      const clampedNow = clampCardPosition(state.dragPos.x, state.dragPos.y, cardEl);
      state.dragPos = clampedNow;
      cardEl.style.left = Math.round(clampedNow.x) + 'px';
      cardEl.style.top = Math.round(clampedNow.y) + 'px';
      syncTooltipFlip(cardEl);
      window.requestAnimationFrame(() => {
        if (!cardEl.isConnected || !state.dragPos) return;
        const clamped = clampCardPosition(state.dragPos.x, state.dragPos.y, cardEl);
        state.dragPos = clamped;
        cardEl.style.left = Math.round(clamped.x) + 'px';
        cardEl.style.top = Math.round(clamped.y) + 'px';
        syncTooltipFlip(cardEl);
      });
    }

    function attachCardDrag(handleEl, cardEl) {
      let dragging = false;
      let startClientX = 0;
      let startClientY = 0;
      let originLeft = 0;
      let originTop = 0;
      let activePointerId = -1;

      handleEl.addEventListener('pointerdown', (ev) => {
        if (ev.button !== 0) return;
        const target = ev.target;
        if (target && typeof target.closest === 'function' && target.closest('button, input, textarea, select')) {
          return;
        }
        const rect = cardEl.getBoundingClientRect();
        dragging = true;
        activePointerId = ev.pointerId;
        startClientX = ev.clientX;
        startClientY = ev.clientY;
        originLeft = rect.left;
        originTop = rect.top;
        state.dragPos = {x: originLeft, y: originTop};
        cardEl.classList.add('is-positioned', 'is-dragging');
        cardEl.style.left = Math.round(originLeft) + 'px';
        cardEl.style.top = Math.round(originTop) + 'px';
        try { handleEl.setPointerCapture(ev.pointerId); } catch {}
        ev.preventDefault();
      });

      handleEl.addEventListener('pointermove', (ev) => {
        if (!dragging || ev.pointerId !== activePointerId) return;
        const nextX = originLeft + (ev.clientX - startClientX);
        const nextY = originTop + (ev.clientY - startClientY);
        const clamped = clampCardPosition(nextX, nextY, cardEl);
        state.dragPos = clamped;
        cardEl.style.left = Math.round(clamped.x) + 'px';
        cardEl.style.top = Math.round(clamped.y) + 'px';
      });

      function endDrag(ev) {
        if (!dragging || ev.pointerId !== activePointerId) return;
        dragging = false;
        activePointerId = -1;
        cardEl.classList.remove('is-dragging');
        syncTooltipFlip(cardEl);
        try { handleEl.releasePointerCapture(ev.pointerId); } catch {}
      }

      handleEl.addEventListener('pointerup', endDrag);
      handleEl.addEventListener('pointercancel', endDrag);
    }

    window.addEventListener('resize', () => {
      if (state.floatCardEl && state.floatCardEl.isConnected && state.dragPos) {
        const clamped = clampCardPosition(state.dragPos.x, state.dragPos.y, state.floatCardEl);
        state.dragPos = clamped;
        state.floatCardEl.style.left = Math.round(clamped.x) + 'px';
        state.floatCardEl.style.top = Math.round(clamped.y) + 'px';
        syncTooltipFlip(state.floatCardEl);
      }
    });

    function syncVisualPhase() {
      const hasOverlay = Boolean(state.overlay);
      const waiting = hasOverlay || state.phase === 'waiting_user';
      const paused = !waiting && state.phase === 'paused';
      edgeGlow.classList.toggle('is-waiting', waiting);
      edgeGlow.classList.toggle('is-paused', paused);
      anchor.classList.toggle('is-paused', paused);
      anchor.classList.toggle('is-hidden', waiting);
      if (state.floatCardEl) {
        state.floatCardEl.classList.toggle('is-dark', state.isDark);
      }
    }

    function submitOverlayAction(payload) {
      if (state.submitting) return;
      state.submitting = true;
      state.submitError = '';
      renderOverlay();
      if (!emitHudAction(payload)) {
        state.submitting = false;
        state.submitError = '请改在左侧对话提交';
        renderOverlay();
      }
    }

    function createGripSvg() {
      const svg = document.createElementNS(SVG_NS, 'svg');
      svg.setAttribute('width', '10');
      svg.setAttribute('height', '14');
      svg.setAttribute('viewBox', '0 0 10 14');
      svg.setAttribute('fill', 'currentColor');
      svg.setAttribute('aria-hidden', 'true');
      const coords = [[3, 3.5], [7, 3.5], [3, 7], [7, 7], [3, 10.5], [7, 10.5]];
      for (const [cx, cy] of coords) {
        const dot = document.createElementNS(SVG_NS, 'circle');
        dot.setAttribute('cx', String(cx));
        dot.setAttribute('cy', String(cy));
        dot.setAttribute('r', '1');
        svg.appendChild(dot);
      }
      return svg;
    }

    function createChevronSvg(direction) {
      const svg = document.createElementNS(SVG_NS, 'svg');
      svg.setAttribute('width', '13');
      svg.setAttribute('height', '13');
      svg.setAttribute('viewBox', '0 0 16 16');
      svg.setAttribute('fill', 'none');
      svg.setAttribute('aria-hidden', 'true');
      const path = document.createElementNS(SVG_NS, 'path');
      path.setAttribute('d', direction === 'up' ? 'M4.5 10L8 6.5L11.5 10' : 'M4.5 6.5L8 10L11.5 6.5');
      path.setAttribute('stroke', 'currentColor');
      path.setAttribute('stroke-width', '1.6');
      path.setAttribute('stroke-linecap', 'round');
      path.setAttribute('stroke-linejoin', 'round');
      svg.appendChild(path);
      return svg;
    }

    /** 构造方案 C 精简工具条收起态（单行截断 + 悬停全文提示 + 细竖线分隔主按钮）。 */
    function populateCollapsedBar(card, opts) {
      card.classList.add('is-pill');

      const tooltip = document.createElement('div');
      tooltip.className = 'float-tooltip';
      tooltip.textContent = opts.fullText;

      const grip = document.createElement('span');
      grip.className = 'float-bar-grip';
      grip.appendChild(createGripSvg());

      const summary = document.createElement('div');
      summary.className = 'float-bar-summary';

      const tagEl = document.createElement('span');
      tagEl.className = 'float-bar-tag';
      tagEl.textContent = opts.tagText;

      const snippetEl = document.createElement('span');
      snippetEl.className = 'float-bar-snippet';
      snippetEl.textContent = opts.fullText;

      summary.appendChild(tagEl);
      summary.appendChild(snippetEl);

      card.appendChild(tooltip);
      card.appendChild(grip);
      card.appendChild(summary);

      if (opts.onExpand) {
        const expandBtn = document.createElement('button');
        expandBtn.type = 'button';
        expandBtn.className = 'float-icon-btn';
        expandBtn.title = '展开';
        expandBtn.setAttribute('aria-label', '展开');
        expandBtn.appendChild(createChevronSvg('up'));
        expandBtn.addEventListener('click', opts.onExpand);
        card.appendChild(expandBtn);
      }

      const divider = document.createElement('span');
      divider.className = 'float-bar-divider';
      card.appendChild(divider);

      const primaryBtn = document.createElement('button');
      primaryBtn.type = 'button';
      primaryBtn.className = 'float-btn-primary';
      primaryBtn.disabled = Boolean(opts.primaryDisabled);
      primaryBtn.textContent = opts.primaryText;
      primaryBtn.addEventListener('click', opts.onPrimary);
      card.appendChild(primaryBtn);

      attachCardDrag(card, card);
    }

    function renderOverlay() {
      while (floatLayer.firstChild) {
        floatLayer.removeChild(floatLayer.firstChild);
      }
      state.floatCardEl = null;

      const ov = state.overlay;
      if (!ov || typeof ov !== 'object') {
        syncVisualPhase();
        return;
      }

      const card = document.createElement('div');
      card.className = 'float-card' + (state.isDark ? ' is-dark' : '');
      state.floatCardEl = card;

      if (ov.kind === 'BROWSER_WAIT_USER') {
        const titleText = String(ov.title || '请完成当前页面操作').trim() || '请完成当前页面操作';
        const disabled = state.submitting || ov.canApprove === false;

        if (state.minimized) {
          populateCollapsedBar(card, {
            tagText: '等待操作',
            fullText: titleText,
            primaryText: state.submitting ? '提交中…' : '完成',
            primaryDisabled: disabled,
            onExpand: () => {
              state.minimized = false;
              renderOverlay();
            },
            onPrimary: () => {
              submitOverlayAction({
                kind: 'BROWSER_WAIT_USER',
                action: 'APPROVE',
                toolCallId: ov.toolCallId,
                conversationId: ov.conversationId,
                version: ov.version ?? null,
                text: state.waitNote.trim(),
              });
            },
          });
        } else {
          const head = document.createElement('div');
          head.className = 'float-head';

          const titleBlock = document.createElement('div');
          titleBlock.className = 'float-title-block';
          const titleEl = document.createElement('p');
          titleEl.className = 'float-title';
          titleEl.textContent = titleText;
          titleBlock.appendChild(titleEl);

          const minBtn = document.createElement('button');
          minBtn.type = 'button';
          minBtn.className = 'float-icon-btn';
          minBtn.title = '收起';
          minBtn.setAttribute('aria-label', '收起');
          minBtn.appendChild(createChevronSvg('down'));
          minBtn.addEventListener('click', () => {
            state.minimized = true;
            renderOverlay();
          });

          head.appendChild(titleBlock);
          head.appendChild(minBtn);

          const row = document.createElement('div');
          row.className = 'float-row';

          const noteInput = document.createElement('input');
          noteInput.type = 'text';
          noteInput.className = 'float-input';
          noteInput.placeholder = '补充说明（可选）';
          noteInput.value = state.waitNote;
          noteInput.disabled = state.submitting;
          noteInput.addEventListener('input', () => {
            state.waitNote = noteInput.value;
          });

          const doneBtn = document.createElement('button');
          doneBtn.type = 'button';
          doneBtn.className = 'float-btn-primary';
          doneBtn.disabled = disabled;
          doneBtn.textContent = state.submitting ? '提交中…' : '完成';
          const submitComplete = () => {
            if (disabled) return;
            submitOverlayAction({
              kind: 'BROWSER_WAIT_USER',
              action: 'APPROVE',
              toolCallId: ov.toolCallId,
              conversationId: ov.conversationId,
              version: ov.version ?? null,
              text: state.waitNote.trim(),
            });
          };
          doneBtn.addEventListener('click', submitComplete);
          noteInput.addEventListener('keydown', (ev) => {
            if (ev.key === 'Enter') {
              ev.preventDefault();
              submitComplete();
            }
          });

          row.appendChild(noteInput);
          row.appendChild(doneBtn);

          card.appendChild(head);
          card.appendChild(row);
          attachCardDrag(head, card);
        }
      } else if (ov.kind === 'CHOICE') {
        const questions = Array.isArray(ov.questions) ? ov.questions : [];
        if (questions.length === 0) {
          syncVisualPhase();
          return;
        }
        const total = questions.length;
        if (state.choiceStep >= total) state.choiceStep = 0;
        const current = questions[state.choiceStep];
        const qId = String(current.toolCallId || '');
        const options = Array.isArray(current.options) ? current.options : [];
        const entry = state.choiceAnswers[qId] || {selectedIdx: null, custom: '', useCustom: false};
        state.choiceAnswers[qId] = entry;

        if (state.minimized) {
          populateCollapsedBar(card, {
            tagText: total > 1 ? '待选择 ' + (state.choiceStep + 1) + '/' + total : '待选择',
            fullText: String(current.question || '请选择'),
            primaryText: '去选择',
            primaryDisabled: false,
            onPrimary: () => {
              state.minimized = false;
              renderOverlay();
            },
          });
        } else {
          const head = document.createElement('div');
          head.className = 'float-head';

          const titleBlock = document.createElement('div');
          titleBlock.className = 'float-title-block';
          const titleEl = document.createElement('p');
          titleEl.className = 'float-title';
          titleEl.textContent = String(current.question || '请选择');
          titleBlock.appendChild(titleEl);

          const headRight = document.createElement('div');
          headRight.className = 'float-head-right';

          if (total > 1) {
            const prevBtn = document.createElement('button');
            prevBtn.type = 'button';
            prevBtn.className = 'float-icon-btn';
            prevBtn.textContent = '‹';
            prevBtn.disabled = state.choiceStep <= 0;
            prevBtn.addEventListener('click', () => {
              if (state.choiceStep > 0) {
                state.choiceStep -= 1;
                renderOverlay();
              }
            });

            const pager = document.createElement('span');
            pager.className = 'float-pager';
            pager.textContent = (state.choiceStep + 1) + '/' + total;

            const nextBtn = document.createElement('button');
            nextBtn.type = 'button';
            nextBtn.className = 'float-icon-btn';
            nextBtn.textContent = '›';
            nextBtn.disabled = state.choiceStep >= total - 1;
            nextBtn.addEventListener('click', () => {
              if (state.choiceStep < total - 1) {
                state.choiceStep += 1;
                renderOverlay();
              }
            });

            headRight.appendChild(prevBtn);
            headRight.appendChild(pager);
            headRight.appendChild(nextBtn);
          }

          const minBtn = document.createElement('button');
          minBtn.type = 'button';
          minBtn.className = 'float-icon-btn';
          minBtn.title = '收起';
          minBtn.setAttribute('aria-label', '收起');
          minBtn.appendChild(createChevronSvg('down'));
          minBtn.addEventListener('click', () => {
            state.minimized = true;
            renderOverlay();
          });
          headRight.appendChild(minBtn);

          head.appendChild(titleBlock);
          head.appendChild(headRight);
          card.appendChild(head);

          if (options.length > 0) {
            const list = document.createElement('div');
            list.className = 'float-choices';
            options.forEach((optText, idx) => {
              const btn = document.createElement('button');
              btn.type = 'button';
              btn.className = 'float-choice-opt' + (!entry.useCustom && entry.selectedIdx === idx ? ' is-selected' : '');
              const num = document.createElement('span');
              num.className = 'float-choice-num';
              num.textContent = String(idx + 1);
              const span = document.createElement('span');
              span.className = 'float-choice-text';
              span.textContent = String(optText);
              btn.appendChild(num);
              btn.appendChild(span);
              btn.addEventListener('click', () => {
                entry.selectedIdx = idx;
                entry.useCustom = false;
                if (total > 1 && state.choiceStep < total - 1) {
                  state.choiceStep += 1;
                }
                renderOverlay();
              });
              list.appendChild(btn);
            });
            card.appendChild(list);
          }

          const resolveTextFor = (q) => {
            const ans = state.choiceAnswers[String(q.toolCallId || '')];
            if (!ans) return '';
            if (ans.useCustom) return ans.custom.trim();
            if (ans.selectedIdx !== null && Array.isArray(q.options)) {
              return String(q.options[ans.selectedIdx] ?? '').trim();
            }
            return '';
          };

          const allReady = questions.every((q) => resolveTextFor(q).length > 0 && q.canAnswer !== false);

          const row = document.createElement('div');
          row.className = 'float-row';

          const customInput = document.createElement('input');
          customInput.type = 'text';
          customInput.className = 'float-input';
          customInput.placeholder = '自定义回答…';
          customInput.value = entry.custom;
          customInput.disabled = state.submitting;

          const submitBtn = document.createElement('button');
          submitBtn.type = 'button';
          submitBtn.className = 'float-btn-primary';
          submitBtn.disabled = state.submitting || !allReady;
          submitBtn.textContent = state.submitting ? '提交中…' : '提交';

          const refreshSubmitState = () => {
            submitBtn.disabled = state.submitting
              || !questions.every((q) => resolveTextFor(q).length > 0 && q.canAnswer !== false);
          };

          customInput.addEventListener('focus', () => {
            if (!entry.useCustom) {
              entry.useCustom = true;
              card.querySelectorAll('.float-choice-opt').forEach((el) => el.classList.remove('is-selected'));
              refreshSubmitState();
            }
          });
          customInput.addEventListener('input', () => {
            entry.custom = customInput.value;
            entry.useCustom = true;
            refreshSubmitState();
          });

          const doSubmitChoice = () => {
            if (state.submitting) return;
            const answers = questions.map((q) => ({
              toolCallId: q.toolCallId,
              version: q.version ?? null,
              text: resolveTextFor(q),
            }));
            if (answers.some((a) => !a.text)) return;
            if (total === 1 && !ov.batch) {
              submitOverlayAction({
                kind: 'CHOICE',
                action: 'ANSWER',
                toolCallId: answers[0].toolCallId,
                conversationId: ov.conversationId,
                version: answers[0].version,
                text: answers[0].text,
              });
            } else {
              submitOverlayAction({
                kind: 'CHOICE_BATCH',
                conversationId: ov.conversationId,
                responseId: ov.responseId,
                answers: answers.map((a) => ({
                  toolCallId: a.toolCallId,
                  expectedVersion: a.version ?? 0,
                  text: a.text,
                })),
              });
            }
          };

          submitBtn.addEventListener('click', doSubmitChoice);
          customInput.addEventListener('keydown', (ev) => {
            if (ev.key === 'Enter') {
              ev.preventDefault();
              doSubmitChoice();
            }
          });

          row.appendChild(customInput);
          row.appendChild(submitBtn);
          card.appendChild(row);
          attachCardDrag(head, card);
        }
      } else if (ov.kind === 'BROWSER') {
        const titleText = String(ov.title || '浏览器敏感操作').trim();
        const targetText = String(ov.target || '').trim();
        const head = document.createElement('div');
        head.className = 'float-head';

        const titleBlock = document.createElement('div');
        titleBlock.className = 'float-title-block';
        const titleEl = document.createElement('p');
        titleEl.className = 'float-title';
        titleEl.textContent = titleText;
        titleBlock.appendChild(titleEl);
        if (targetText) {
          const subEl = document.createElement('p');
          subEl.className = 'float-sub';
          subEl.textContent = targetText.slice(0, 96);
          titleBlock.appendChild(subEl);
        }

        const actions = document.createElement('div');
        actions.className = 'float-row';

        const rejectBtn = document.createElement('button');
        rejectBtn.type = 'button';
        rejectBtn.className = 'float-btn-ghost';
        rejectBtn.disabled = state.submitting || ov.canReject === false;
        rejectBtn.textContent = '拒绝';
        rejectBtn.addEventListener('click', () => {
          submitOverlayAction({
            kind: 'BROWSER',
            action: 'REJECT',
            toolCallId: ov.toolCallId,
            conversationId: ov.conversationId,
            version: ov.version ?? null,
          });
        });

        const approveBtn = document.createElement('button');
        approveBtn.type = 'button';
        approveBtn.className = 'float-btn-primary';
        approveBtn.disabled = state.submitting || ov.canApprove === false;
        approveBtn.textContent = state.submitting ? '提交中…' : '批准';
        approveBtn.addEventListener('click', () => {
          submitOverlayAction({
            kind: 'BROWSER',
            action: 'APPROVE',
            toolCallId: ov.toolCallId,
            conversationId: ov.conversationId,
            version: ov.version ?? null,
          });
        });

        actions.appendChild(rejectBtn);
        actions.appendChild(approveBtn);

        head.appendChild(titleBlock);
        head.appendChild(actions);
        card.appendChild(head);
        attachCardDrag(head, card);
      } else {
        syncVisualPhase();
        return;
      }

      if (state.submitError && !state.minimized) {
        const errEl = document.createElement('p');
        errEl.className = 'float-err';
        errEl.textContent = state.submitError;
        card.appendChild(errEl);
      }

      floatLayer.appendChild(card);
      applyCardDragPos(card);
      syncVisualPhase();
    }

    function updateBubbleFlip(x, y, vw, vh) {
      bubble.classList.toggle('flip-x', x > vw - 240);
      bubble.classList.toggle('flip-y', y > vh - 72);
    }

    function applyPosition(x, y, vw, vh) {
      state.curX = x;
      state.curY = y;
      anchor.style.transform = 'translate3d(' + (x - 2).toFixed(2) + 'px, ' + (y - 2).toFixed(2) + 'px, 0)';
      if (typeof vw === 'number' && typeof vh === 'number') {
        updateBubbleFlip(x, y, vw, vh);
      }
    }

    function sampleAnimPos(anim, nowMs) {
      const rawT = anim.duration > 0
        ? Math.max(0, Math.min(1, (nowMs - anim.startMs) / anim.duration))
        : 1;
      const t = 1 - Math.pow(1 - rawT, 3);
      const omt = 1 - t;
      return {
        x: omt * omt * anim.fromX + 2 * omt * t * anim.ctrlX + t * t * anim.toX,
        y: omt * omt * anim.fromY + 2 * omt * t * anim.ctrlY + t * t * anim.toY,
      };
    }

    function cancelActiveMove(sampleCurrent) {
      const anim = state.anim;
      if (!anim) return;
      state.anim = null;
      if (anim.fallbackTimer) {
        window.clearTimeout(anim.fallbackTimer);
        anim.fallbackTimer = 0;
      }
      if (sampleCurrent) {
        const pos = sampleAnimPos(anim, performance.now());
        applyPosition(pos.x, pos.y);
      }
      if (anim.waapi) {
        try { anim.waapi.cancel(); } catch {}
      }
      anim.resolveWait({ok: true});
    }

    function stopMotion() {
      cancelActiveMove(false);
      if (state.rippleAnim) {
        try { state.rippleAnim.cancel(); } catch {}
        state.rippleAnim = null;
      }
      if (state.pressAnim) {
        try { state.pressAnim.cancel(); } catch {}
        state.pressAnim = null;
      }
    }

    function triggerPulse(px, py) {
      const rx = (typeof px === 'number' && Number.isFinite(px) ? px : state.curX).toFixed(2) + 'px';
      const ry = (typeof py === 'number' && Number.isFinite(py) ? py : state.curY).toFixed(2) + 'px';

      if (state.rippleAnim) {
        try { state.rippleAnim.cancel(); } catch {}
      }
      state.rippleAnim = ripple.animate(
        [
          {opacity: 0.95, transform: 'translate3d(' + rx + ', ' + ry + ', 0) scale(0.3)'},
          {opacity: 0, transform: 'translate3d(' + rx + ', ' + ry + ', 0) scale(1.65)'},
        ],
        {duration: 340, easing: 'cubic-bezier(0.16, 1, 0.3, 1)'},
      );

      if (state.pressAnim) {
        try { state.pressAnim.cancel(); } catch {}
      }
      state.pressAnim = cursorSvg.animate(
        [
          {transform: 'scale(1)'},
          {transform: 'scale(0.84)', offset: 0.38},
          {transform: 'scale(1)'},
        ],
        {duration: 170, easing: 'cubic-bezier(0.22, 1, 0.36, 1)'},
      );
    }

    function moveTo(targetX, targetY, opts) {
      const {vw, vh} = viewportSize();
      const tx = Math.max(2, Math.min(Math.max(2, vw - 2), Number(targetX)));
      const ty = Math.max(2, Math.min(Math.max(2, vh - 2), Number(targetY)));

      if (!opts.instant && state.anim && Math.hypot(tx - state.anim.toX, ty - state.anim.toY) < 1.5) {
        if (opts.pulse) {
          state.anim.pulseOnArrive = true;
        }
        return opts.waitForArrival ? state.anim.promise : null;
      }

      if (state.anim) {
        cancelActiveMove(true);
      }

      const reducedMotion = Boolean(
        window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches,
      );
      if (opts.instant || !state.initialized || document.hidden || reducedMotion) {
        state.initialized = true;
        applyPosition(tx, ty, vw, vh);
        if (opts.pulse) {
          triggerPulse(tx, ty);
        }
        return null;
      }

      const fromX = state.curX;
      const fromY = state.curY;
      const dx = tx - fromX;
      const dy = ty - fromY;
      const dist = Math.hypot(dx, dy);

      if (dist < 1.5) {
        applyPosition(tx, ty, vw, vh);
        if (opts.pulse) {
          triggerPulse(tx, ty);
        }
        return null;
      }

      updateBubbleFlip(tx, ty, vw, vh);

      const duration = Math.round(Math.max(110, Math.min(260, 85 + dist * 0.22)));
      const midX = (fromX + tx) * 0.5;
      const midY = (fromY + ty) * 0.5;
      const bend = Math.min(18, dist * 0.065) * (dx >= 0 ? -1 : 1);
      const nx = -dy / dist;
      const ny = dx / dist;
      const ctrlX = midX + nx * bend;
      const ctrlY = midY + ny * bend;

      const STEPS = 16;
      const keyframes = [];
      for (let i = 0; i <= STEPS; i += 1) {
        const rawT = i / STEPS;
        const t = 1 - Math.pow(1 - rawT, 3);
        const omt = 1 - t;
        const px = omt * omt * fromX + 2 * omt * t * ctrlX + t * t * tx;
        const py = omt * omt * fromY + 2 * omt * t * ctrlY + t * t * ty;
        keyframes.push({
          offset: rawT,
          transform: 'translate3d(' + (px - 2).toFixed(2) + 'px, ' + (py - 2).toFixed(2) + 'px, 0)',
        });
      }

      let resolveWait;
      const promise = new Promise((resolve) => {
        resolveWait = resolve;
      });

      const waapi = anchor.animate(keyframes, {
        duration,
        easing: 'linear',
        fill: 'forwards',
      });

      const anim = {
        fromX,
        fromY,
        ctrlX,
        ctrlY,
        toX: tx,
        toY: ty,
        startMs: performance.now(),
        duration,
        waapi,
        pulseOnArrive: Boolean(opts.pulse),
        promise,
        resolveWait,
        fallbackTimer: 0,
      };
      state.anim = anim;

      function complete() {
        if (state.anim !== anim) return;
        state.anim = null;
        if (anim.fallbackTimer) {
          window.clearTimeout(anim.fallbackTimer);
          anim.fallbackTimer = 0;
        }
        applyPosition(tx, ty, vw, vh);
        try { anim.waapi.cancel(); } catch {}
        if (anim.pulseOnArrive) {
          triggerPulse(tx, ty);
        }
        anim.resolveWait({ok: true});
      }

      waapi.finished.then(complete, complete);
      anim.fallbackTimer = window.setTimeout(complete, duration + 60);

      return opts.waitForArrival ? promise : null;
    }

    function syncHostDisplay() {
      const visible = !state.screenshotHidden && (state.active || Boolean(state.overlay));
      host.style.display = visible ? '' : 'none';
    }

    api = {
      setScreenshotHidden(hidden) {
        state.screenshotHidden = Boolean(hidden);
        if (state.hideDisplayTimer) {
          window.clearTimeout(state.hideDisplayTimer);
          state.hideDisplayTimer = 0;
        }
        syncHostDisplay();
      },
      update(patch) {
        if (!patch || typeof patch !== 'object') return {ok: true};
        if (typeof patch.screenshotHidden === 'boolean') {
          this.setScreenshotHidden(patch.screenshotHidden);
          if (patch.screenshotHidden) return {ok: true};
        }
        if (typeof patch.isDark === 'boolean') {
          state.isDark = patch.isDark;
        }
        if ('overlay' in patch) {
          const nextOverlay = patch.overlay && typeof patch.overlay === 'object' ? patch.overlay : null;
          const nextSig = overlaySignature(nextOverlay);
          if (nextSig !== state.overlaySig) {
            const prevKind = state.overlay ? state.overlay.kind : '';
            const nextKind = nextOverlay ? nextOverlay.kind : '';
            const prevId = state.overlay ? state.overlay.toolCallId || state.overlay.responseId || '' : '';
            const nextId = nextOverlay ? nextOverlay.toolCallId || nextOverlay.responseId || '' : '';
            state.overlay = nextOverlay;
            state.overlaySig = nextSig;
            state.submitting = false;
            state.submitError = '';
            if (!nextOverlay) {
              state.minimized = false;
              state.dragPos = null;
              state.waitNote = '';
              state.choiceStep = 0;
              state.choiceAnswers = {};
            } else if (prevKind !== nextKind || prevId !== nextId) {
              state.minimized = false;
              state.waitNote = '';
              state.choiceStep = 0;
              state.choiceAnswers = {};
            }
            renderOverlay();
          }
        }
        if (patch.resetSubmitting && state.submitting) {
          state.submitting = false;
          renderOverlay();
        }

        if (typeof patch.active === 'boolean') {
          state.active = patch.active;
          if (!patch.active && !state.overlay) {
            stopMotion();
            layer.classList.remove('is-active');
            state.phase = '';
            labelEl.textContent = '';
            bubble.classList.add('is-empty');
            syncVisualPhase();
            if (state.hideDisplayTimer) window.clearTimeout(state.hideDisplayTimer);
            state.hideDisplayTimer = window.setTimeout(() => {
              state.hideDisplayTimer = 0;
              if (!state.active && !state.overlay) host.style.display = 'none';
            }, 200);
            return {ok: true};
          }
          if (state.hideDisplayTimer) {
            window.clearTimeout(state.hideDisplayTimer);
            state.hideDisplayTimer = 0;
          }
          if (!state.screenshotHidden && host.style.display === 'none') {
            host.style.display = '';
            void layer.offsetWidth;
          }
          layer.classList.add('is-active');
        } else if (state.overlay) {
          if (state.hideDisplayTimer) {
            window.clearTimeout(state.hideDisplayTimer);
            state.hideDisplayTimer = 0;
          }
          if (!state.screenshotHidden && host.style.display === 'none') {
            host.style.display = '';
            void layer.offsetWidth;
          }
          layer.classList.add('is-active');
        }

        if (typeof patch.phase === 'string') {
          state.phase = patch.phase ? patch.phase.replace(/[^a-z0-9_-]/gi, '') : '';
        }
        syncVisualPhase();

        if (typeof patch.label === 'string') {
          labelEl.textContent = patch.label.trim().slice(0, 48);
        }
        bubble.classList.toggle('is-empty', !labelEl.textContent);

        const hasX = typeof patch.x === 'number' && Number.isFinite(patch.x);
        const hasY = typeof patch.y === 'number' && Number.isFinite(patch.y);
        if (hasX && hasY) {
          const waitPromise = moveTo(patch.x, patch.y, {
            instant: Boolean(patch.instant),
            pulse: Boolean(patch.pulse),
            waitForArrival: Boolean(patch.waitForArrival),
          });
          if (waitPromise) {
            return waitPromise;
          }
          return {ok: true};
        }
        if (!state.initialized) {
          const {vw, vh} = viewportSize();
          moveTo(Math.round(vw * 0.5), Math.round(vh * 0.35), {
            instant: true,
            pulse: false,
            waitForArrival: false,
          });
        }
        if (patch.pulse) {
          triggerPulse(state.curX, state.curY);
        }
        return {ok: true};
      },
    };

    globalThis[API_KEY] = api;
    return api;
  }

  const hud = ensureHud();
  return hud.update(args || {});
})
