/**
 * Agent 接管遮罩：蓝色光环、忙碌横幅与输入屏蔽层。
 *
 * <p>注入方式见 mcp/page-scripts.cjs：本文件是函数体，拼接 common.js 后作为 IIFE 执行，
 * 参数由 args 传入，不再靠字符串模板拼布尔值。</p>
 *
 * <p>{@code lockedByAgent} 为真时页面交互被屏蔽，直到用户点击「人工接管」；
 * {@code shieldVisible} 单独控制屏蔽层，让自动化派发的输入能穿过自己设的遮罩。</p>
 */

const HOST_ID = '__lingxi_agent_overlay_host__';
const glowVisible = Boolean(args.glowVisible);
const busyVisible = Boolean(args.busyVisible);
const shieldVisible = Boolean(args.shieldVisible);
const lockedByAgent = Boolean(args.lockedByAgent);
const waitForPaint = Boolean(args.waitForPaint);

window.__lingxiAgentShieldActive = shieldVisible;
if (!window.__lingxiAgentInputGuardInstalled) {
  window.__lingxiAgentInputGuardInstalled = true;
  const blockIfShielded = e => {
    if (!window.__lingxiAgentShieldActive) return;
    e.preventDefault();
    e.stopPropagation();
    e.stopImmediatePropagation();
  };
  for (const evt of ['keydown', 'keypress', 'keyup', 'mousedown', 'mouseup', 'click', 'dblclick', 'contextmenu', 'wheel', 'touchstart']) {
    window.addEventListener(evt, blockIfShielded, true);
  }
}
if (!glowVisible && !busyVisible) {
  try { document.querySelectorAll('[data-lx-agent-flash]').forEach(n => n.remove()); } catch {}
}
const existing = document.getElementById(HOST_ID);
if (!glowVisible && !busyVisible) {
  if (existing) existing.remove();
  if (waitForPaint && typeof requestAnimationFrame === 'function') {
    return new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
  }
  return;
}
const rootEl = document.documentElement || document.body;
if (!rootEl) return;
let host = existing;
if (!host) {
  host = document.createElement('div');
  host.id = HOST_ID;
  host.setAttribute('aria-hidden', 'true');
  host.style.cssText = 'position:fixed;inset:0;z-index:2147483647;pointer-events:none;margin:0;padding:0;border:0;background:transparent;';
  const shadow = host.attachShadow({mode: 'closed'});
  shadow.innerHTML = `
    <style>
      @keyframes lingxi-ring-pulse {
        0%, 100% {
          box-shadow:
            inset 0 0 18px 2px rgba(59, 130, 246, 0.32),
            inset 0 0 56px 12px rgba(37, 99, 235, 0.22),
            inset 0 0 110px 24px rgba(59, 130, 246, 0.12);
        }
        50% {
          box-shadow:
            inset 0 0 24px 4px rgba(96, 165, 250, 0.45),
            inset 0 0 72px 18px rgba(59, 130, 246, 0.30),
            inset 0 0 130px 32px rgba(37, 99, 235, 0.16);
        }
      }
      @keyframes lingxi-spin {
        to { transform: rotate(360deg); }
      }
      .shield {
        position: fixed;
        inset: 0;
        pointer-events: auto;
        background: transparent;
        cursor: not-allowed;
      }
      .ring {
        position: fixed;
        inset: 0;
        pointer-events: none;
        animation: lingxi-ring-pulse 2.4s ease-in-out infinite;
      }
      .banner {
        position: fixed;
        top: 14px;
        left: 50%;
        transform: translateX(-50%);
        display: inline-flex;
        align-items: center;
        gap: 8px;
        padding: 6px 14px;
        border-radius: 9999px;
        background: rgba(10, 10, 10, 0.86);
        border: 1px solid rgba(255, 255, 255, 0.55);
        box-shadow: 0 6px 20px rgba(0, 0, 0, 0.28);
        backdrop-filter: blur(8px);
        color: #f4f4f5;
        font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei", sans-serif;
        font-size: 12px;
        font-weight: 500;
        letter-spacing: 0.02em;
        white-space: nowrap;
        pointer-events: none;
        user-select: none;
      }
      .spinner {
        width: 12px;
        height: 12px;
        border-radius: 50%;
        border: 1.8px solid rgba(147, 197, 253, 0.35);
        border-top-color: #60a5fa;
        animation: lingxi-spin 0.75s linear infinite;
        flex-shrink: 0;
      }
    </style>
    <div class="shield" data-role="shield"></div>
    <div class="ring" data-role="ring"></div>
    <div class="banner" data-role="banner">
      <span class="spinner" data-role="spinner"></span>
      <span class="idle-dot" data-role="idle-dot" style="display:none;width:7px;height:7px;border-radius:50%;background:#60a5fa;box-shadow:0 0 6px rgba(96,165,250,0.8);flex-shrink:0;"></span>
      <span data-role="banner-text">浏览器正在被 LingXi 操控</span>
    </div>
  `;
  host.__lingxiShadow = shadow;
  rootEl.appendChild(host);
}
host.style.pointerEvents = shieldVisible ? 'auto' : 'none';
const shadow = host.__lingxiShadow;
if (shadow) {
  const shield = shadow.querySelector('[data-role="shield"]');
  const ring = shadow.querySelector('[data-role="ring"]');
  const banner = shadow.querySelector('[data-role="banner"]');
  const spinner = shadow.querySelector('[data-role="spinner"]');
  const idleDot = shadow.querySelector('[data-role="idle-dot"]');
  const bannerText = shadow.querySelector('[data-role="banner-text"]');
  const showBanner = busyVisible || lockedByAgent;
  if (shield) shield.style.display = shieldVisible ? 'block' : 'none';
  if (ring) ring.style.display = glowVisible ? 'block' : 'none';
  if (banner) banner.style.display = showBanner ? 'inline-flex' : 'none';
  if (spinner) spinner.style.display = busyVisible ? 'inline-block' : 'none';
  if (idleDot) idleDot.style.display = !busyVisible && lockedByAgent ? 'inline-block' : 'none';
  if (bannerText) bannerText.textContent = busyVisible ? 'LingXi 正在操作页面' : 'LingXi 接管中 · 点击「人工接管」可操作';
}
