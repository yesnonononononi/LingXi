/**
 * 内置浏览器 Agent 虚拟鼠标指针 + 紧贴指针的流式状态气泡（Closed Shadow DOM 隔离注入）。
 *
 * 设计约束：
 * 1. 挂在 document.documentElement 下且使用 closed ShadowRoot，完全隔绝页面样式，
 *    也不被 query.js 的 document.querySelectorAll / TreeWalker(document.body) 扫到。
 * 2. 整层 pointer-events: none，不拦截任何真实或 CDP 鼠标事件。
 * 3. 指针移动使用 rAF + 距离自适应时长 + 轻微二次贝塞尔弧线 + easeOutCubic，
 *    中途收到新坐标时从当前插值点无缝转向，无瞬移、无抖动。
 * 4. 截图前通过 screenshotHidden: true 立即隐藏（无淡出延迟），截完立即恢复。
 */
(function (args) {
  const HOST_ID = '__lx_agent_hud__';
  const API_KEY = '__lx_agent_hud_api__';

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
      'position: fixed',
      'inset: 0',
      'z-index: 2147483647',
      'pointer-events: none',
      'overflow: hidden',
      'contain: layout style paint',
    ].join(';');

    const root = host.attachShadow({mode: 'closed'});
    root.innerHTML = `
      <style>
        :host {
          all: initial;
          pointer-events: none;
        }
        .layer {
          position: fixed;
          inset: 0;
          pointer-events: none;
          opacity: 0;
          transition: opacity 180ms ease;
          font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif;
        }
        .layer.is-active {
          opacity: 1;
        }
        .cursor-anchor {
          position: fixed;
          left: 0;
          top: 0;
          will-change: transform;
          pointer-events: none;
        }
        .cursor-svg {
          display: block;
          width: 22px;
          height: 22px;
          transform-origin: 2px 2px;
          filter: drop-shadow(0 2px 5px rgba(0, 0, 0, 0.28));
          transition: transform 110ms cubic-bezier(0.22, 1, 0.36, 1);
        }
        .cursor-svg.is-pressing {
          transform: scale(0.86);
        }
        .ripple {
          position: fixed;
          left: 0;
          top: 0;
          width: 28px;
          height: 28px;
          margin-left: -14px;
          margin-top: -14px;
          border-radius: 999px;
          border: 2px solid rgba(17, 17, 19, 0.72);
          box-shadow: 0 0 0 1px rgba(255, 255, 255, 0.78);
          pointer-events: none;
          opacity: 0;
          transform: translate3d(-999px, -999px, 0) scale(0.35);
        }
        .ripple.is-firing {
          animation: lx-ripple 320ms cubic-bezier(0.16, 1, 0.3, 1) forwards;
        }
        @keyframes lx-ripple {
          0% { opacity: 0.92; transform: translate3d(var(--rx), var(--ry), 0) scale(0.32); }
          100% { opacity: 0; transform: translate3d(var(--rx), var(--ry), 0) scale(1.45); }
        }
        .bubble {
          position: absolute;
          left: 14px;
          top: 18px;
          max-width: 248px;
          min-width: 96px;
          padding: 6px 10px;
          border-radius: 10px;
          background: rgba(17, 17, 20, 0.90);
          color: #f5f5f7;
          border: 1px solid rgba(255, 255, 255, 0.14);
          box-shadow: 0 8px 24px rgba(0, 0, 0, 0.24);
          backdrop-filter: blur(10px);
          -webkit-backdrop-filter: blur(10px);
          box-sizing: border-box;
          pointer-events: none;
          transition: transform 140ms cubic-bezier(0.22, 1, 0.36, 1), opacity 140ms ease;
        }
        .bubble.is-empty {
          display: none;
        }
        .bubble.flip-x {
          left: auto;
          right: 12px;
        }
        .bubble.flip-y {
          top: auto;
          bottom: 12px;
        }
        .row-head {
          display: flex;
          align-items: center;
          gap: 6px;
          font-size: 12px;
          line-height: 16px;
          font-weight: 500;
          letter-spacing: 0.01em;
          white-space: nowrap;
          overflow: hidden;
          text-overflow: ellipsis;
        }
        .dot {
          width: 6px;
          height: 6px;
          border-radius: 999px;
          flex-shrink: 0;
          background: #ffffff;
        }
        .dot.phase-thinking,
        .dot.phase-busy {
          background: #34d399;
          animation: lx-pulse 1.2s ease-in-out infinite;
        }
        .dot.phase-paused {
          background: #fbbf24;
        }
        .dot.phase-click,
        .dot.phase-fill,
        .dot.phase-scroll,
        .dot.phase-navigate {
          background: #60a5fa;
        }
        @keyframes lx-pulse {
          0%, 100% { opacity: 1; transform: scale(1); }
          50% { opacity: 0.42; transform: scale(0.76); }
        }
        .label {
          overflow: hidden;
          text-overflow: ellipsis;
        }
        .stream {
          margin-top: 3px;
          font-size: 11px;
          line-height: 15px;
          color: rgba(245, 245, 247, 0.76);
          display: -webkit-box;
          -webkit-line-clamp: 2;
          -webkit-box-orient: vertical;
          overflow: hidden;
          word-break: break-word;
        }
        .stream:empty {
          display: none;
        }
      </style>
      <div class="layer">
        <div class="ripple"></div>
        <div class="cursor-anchor">
          <svg class="cursor-svg" viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">
            <path d="M4.2 3.2L19.4 10.6L12.4 12.8L9.6 19.8L4.2 3.2Z" fill="#111114" stroke="#FFFFFF" stroke-width="1.75" stroke-linejoin="round"/>
          </svg>
          <div class="bubble is-empty">
            <div class="row-head">
              <span class="dot"></span>
              <span class="label"></span>
            </div>
            <div class="stream"></div>
          </div>
        </div>
      </div>
    `;

    (document.documentElement || document.body).appendChild(host);

    const layer = root.querySelector('.layer');
    const anchor = root.querySelector('.cursor-anchor');
    const cursorSvg = root.querySelector('.cursor-svg');
    const ripple = root.querySelector('.ripple');
    const bubble = root.querySelector('.bubble');
    const dot = root.querySelector('.dot');
    const labelEl = root.querySelector('.label');
    const streamEl = root.querySelector('.stream');

    const state = {
      initialized: false,
      curX: 0,
      curY: 0,
      rafId: 0,
      anim: null,
      pressTimer: 0,
      screenshotHidden: false,
    };

    function applyPosition(x, y) {
      state.curX = x;
      state.curY = y;
      anchor.style.transform = 'translate3d(' + x.toFixed(1) + 'px, ' + y.toFixed(1) + 'px, 0)';
      const vw = window.innerWidth || document.documentElement.clientWidth || 1280;
      const vh = window.innerHeight || document.documentElement.clientHeight || 800;
      bubble.classList.toggle('flip-x', x > vw - 268);
      bubble.classList.toggle('flip-y', y > vh - 92);
    }

    function stepAnimation(now) {
      const anim = state.anim;
      if (!anim) {
        state.rafId = 0;
        return;
      }
      const rawT = anim.duration > 0 ? Math.min(1, (now - anim.start) / anim.duration) : 1;
      const t = 1 - Math.pow(1 - rawT, 3);
      const omt = 1 - t;
      // 二次贝塞尔插值：带轻微弧度的自然指针轨迹
      const x = omt * omt * anim.fromX + 2 * omt * t * anim.ctrlX + t * t * anim.toX;
      const y = omt * omt * anim.fromY + 2 * omt * t * anim.ctrlY + t * t * anim.toY;
      applyPosition(x, y);

      if (rawT < 1) {
        state.rafId = window.requestAnimationFrame(stepAnimation);
      } else {
        state.anim = null;
        state.rafId = 0;
        applyPosition(anim.toX, anim.toY);
      }
    }

    function moveTo(targetX, targetY, instant) {
      const vw = window.innerWidth || document.documentElement.clientWidth || 1280;
      const vh = window.innerHeight || document.documentElement.clientHeight || 800;
      const tx = Math.max(2, Math.min(Math.max(2, vw - 2), Number(targetX)));
      const ty = Math.max(2, Math.min(Math.max(2, vh - 2), Number(targetY)));

      if (instant || !state.initialized) {
        if (state.rafId) {
          window.cancelAnimationFrame(state.rafId);
          state.rafId = 0;
        }
        state.anim = null;
        state.initialized = true;
        applyPosition(tx, ty);
        return;
      }

      const fromX = state.curX;
      const fromY = state.curY;
      const dx = tx - fromX;
      const dy = ty - fromY;
      const dist = Math.hypot(dx, dy);

      if (dist < 1.5) {
        applyPosition(tx, ty);
        return;
      }

      const duration = Math.max(150, Math.min(420, 110 + dist * 0.35));
      const midX = (fromX + tx) * 0.5;
      const midY = (fromY + ty) * 0.5;
      const bend = Math.min(20, dist * 0.08) * (dx >= 0 ? -1 : 1);
      const nx = -dy / dist;
      const ny = dx / dist;

      state.anim = {
        fromX,
        fromY,
        ctrlX: midX + nx * bend,
        ctrlY: midY + ny * bend,
        toX: tx,
        toY: ty,
        start: performance.now(),
        duration,
      };
      if (!state.rafId) {
        state.rafId = window.requestAnimationFrame(stepAnimation);
      }
    }

    function triggerPulse(px, py) {
      const rx = (typeof px === 'number' && Number.isFinite(px) ? px : state.curX).toFixed(1) + 'px';
      const ry = (typeof py === 'number' && Number.isFinite(py) ? py : state.curY).toFixed(1) + 'px';
      ripple.style.setProperty('--rx', rx);
      ripple.style.setProperty('--ry', ry);
      ripple.classList.remove('is-firing');
      void ripple.offsetWidth;
      ripple.classList.add('is-firing');

      cursorSvg.classList.add('is-pressing');
      if (state.pressTimer) window.clearTimeout(state.pressTimer);
      state.pressTimer = window.setTimeout(() => {
        cursorSvg.classList.remove('is-pressing');
        state.pressTimer = 0;
      }, 130);
    }

    function clampTailText(text, maxLen) {
      const normalized = String(text || '').replace(/\s+/g, ' ').trim();
      if (!normalized) return '';
      if (normalized.length <= maxLen) return normalized;
      return '…' + normalized.slice(normalized.length - maxLen);
    }

    api = {
      setScreenshotHidden(hidden) {
        state.screenshotHidden = Boolean(hidden);
        host.style.display = state.screenshotHidden ? 'none' : '';
      },
      update(patch) {
        if (!patch || typeof patch !== 'object') return;
        if (typeof patch.screenshotHidden === 'boolean') {
          this.setScreenshotHidden(patch.screenshotHidden);
          if (patch.screenshotHidden) return;
        }
        if (typeof patch.active === 'boolean') {
          layer.classList.toggle('is-active', patch.active);
          if (!patch.active) return;
        }
        const hasX = typeof patch.x === 'number' && Number.isFinite(patch.x);
        const hasY = typeof patch.y === 'number' && Number.isFinite(patch.y);
        if (hasX && hasY) {
          moveTo(patch.x, patch.y, Boolean(patch.instant));
        } else if (!state.initialized) {
          const vw = window.innerWidth || document.documentElement.clientWidth || 1280;
          const vh = window.innerHeight || document.documentElement.clientHeight || 800;
          moveTo(Math.round(vw * 0.5), Math.round(vh * 0.35), true);
        }
        if (patch.pulse) {
          triggerPulse(hasX ? patch.x : state.curX, hasY ? patch.y : state.curY);
        }
        if (typeof patch.phase === 'string') {
          dot.className = 'dot' + (patch.phase ? ' phase-' + patch.phase.replace(/[^a-z0-9_-]/gi, '') : '');
        }
        if (typeof patch.label === 'string') {
          labelEl.textContent = patch.label.trim().slice(0, 48);
        }
        if (typeof patch.streamText === 'string') {
          streamEl.textContent = clampTailText(patch.streamText, 64);
        }
        const hasContent = Boolean(labelEl.textContent || streamEl.textContent);
        bubble.classList.toggle('is-empty', !hasContent);
      },
    };

    globalThis[API_KEY] = api;
    return api;
  }

  const hud = ensureHud();
  hud.update(args || {});
  return {ok: true};
})
