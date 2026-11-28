/**
 * 定时任务的展示文案与格式化。
 *
 * 收敛原因：这些映射原先写在 651 行的弹窗组件里，拆分后列表、详情、通知卡三处都要用，
 * 复制一份必然分叉。词表本身是「后端枚举 → i18n key」的纯映射，与组件生命周期无关。
 */
import { t } from '../i18n';
import { parseTimestamp } from './time';
import type { SessionVO } from '../types/chat';
import type { ScheduledTaskPermissionMode, ScheduledTaskRunStatus, ScheduledTaskScheduleType, ScheduledTaskStatus, ScheduledTaskVO } from '../types/scheduledTask';

/** 调度生命周期文案；值域即后端 `ScheduledTaskStatus`（不含执行态）。 */
export function statusLabel(status: ScheduledTaskStatus): string {
  switch (status) {
    case 'ACTIVE':
      return t('chat.scheduledTasks.status.active');
    case 'PAUSED':
      return t('chat.scheduledTasks.status.paused');
    case 'COMPLETED':
      return t('chat.scheduledTasks.status.completed');
    default:
      return status;
  }
}

/** 展示用状态：运行中优先，其余按调度生命周期。 */
export function displayStatusLabel(task: ScheduledTaskVO): string {
  return task.running ? t('chat.scheduledTasks.status.running') : statusLabel(task.status);
}

/** 任务上次运行结果；从未运行是 null。 */
export function taskRunStatusLabel(status: ScheduledTaskRunStatus | null | undefined): string {
  switch (status) {
    case 'SUCCEEDED':
      return t('chat.scheduledTasks.taskRunStatus.succeeded');
    case 'FAILED':
      return t('chat.scheduledTasks.taskRunStatus.failed');
    case 'CANCELLED':
      return t('chat.scheduledTasks.taskRunStatus.cancelled');
    default:
      return t('chat.scheduledTasks.taskRunStatus.none');
  }
}

/**
 * 审计会话的状态组合：后端 `SessionVO` 已给出「当前运行态」与「最近终结结果」两列，
 * 优先显示结果（用户更关心跑成没跑成），回落到运行态。
 * 这套词表（COMPLETED / IDLE / SUSPENDED…）与任务侧的 SUCCEEDED 不是同一套，不能复用上面的映射。
 */
export function sessionStatusLabel(session: SessionVO): string {
  switch (session.lastOutcome) {
    case 'COMPLETED':
      return t('chat.scheduledTasks.sessionStatus.completed');
    case 'FAILED':
      return t('chat.scheduledTasks.sessionStatus.failed');
    case 'CANCELLED':
      return t('chat.scheduledTasks.sessionStatus.cancelled');
    default:
      break;
  }
  switch (session.runStatus) {
    case 'RUNNING':
      return t('chat.scheduledTasks.sessionStatus.running');
    case 'SUSPENDED':
      return t('chat.scheduledTasks.sessionStatus.suspended');
    default:
      return t('chat.scheduledTasks.sessionStatus.idle');
  }
}

/** 间隔展示：整分钟按分钟，其余按秒 —— 90 秒不能被显示成「2m」。 */
export function formatInterval(intervalMs: number): string {
  const seconds = Math.round(intervalMs / 1000);
  if (seconds >= 60 && seconds % 60 === 0) {
    return `${seconds / 60}${t('chat.scheduledTasks.units.minute')}`;
  }
  return `${seconds}${t('chat.scheduledTasks.units.second')}`;
}

/**
 * 调度展示：固定间隔走间隔文案，cron 直接展示表达式原文。
 *
 * 不把 cron 翻译成「每天 9 点」这类自然语言：翻译一旦出错，用户看到的节奏与实际触发不一致，
 * 比看到一段陌生表达式更糟。要改就改表达式，别改解读。
 */
export function formatSchedule(task: {
  scheduleType?: ScheduledTaskScheduleType | null;
  intervalMs?: number | null;
  cronExpression?: string | null;
}): string {
  if (task.scheduleType === 'CRON' && task.cronExpression) {
    return t('chat.scheduledTasks.units.cron', { expression: task.cronExpression });
  }
  return formatInterval(task.intervalMs ?? 0);
}

/** 时间展示；解析走全局唯一实现，非法值统一显示破折号而不是「Invalid Date」。 */
export function formatTaskTime(raw?: string | number | null): string {
  const ts = parseTimestamp(raw);
  return ts === null ? '—' : new Date(ts).toLocaleString();
}

/** 权限档位文案。 */
export function permissionLabel(mode: ScheduledTaskPermissionMode): string {
  switch (mode) {
    case 'DELEGATED_APPROVAL':
      return t('chat.scheduledTasks.permissions.delegated');
    case 'FULL_ACCESS':
      return t('chat.scheduledTasks.permissions.fullAccess');
    default:
      return t('chat.scheduledTasks.permissions.readOnly');
  }
}
