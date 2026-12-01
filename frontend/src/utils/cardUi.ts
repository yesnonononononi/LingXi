/**
 * 卡片视觉 token 的唯一定义处（状态色 / 图标 / 容器样式）。
 *
 * <p>为什么集中：三类卡片（PLAN / CHOICE / COMMAND）此前各写一套状态徽标与容器样式，
 * 导致 light 主题下出现 `text-lx-success`/`text-lx-warning` 这类低对比度（≈2.1–3.9:1，低于 WCAG AA 4.5:1）
 * 的写法，且内边距 / 圆角 / 阴影三处漂移。这里收成一套：light 用 `*-50 底 + *-700 字 + *-200/60 边框`，
 * dark 用 `*-950/30 底 + *-400 字`，与 COMMAND 卡已确立的正确写法对齐。</p>
 */

/** 卡片状态语义色（由 outcome / pending 派生）。 */
export type CardTone = 'approved' | 'rejected' | 'pending' | 'unknown';

/** 由卡片展示数据派生状态语义色：待决策 → pending；已决按 outcome 归类（未知不臆断成功）。 */
export function resolveCardTone(card: { pending?: boolean; outcome?: string }): CardTone {
  if (card.pending === true) return 'pending';
  const outcome = String(card.outcome ?? '').trim().toUpperCase();
  if (outcome === 'APPROVED' || outcome === 'SUCCEEDED' || outcome === 'ANSWERED') return 'approved';
  if (outcome === 'REJECTED' || outcome === 'FAILED' || outcome === 'TIMED_OUT') return 'rejected';
  return 'unknown';
}

/** 状态小圆点。 */
export function cardDotClass(tone: CardTone): string {
  switch (tone) {
    case 'approved':
      return 'bg-lx-success';
    case 'rejected':
      return 'bg-lx-danger';
    case 'pending':
      // 与 subItemStatusDotClass 的 running/suspended 同一套语义：等待决策 = 琥珀脉冲。
      // 曾经这里用 bg-lx-surface，同屏出现两种「进行中」色点，用户读不出哪个还在等。
      return 'bg-lx-warning lx-live-dot';
    default:
      return 'bg-lx-surface-active';
  }
}

/**
 * 状态徽标 / 已决横幅（胶囊或整行提示）的背景+文字+边框。
 *
 * <p>light 必须用 `*-50 / *-700 / *-200` 组合：浅底深字在白底卡片上对比度达标；
 * dark 用 `*-950/30 / *-400`。禁止再写 `bg-*-500/10 text-*-500`（白底对比度不达标）。</p>
 */
export function cardToneClass(tone: CardTone, isDark?: boolean): string {
  const map: Record<CardTone, { light: string; dark: string }> = {
    approved: {
      light: 'bg-lx-success-soft text-lx-success border-lx-success-soft/60',
      dark: 'bg-lx-success/30 text-lx-success border-lx-success/40'
    },
    rejected: {
      light: 'bg-lx-danger-soft text-lx-danger border-lx-danger-soft/60',
      dark: 'bg-lx-danger/30 text-lx-danger border-lx-danger/40'
    },
    pending: {
      light: 'bg-lx-surface-sunken text-lx-primary-soft border-lx-border/80',
      dark: 'bg-lx-surface-hover text-lx-secondary border-lx-border-subtle'
    },
    unknown: {
      light: 'bg-lx-canvas-subtle text-lx-tertiary border-lx-border',
      dark: 'bg-lx-surface-elevated/40 text-lx-muted border-lx-border-strong/60'
    }
  };
  return `border ${isDark ? map[tone].dark : map[tone].light}`;
}

/** 错误提示文案色（统一，light 用 600 保证对比度）。 */
export const CARD_ERROR_TEXT_CLASS = 'text-lx-danger dark:text-lx-danger';

/** 卡片类型图标（单 path 的 stroke 图标），供已决摘要行等轻量场景使用。 */
const CARD_KIND_ICON_PATH: Record<string, string> = {
  PLAN: 'M9 12h6m-6 4h6m2 5H7a2 2 0 01-2-2V5a2 2 0 012-2h5.586a1 1 0 01.707.293l5.414 5.414a1 1 0 01.293.707V19a2 2 0 01-2 2z',
  CHOICE: 'M8.228 9c.549-1.165 2.03-2 3.772-2 2.21 0 4 1.343 4 3 0 1.4-1.278 2.575-3.006 2.907-.542.104-.994.54-.994 1.093m0 3h.01M21 12a9 9 0 11-18 0 9 9 0 0118 0z',
  COMMAND: 'M8 9l3 3-3 3m5 0h3M5 5h14a2 2 0 012 2v10a2 2 0 01-2 2H5a2 2 0 01-2-2V7a2 2 0 012-2z',
  FILE_WRITE: 'M11 5H6a2 2 0 00-2 2v11a2 2 0 002 2h11a2 2 0 002-2v-5m-1.414-9.414a2 2 0 112.828 2.828L11.828 15H9v-2.828l8.586-8.586z',
  UNAVAILABLE: 'M12 8v4m0 4h.01M21 12a9 9 0 11-18 0 9 9 0 0118 0z'
};

/** 取卡片类型图标的 path d；未知类型回落到 UNAVAILABLE 图标。 */
export function cardKindIconPath(kind: string): string {
  return CARD_KIND_ICON_PATH[kind] ?? CARD_KIND_ICON_PATH.UNAVAILABLE;
}

/** 卡片容器统一样式（消除 p-6 / p-3.5 / px-5 与任意阴影值漂移）。 */
export const CARD_SHELL_CLASS = 'w-full rounded-2xl border my-2.5 shadow-xs transition-colors';

/**
 * 「浮起卡面」外壳：light 纯白 / dark 纯黑，**无描边**，只靠阴影分层。
 *
 * <p>审批卡专用（{@link CARD_SHELL_CLASS} 仍带描边，供计划 / 提问卡使用）：
 * 命令本体要当唯一视觉中心，卡面自己不能再用边框和底色抢注意力。
 * `bg-lx-canvas` 一个令牌即可同时满足 light 纯白（#ffffff）与 dark 纯黑（#000000）。</p>
 */
export const CARD_SURFACE_SHELL_CLASS = 'w-full rounded-2xl my-2.5 bg-lx-canvas shadow-lx-2 transition-colors';

/** 卡片内边距（统一 4/8 基数）。 */
export const CARD_BODY_CLASS = 'p-4 space-y-3';
