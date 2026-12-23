import {defineStore} from 'pinia';
import {ref} from 'vue';
import {ApplicationEventStream} from '../services/applicationEventStream';
import {SessionAPI} from '../services/session';
import type {SessionVO} from '../types/chat';
import type {ScheduledTaskChangedEvent, ScheduledTaskNotificationEvent} from '../types/scheduledTask';
import type {TokenUsageAlertEvent} from '../types/tokenUsage';
import {isOk} from '../utils/api';

export function mergeSessionState(states: Map<string, SessionVO>, session: SessionVO): void {
  const id = String(session.id);
  const previous = states.get(id);
  if (previous && BigInt(previous.version) >= BigInt(session.version)) return;

  states.set(id, session);
}

/** 只缓存权威元数据，消息仍由会话流维护。 */
export const useApplicationSessionStore = defineStore('applicationSessions', () => {
  const states = ref(new Map<string, SessionVO>());
  const error = ref('');
  let generation = 0;
  let active = false;
  const deleted = new Set<string>();
  const scheduledTaskListeners = new Set<(event: ScheduledTaskNotificationEvent) => void>();
  const scheduledTaskChangedListeners = new Set<(event: ScheduledTaskChangedEvent) => void>();
  const tokenUsageAlertListeners = new Set<(event: TokenUsageAlertEvent) => void>();
  const stream = new ApplicationEventStream(event => {
    if (event.event === 'APPLICATION_READY') void synchronize();
    if (event.event === 'SESSION_STATE' && event.data) accept(event.data as SessionVO);
    if (event.event === 'SCHEDULED_TASK' && event.data) {
      const payload = event.data as ScheduledTaskNotificationEvent;
      for (const listener of scheduledTaskListeners) listener(payload);
    }
    if (event.event === 'SCHEDULED_TASK_CHANGED' && event.data) {
      const payload = event.data as ScheduledTaskChangedEvent;
      for (const listener of scheduledTaskChangedListeners) listener(payload);
    }
    if (event.event === 'TOKEN_USAGE_ALERT' && event.data) {
      const payload = event.data as TokenUsageAlertEvent;
      for (const listener of tokenUsageAlertListeners) listener(payload);
    }
  });

  function onScheduledTaskEvent(listener: (event: ScheduledTaskNotificationEvent) => void): () => void {
    scheduledTaskListeners.add(listener);
    return () => scheduledTaskListeners.delete(listener);
  }

  /** 任务定义变更订阅：已打开的任务面板据此重新取列表，不依赖用户关掉再开。 */
  function onScheduledTaskChanged(listener: (event: ScheduledTaskChangedEvent) => void): () => void {
    scheduledTaskChangedListeners.add(listener);
    return () => scheduledTaskChangedListeners.delete(listener);
  }

  /** 单日 Token 用量越线提醒订阅。 */
  function onTokenUsageAlert(listener: (event: TokenUsageAlertEvent) => void): () => void {
    tokenUsageAlertListeners.add(listener);
    return () => tokenUsageAlertListeners.delete(listener);
  }

  function accept(session: SessionVO): void {
    if (deleted.has(String(session.id))) return;

    mergeSessionState(states.value, session);
  }

  function forget(id: string): void {
    deleted.add(id);
    states.value.delete(id);
  }

  async function synchronize(): Promise<void> {
    const current = ++generation;
    error.value = '';

    try {
      const result = await SessionAPI.applicationStates();
      if (!active || current !== generation) return;
      if (!isOk(result.code) || !result.data) throw new Error(result.errMsg || '同步会话状态失败');

      result.data.forEach(accept);
    } catch (cause) {
      if (!active || current !== generation) return;

      error.value = '会话状态同步失败';
      console.warn('同步会话状态失败:', cause);
      // 同步失败必须重新走就绪握手，不能把缺失的状态当成同步成功。
      stream.reconnect();
    }
  }

  function start(): void {
    active = true;
    stream.start();
  }

  function close(): void {
    active = false;
    generation++;
    stream.close();
  }

  return { states, error, accept, forget, onScheduledTaskEvent, onScheduledTaskChanged, onTokenUsageAlert, start, close };
});
