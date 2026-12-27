/**
 * 内置浏览器 Agent 虚拟鼠标指针 + 协作胶囊状态标签（Closed Shadow DOM 隔离注入）。
 *
 * 设计约束：
 * 1. 挂在 document.documentElement 下且使用 closed ShadowRoot，完全隔绝页面样式，
 *    也不被 query.js 的 document.querySelectorAll / TreeWalker(document.body) 扫到。
 * 2. 样式通过 Constructable Stylesheets（CSSStyleSheet + adoptedStyleSheets）注入，
 *    DOM 通过 createElement / createElementNS 构建，彻底免疫目标页严格 CSP
 *    （如 style-src 'self' 'nonce-...'）与 Trusted Types 拦截。
 * 3. 指针移动使用 Web Animations API（合成器线程驱动）+ 距离自适应时长 + 轻微二次贝塞尔弧线
 *    + easeOutCubic，到达目标后再触发点击按压与波纹，支持 waitForArrival 返回 Promise 供
 *    CDP 点击/输入同步等待，避免「按钮先响应、指针后慢爬过去」与主线程卡顿掉帧。
 * 4. 截图前通过 screenshotHidden: true 立即隐藏（无淡出延迟），截完立即恢复。
 * 5. 非激活态彻底停止动画，淡出完成后 display: none 释放合成层，零空转开销。
 */
(function (args) {
  const HOST_ID = '__lx_agent_hud__';
  const API_KEY = '__lx_agent_hud_api__';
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
      transition: box-shadow 200ms ease;
    }
    .layer.is-active .edge-glow {
      animation: lx-edge-breathe 2.4s ease-in-out infinite;
    }
    .layer.is-active .edge-glow.is-paused {
      animation: none;
      opacity: 0.85;
      box-shadow:
        inset 0 0 0 2px rgba(245, 158, 11, 0.56),
        inset 0 0 24px 4px rgba(245, 158, 11, 0.28),
        inset 0 0 52px 8px rgba(251, 191, 36, 0.14);
    }
    @keyframes lx-edge-breathe {
      0%, 100% { opacity: 0.72; }
      50% { opacity: 1; }
    }
    @media (prefers-reduced-motion: reduce) {
      .layer.is-active .edge-glow {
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
  `;

  const existingApi = globalThis[API_KEY];
  if (!existingApi && (!args || args.active === false || typeof args.screenshotHidden === 'boolean')) {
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

    rowHead.appendChild(labelEl);
    bubble.appendChild(rowHead);
    anchor.appendChild(cursorSvg);
    anchor.appendChild(bubble);

    layer.appendChild(edgeGlow);
    layer.appendChild(ripple);
    layer.appendChild(anchor);
    root.appendChild(layer);

    return {layer, edgeGlow, ripple, anchor, cursorSvg, bubble, labelEl};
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
    const {layer, edgeGlow, ripple, anchor, cursorSvg, bubble, labelEl} = buildHudDom(root);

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
    };

    function viewportSize() {
      return {
        vw: window.innerWidth || document.documentElement.clientWidth || 1280,
        vh: window.innerHeight || document.documentElement.clientHeight || 800,
      };
    }

    function updateBubbleFlip(x, y, vw, vh) {
      bubble.classList.toggle('flip-x', x > vw - 240);
      bubble.classList.toggle('flip-y', y > vh - 72);
    }

    function applyPosition(x, y, vw, vh) {
      state.curX = x;
      state.curY = y;
      // 光标尖端在 SVG (2, 2) 处，减去偏移使尖端精准落在目标坐标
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

      // 正在飞向同一坐标时直接复用当前动画，避免前端状态同步重发打断平滑过渡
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

      // 提前按落点方向设置气泡翻转，避免移动过程中反复触发重排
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
      // 窗口最小化或切走标签导致合成器暂停时兜底收口，防止调用方无限等待
      anim.fallbackTimer = window.setTimeout(complete, duration + 60);

      return opts.waitForArrival ? promise : null;
    }

    function syncHostDisplay() {
      host.style.display = state.screenshotHidden || !state.active ? 'none' : '';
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
        if (typeof patch.active === 'boolean') {
          state.active = patch.active;
          if (!patch.active) {
            stopMotion();
            layer.classList.remove('is-active');
            anchor.classList.remove('is-paused');
            edgeGlow.classList.remove('is-paused');
            labelEl.textContent = '';
            bubble.classList.add('is-empty');
            if (state.hideDisplayTimer) window.clearTimeout(state.hideDisplayTimer);
            state.hideDisplayTimer = window.setTimeout(() => {
              state.hideDisplayTimer = 0;
              if (!state.active) host.style.display = 'none';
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
        }
        if (typeof patch.phase === 'string') {
          const safePhase = patch.phase ? patch.phase.replace(/[^a-z0-9_-]/gi, '') : '';
          const paused = safePhase === 'paused';
          anchor.classList.toggle('is-paused', paused);
          edgeGlow.classList.toggle('is-paused', paused);
        }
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
