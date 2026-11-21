import type {OfficialPackDefinition} from '../types';

/** 共享液态玻璃高光表面规则（避免多包重复定义）。 */
const LIQUID_GLASS_SURFACE = `
  backdrop-filter: blur(20px) saturate(165%);
  -webkit-backdrop-filter: blur(20px) saturate(165%);
  box-shadow:
    0 12px 32px -12px rgba(15, 23, 42, 0.28),
    inset 0 1px 0 rgba(255, 255, 255, 0.28);
`;

/** 液态玻璃主题皮肤：明暗双态冰透令牌 + 半透明折射侧栏。 */
export const liquidGlassThemePack: OfficialPackDefinition = {
  id: 'liquid-glass',
  cssText: `
:root {
  --lx-canvas: #070b14;
  --lx-canvas-subtle: rgba(12, 18, 34, 0.52);
  --lx-surface: rgba(16, 24, 44, 0.62);
  --lx-surface-elevated: rgba(22, 32, 56, 0.72);
  --lx-surface-sunken: rgba(10, 16, 30, 0.48);
  --lx-surface-sidebar: rgba(12, 18, 34, 0.30);
  --lx-border-subtle: rgba(186, 230, 253, 0.14);
  --lx-border-default: rgba(186, 230, 253, 0.24);
  --lx-border-strong: rgba(186, 230, 253, 0.36);
  --lx-border-focus: rgba(56, 189, 248, 0.85);
  --lx-accent: #38bdf8;
  --lx-accent-hover: #7dd3fc;
  --lx-accent-pressed: #0284c7;
  --lx-accent-soft: rgba(56, 189, 248, 0.16);
}

html.light,
html[data-theme="light"] {
  --lx-canvas: #eef4ff;
  --lx-canvas-subtle: rgba(240, 246, 255, 0.54);
  --lx-surface: rgba(255, 255, 255, 0.66);
  --lx-surface-elevated: rgba(255, 255, 255, 0.78);
  --lx-surface-sunken: rgba(238, 244, 255, 0.52);
  --lx-surface-sidebar: rgba(244, 248, 255, 0.34);
  --lx-border-subtle: rgba(148, 163, 184, 0.22);
  --lx-border-default: rgba(148, 163, 184, 0.34);
  --lx-border-strong: rgba(56, 189, 248, 0.38);
  --lx-border-focus: rgba(14, 165, 233, 0.82);
  --lx-accent: #0284c7;
  --lx-accent-hover: #0ea5e9;
  --lx-accent-pressed: #0369a1;
  --lx-accent-soft: rgba(14, 165, 233, 0.12);
}

aside[data-slot="sidebar"] {
  background-color: var(--lx-surface-sidebar) !important;
  backdrop-filter: blur(16px) saturate(165%) !important;
  -webkit-backdrop-filter: blur(16px) saturate(165%) !important;
  box-shadow: inset -1px 0 0 rgba(255, 255, 255, 0.18);
}
`,
};

/** 液态玻璃 · 任务进度套件（后台任务 / 清单 / 待发送队列）。 */
export const liquidGlassTaskProgressPack: OfficialPackDefinition = {
  id: 'liquid-glass-task-progress',
  cssText: `
.task-pill,
.task-panel,
[data-testid="pending-chat-queue"] {
  background: color-mix(in srgb, var(--lx-surface-elevated) 72%, transparent) !important;
  border: 1px solid var(--lx-border-default) !important;
  border-radius: 18px !important;
  ${LIQUID_GLASS_SURFACE}
}
`,
};

/** 液态玻璃 · 互动卡片套件（审批 / 计划 / 选择卡）。 */
export const liquidGlassInteractionCardPack: OfficialPackDefinition = {
  id: 'liquid-glass-interaction',
  cssText: `
[data-testid="command-approval-group"],
[data-testid="choice-question-group"],
[data-testid="plan-card"],
[data-testid="approval-card"],
[data-testid="choice-card"] {
  background: color-mix(in srgb, var(--lx-surface-elevated) 74%, transparent) !important;
  border: 1px solid var(--lx-border-default) !important;
  border-radius: 18px !important;
  ${LIQUID_GLASS_SURFACE}
}
`,
};

/** 液态玻璃 · 消息与过程流套件（用户气泡 / AI 正文 / 思考 / 工具 / 子代理）。 */
export const liquidGlassChatMessagePack: OfficialPackDefinition = {
  id: 'liquid-glass-chat-message',
  cssText: `
[data-slot="user-message-bubble"] {
  background: color-mix(in srgb, var(--lx-accent) 16%, var(--lx-surface-elevated)) !important;
  border: 1px solid color-mix(in srgb, var(--lx-accent) 32%, var(--lx-border-default)) !important;
  border-radius: 18px !important;
  ${LIQUID_GLASS_SURFACE}
}

[data-slot="process-panel"],
[data-slot="process-thought"],
[data-slot="process-tool"],
[data-slot="process-sub-agent"] {
  background: color-mix(in srgb, var(--lx-surface) 64%, transparent) !important;
  border: 1px solid var(--lx-border-subtle) !important;
  border-radius: 14px !important;
  backdrop-filter: blur(14px) saturate(145%);
  -webkit-backdrop-filter: blur(14px) saturate(145%);
}
`,
};
