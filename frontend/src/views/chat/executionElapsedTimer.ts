import {computed, onBeforeUnmount, ref, watch, type Ref} from 'vue';
import type {ChatTurn} from '../../types/chat';
import {parseTimestamp} from '../../utils/time';
import {isActiveTurnStatus} from '../../utils/turnStatus';

const DRAFT_SESSION_KEY = '__draft__';

/**
 * 格式化实时执行累计耗时：
 * - 1 小时内：`MM:SS`（如 `04:18`）
 * - 满 1 小时：`H:MM:SS`（如 `1:04:18`）
 * 负数或非有限值统一归零为 `00:00`。
 */
export function formatExecutionElapsed(elapsedMs: number): string {
  const safeMs = Number.isFinite(elapsedMs) && elapsedMs > 0 ? elapsedMs : 0;
  const totalSeconds = Math.floor(safeMs / 1000);
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  const pad2 = (value: number): string => String(value).padStart(2, '0');
  if (hours > 0) {
    return `${hours}:${pad2(minutes)}:${pad2(seconds)}`;
  }
  return `${pad2(minutes)}:${pad2(seconds)}`;
}

/**
 * 从会话轮次表中解析当前进行中主轮次的权威开始时间（毫秒时间戳）。
 *
 * <p>忽略子 Agent 委派轮（`parentTurnId != null`）；多个进行中主轮并存时取最近开始的一条。
 * 找不到或 `startedAt` 缺失时返回 null，交由调用方回落本地起始时间。</p>
 */
export function resolveActiveExecutionStartMs(
  turns: Record<string, ChatTurn> | null | undefined,
): number | null {
  if (!turns) return null;
  let latestStartMs: number | null = null;
  for (const turn of Object.values(turns)) {
    if (!turn || turn.parentTurnId) continue;
    if (!isActiveTurnStatus(String(turn.status))) continue;
    const startMs = parseTimestamp(turn.startedAt);
    if (startMs === null) continue;
    if (latestStartMs === null || startMs > latestStartMs) {
      latestStartMs = startMs;
    }
  }
  return latestStartMs;
}

export interface ExecutionElapsedTimerOptions {
  /** 当前会话是否正在执行（含受理在途、运行中、挂起等待）。 */
  isRunning: Ref<boolean>;
  /** 当前激活会话 ID；草稿态为 null/undefined。 */
  sessionId: Ref<string | number | null | undefined>;
  /** 当前激活会话的轮次摘要表，用于切回会话或刷新页面时恢复真实累计时间。 */
  turns: Ref<Record<string, ChatTurn> | null | undefined>;
}

/**
 * 顶部会话栏实时执行计时器：仅在当前会话执行中返回格式化文本，结束后返回 null 自动隐藏。
 */
export function useExecutionElapsedTimer(options: ExecutionElapsedTimerOptions): {
  elapsedText: Ref<string | null>;
} {
  const fallbackStarts = new Map<string, number>();
  const activeStartMs = ref<number | null>(null);
  const nowMs = ref(Date.now());
  let tickTimer: ReturnType<typeof setInterval> | null = null;

  const stopTicking = (): void => {
    if (tickTimer !== null) {
      clearInterval(tickTimer);
      tickTimer = null;
    }
  };

  const startTicking = (): void => {
    if (tickTimer !== null) return;
    tickTimer = setInterval(() => {
      nowMs.value = Date.now();
    }, 1000);
  };

  const toKey = (id: string | number | null | undefined): string =>
    id == null || String(id).trim() === '' ? DRAFT_SESSION_KEY : String(id);

  watch(
    [options.isRunning, options.sessionId, options.turns],
    ([running, rawSessionId, turns], prev) => {
      const key = toKey(rawSessionId);
      const prevRunning = prev?.[0] ?? false;
      const prevKey = prev ? toKey(prev[1]) : null;

      if (!running) {
        fallbackStarts.delete(key);
        activeStartMs.value = null;
        stopTicking();
        return;
      }

      const now = Date.now();
      nowMs.value = now;

      // 草稿会话在执行中晋升为正式会话 ID 时，继承本次执行的本地起始时间
      if (prevRunning && prevKey === DRAFT_SESSION_KEY && key !== DRAFT_SESSION_KEY) {
        const draftStart = fallbackStarts.get(DRAFT_SESSION_KEY);
        if (draftStart !== undefined && !fallbackStarts.has(key)) {
          fallbackStarts.set(key, draftStart);
        }
        fallbackStarts.delete(DRAFT_SESSION_KEY);
      }

      const authoritativeStart = resolveActiveExecutionStartMs(turns);
      if (authoritativeStart !== null) {
        fallbackStarts.set(key, authoritativeStart);
        activeStartMs.value = authoritativeStart;
      } else {
        const existing = fallbackStarts.get(key);
        if (existing !== undefined) {
          activeStartMs.value = existing;
        } else {
          fallbackStarts.set(key, now);
          activeStartMs.value = now;
        }
      }

      startTicking();
    },
    { immediate: true },
  );

  onBeforeUnmount(() => {
    stopTicking();
    fallbackStarts.clear();
  });

  const elapsedText = computed<string | null>(() => {
    if (!options.isRunning.value || activeStartMs.value === null) return null;
    return formatExecutionElapsed(nowMs.value - activeStartMs.value);
  });

  return { elapsedText };
}
