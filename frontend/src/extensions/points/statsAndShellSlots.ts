import type {Disposable} from '../slots/contract';
import type {SlotRegistry} from '../slots/registry';

/**
 * C2-C 统计面板与任务停靠栏扩展点声明：
 * 覆盖活动热力图、累计用量条、Token 审计面板与任务进度停靠栏整行容器。
 */
declare module '../slots/contract' {
  interface SlotMap {
    /** 活动热力图面板。 */
    'stats.activity.heatmap': {
      readonly kind: 'single';
      readonly owner: {readonly compact: boolean; readonly showSummary: boolean};
    };
    /** 累计用量统计条。 */
    'stats.token.usageBar': {
      readonly kind: 'single';
      readonly owner: {readonly loading: boolean; readonly title: string | undefined};
    };
    /** 用量审计浮动面板。 */
    'chat.tokenAudit.panel': {
      readonly kind: 'single';
      readonly owner: {readonly open: boolean; readonly sessionId: string | number | undefined};
    };
    /** 任务进度停靠栏整行容器。 */
    'taskProgress.dock': {
      readonly kind: 'single';
      readonly owner: {
        readonly isDark: boolean;
        readonly backgroundVisible: boolean;
        readonly checklistVisible: boolean;
      };
    };
  }
}

export const STATS_AND_SHELL_SLOT_NAMES = [
  'stats.activity.heatmap',
  'stats.token.usageBar',
  'chat.tokenAudit.panel',
  'taskProgress.dock',
] as const;

/** 声明统计与任务停靠栏扩展槽位。 */
export function declareStatsAndShellSlots(registry: SlotRegistry): Disposable[] {
  const disposers: Disposable[] = [];
  for (const name of STATS_AND_SHELL_SLOT_NAMES) {
    disposers.push(registry.declareSlot(name, {kind: 'single'} as never));
  }
  return disposers;
}
