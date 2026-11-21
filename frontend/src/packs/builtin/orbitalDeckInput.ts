import type {OfficialPackDefinition} from '../types';
import OrbitalContextGauge from './OrbitalContextGauge.vue';
import OrbitalLaunchButton from './OrbitalLaunchButton.vue';
import OrbitalModelSwitcher from './OrbitalModelSwitcher.vue';

/**
 * 全息指挥台 · 互动输入舱（输入框扩展包）：
 * 全面接管上下文遥测仪、模型矩阵切换器与等离子发射/中止按钮三个槽位，
 * 并通过双层倒角、微点阵底纹、顶部能量导轨与物理弹簧反馈打造截然不同的交互体验。
 */
export const orbitalDeckInputPack: OfficialPackDefinition = {
  id: 'orbital-deck-input',
  slots: {
    chatInput: {
      contextUsage: OrbitalContextGauge,
      modelSelector: OrbitalModelSwitcher,
      sendButton: OrbitalLaunchButton,
    },
  },
  cssText: `
[data-slot="chat-input-card"] {
  --pb-radius: 14px;
  --lx-deck-spring: linear(0, 0.016 0.5%, 0.226 2%, 1.08 8%, 1.01 18%, 0.996 40%, 1);
  border-radius: 14px !important;
  padding: 14px 16px !important;
  background-color: color-mix(in srgb, var(--lx-surface-elevated) 88%, var(--lx-surface-sunken)) !important;
  background-image:
    radial-gradient(color-mix(in srgb, var(--lx-accent) 14%, transparent) 1px, transparent 1px),
    linear-gradient(180deg, color-mix(in srgb, var(--lx-accent) 5%, transparent), transparent 46%) !important;
  background-size: 16px 16px, 100% 100% !important;
  background-position: 0 0, 0 0 !important;
  border: 1px solid color-mix(in srgb, var(--lx-accent) 26%, var(--lx-border-default)) !important;
  box-shadow:
    0 12px 32px -12px rgba(0, 0, 0, 0.42),
    inset 0 1px 0 color-mix(in srgb, var(--lx-accent) 18%, transparent),
    inset 0 0 0 1px color-mix(in srgb, var(--lx-border-subtle) 65%, transparent) !important;
  backdrop-filter: blur(18px) saturate(145%);
  transition:
    transform 380ms var(--lx-deck-spring),
    border-color 200ms ease,
    box-shadow 260ms ease,
    background-color 200ms ease;
}

@supports not (transition-timing-function: linear(0, 1)) {
  [data-slot="chat-input-card"] {
    transition-timing-function: cubic-bezier(0.22, 1.25, 0.36, 1), ease, ease, ease;
  }
}

[data-slot="chat-input-card"]::after {
  content: '';
  position: absolute;
  top: 0;
  left: 14px;
  right: 14px;
  height: 2px;
  border-radius: 999px;
  pointer-events: none;
  opacity: 0.45;
  background: linear-gradient(
    90deg,
    transparent,
    color-mix(in srgb, var(--lx-accent) 85%, transparent) 50%,
    transparent
  );
  transition: opacity 220ms ease, transform 280ms ease;
}

[data-slot="chat-input-card"]:focus-within {
  transform: translateY(-2px);
  border-color: color-mix(in srgb, var(--lx-accent) 78%, var(--lx-border-strong)) !important;
  box-shadow:
    0 18px 38px -14px color-mix(in srgb, var(--lx-accent) 28%, rgba(0, 0, 0, 0.55)),
    0 0 0 3px color-mix(in srgb, var(--lx-accent) 18%, transparent),
    inset 0 1px 0 color-mix(in srgb, var(--lx-accent) 36%, transparent) !important;
}

[data-slot="chat-input-card"]:focus-within::after {
  opacity: 1;
}

[data-slot="chat-input-card"][data-busy]::after {
  opacity: 1;
  background: linear-gradient(
    90deg,
    transparent 0%,
    var(--lx-accent) 35%,
    color-mix(in srgb, var(--lx-accent-hover) 80%, white 20%) 50%,
    var(--lx-accent) 65%,
    transparent 100%
  );
}

@media (prefers-reduced-motion: no-preference) {
  [data-slot="chat-input-card"][data-busy]::after {
    animation: lx-orbital-rail-scan 1.9s ease-in-out infinite;
  }
}

@media (prefers-reduced-motion: reduce) {
  [data-slot="chat-input-card"] {
    transition: border-color 200ms ease, box-shadow 200ms ease, background-color 200ms ease;
  }
  [data-slot="chat-input-card"]:focus-within {
    transform: none;
  }
}

[data-slot="chat-input-card"] textarea {
  caret-color: var(--lx-accent);
  letter-spacing: 0.01em;
}

[data-slot="chat-input-card"] textarea::selection {
  background: color-mix(in srgb, var(--lx-accent) 28%, transparent);
}

[data-slot="chat-input-card"] button:not(:disabled):active {
  transform: scale(0.95);
}

@keyframes lx-orbital-rail-scan {
  0%, 100% {
    opacity: 0.45;
    transform: scaleX(0.72);
  }
  50% {
    opacity: 1;
    transform: scaleX(1);
  }
}
`,
};
