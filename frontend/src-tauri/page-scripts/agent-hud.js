/**
 * 内置浏览器 Agent 虚拟鼠标指针 + 协作胶囊状态标签（Closed Shadow DOM 隔离注入）。
 *
 * 设计约束：
 * 1. 挂在 document.documentElement 下且使用 closed ShadowRoot，完全隔绝页面样式，
 *    也不被 query.js 的 document.querySelectorAll / TreeWalker(document.body) 扫到。
 * 2. 整层 pointer-events: none，不拦截任何真实或 CDP 鼠标事件。
 * 3. 指针移动使用 rAF + 距离自适应时长 + 轻微二次贝塞尔弧线 + easeOutCubic，
 *    中途收到新坐标时从当前插值点无缝转向，无瞬移、无抖动。
 * 4. 截图前通过 screenshotHidden: true 立即隐藏（无淡出延迟），截完立即恢复。
 * 5. 非激活态彻底停止 rAF 与脉冲动画，淡出完成后 display: none 释放合成层，零空转开销。
 */
(function (args) {
  const HOST_ID = '__lx_agent_hud__';
  const API_KEY = '__lx_agent_hud_api__';

  const existingApi = globalThis[API_KEY];
  if (!existingApi && (!args || args.active === false || typeof args.screenshotHidden === 'boolean')) {
    return {ok: true};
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
          will-change: transform;
          pointer-events: none;
        }
        .cursor-svg {
          display: block;
          width: 20px;
          height: 20px;
          transform-origin: 2px 2px;
          filter: drop-shadow(0 2px 5px rgba(37, 99, 235, 0.32));
          transition: transform 110ms cubic-bezier(0.22, 1, 0.36, 1);
        }
        .cursor-svg.is-pressing {
          transform: scale(0.84);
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
          transform: translate3d(-999px, -999px, 0) scale(0.3);
        }
        .ripple.is-firing {
          animation: lx-ripple 360ms cubic-bezier(0.16, 1, 0.3, 1) forwards;
        }
        @keyframes lx-ripple {
          0% { opacity: 0.95; transform: translate3d(var(--rx), var(--ry), 0) scale(0.3); }
          100% { opacity: 0; transform: translate3d(var(--rx), var(--ry), 0) scale(1.65); }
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
          transition: transform 140ms cubic-bezier(0.22, 1, 0.36, 1), opacity 140ms ease, background 180ms ease, box-shadow 180ms ease;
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
      </style>
      <div class="layer">
        <div class="edge-glow"></div>
        <div class="ripple"></div>
        <div class="cursor-anchor">
          <svg class="cursor-svg" viewBox="0 0 20 20" fill="none" xmlns="http://www.w3.org/2000/svg">
            <path class="cursor-path" d="M2.6 2.2L16.4 8.2C17 8.5 16.9 9.4 16.2 9.6L10.5 11.1L8.9 16.7C8.7 17.4 7.8 17.5 7.5 16.8L1.8 3.2C1.5 2.5 2 1.9 2.6 2.2Z" stroke="#FFFFFF" stroke-width="1.65" stroke-linejoin="round"/>
          </svg>
          <div class="bubble is-empty">
            <div class="row-head">
              <span class="label"></span>
            </div>
          </div>
        </div>
      </div>
    `;

    (document.documentElement || document.body).appendChild(host);

    const layer = root.querySelector('.layer');
    const edgeGlow = root.querySelector('.edge-glow');
    const anchor = root.querySelector('.cursor-anchor');
    const cursorSvg = root.querySelector('.cursor-svg');
    const ripple = root.querySelector('.ripple');
    const bubble = root.querySelector('.bubble');
    const labelEl = root.querySelector('.label');

    const state = {
      active: false,
      initialized: false,
      curX: 0,
      curY: 0,
      rafId: 0,
      anim: null,
      pressTimer: 0,
      hideDisplayTimer: 0,
      screenshotHidden: false,
    };

    function applyPosition(x, y) {
      state.curX = x;
      state.curY = y;
      // 光标尖端在 SVG (2, 2) 处，减去偏移使尖端精准落在目标坐标
      anchor.style.transform = 'translate3d(' + (x - 2).toFixed(1) + 'px, ' + (y - 2).toFixed(1) + 'px, 0)';
      const vw = window.innerWidth || document.documentElement.clientWidth || 1280;
      const vh = window.innerHeight || document.documentElement.clientHeight || 800;
      bubble.classList.toggle('flip-x', x > vw - 240);
      bubble.classList.toggle('flip-y', y > vh - 72);
    }

    function stopMotion() {
      if (state.rafId) {
        window.cancelAnimationFrame(state.rafId);
        state.rafId = 0;
      }
      state.anim = null;
      if (state.pressTimer) {
        window.clearTimeout(state.pressTimer);
        state.pressTimer = 0;
      }
      cursorSvg.classList.remove('is-pressing');
      ripple.classList.remove('is-firing');
    }

    function stepAnimation(now) {
      const anim = state.anim;
      if (!anim) {
        state.rafId = 0;
        return;
      }
      if (anim.start === null) {
        anim.start = now;
      }
      const rawT = anim.duration > 0 ? Math.max(0, Math.min(1, (now - anim.start) / anim.duration)) : 1;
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
        start: null,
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
        if (!patch || typeof patch !== 'object') return;
        if (typeof patch.screenshotHidden === 'boolean') {
          this.setScreenshotHidden(patch.screenshotHidden);
          if (patch.screenshotHidden) return;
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
            return;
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
          const safePhase = patch.phase ? patch.phase.replace(/[^a-z0-9_-]/gi, '') : '';
          const paused = safePhase === 'paused';
          anchor.classList.toggle('is-paused', paused);
          edgeGlow.classList.toggle('is-paused', paused);
        }
        if (typeof patch.label === 'string') {
          labelEl.textContent = patch.label.trim().slice(0, 48);
        }
        bubble.classList.toggle('is-empty', !labelEl.textContent);
      },
    };

    globalThis[API_KEY] = api;
    return api;
  }

  const hud = ensureHud();
  hud.update(args || {});
  return {ok: true};
})
