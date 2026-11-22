import type {Disposable} from '../slots/contract';

/** 支持的事件分发模式（精简为三态，去除无场景的 serial/parallel）。 */
export type EventDispatchMode = 'emit' | 'bail' | 'waterfall';

/**
 * 扩展事件契约表（空接口，由各业务模块通过 `declare module` 扩充）。
 * 每条声明形如 `{ readonly kind: 'bail'; readonly payload: KeyboardEvent }`。
 */
export interface ExtEvents {}

export type ExtEventName = keyof ExtEvents & string;

export type EventPayload<E extends ExtEventName> =
  ExtEvents[E] extends { readonly payload: infer P } ? P : never;

export type EventKind<E extends ExtEventName> =
  ExtEvents[E] extends { readonly kind: infer K extends EventDispatchMode } ? K : EventDispatchMode;

export type EventResult<E extends ExtEventName> =
  ExtEvents[E] extends { readonly result: infer R } ? R : void;

export type EventListener<E extends ExtEventName> =
  EventKind<E> extends 'emit' ? (payload: EventPayload<E>) => void
  : EventKind<E> extends 'bail' ? (payload: EventPayload<E>) => boolean
  : EventKind<E> extends 'waterfall' ? (payload: EventPayload<E>, next: () => EventResult<E>) => EventResult<E>
  : never;

export type EmitEventName = {
  [K in ExtEventName]: EventKind<K> extends 'emit' ? K : never;
}[ExtEventName];

export type BailEventName = {
  [K in ExtEventName]: EventKind<K> extends 'bail' ? K : never;
}[ExtEventName];

export type WaterfallEventName = {
  [K in ExtEventName]: EventKind<K> extends 'waterfall' ? K : never;
}[ExtEventName];

interface StoredListener {
  readonly fn: (...args: never[]) => unknown;
}

/**
 * 声明事件元数据（目前用于运行时自省与错误提示；类型约束由 `ExtEvents` 静态保证）。
 */
export function defineEvent<E extends ExtEventName>(
  name: E,
  kind: EventKind<E>,
): { readonly name: E; readonly kind: EventKind<E> } {
  return {name, kind};
}

/**
 * 类型化事件总线：按 `emit` / `bail` / `waterfall` 三种模式分发。
 * 观察型（`emit`）异常吞并记日志；改变语义型（`bail` / `waterfall`）异常直接上抛。
 */
export class EventBus {
  private readonly listeners = new Map<string, StoredListener[]>();

  on<E extends ExtEventName>(
    event: E,
    listener: EventListener<E>,
    options?: { readonly prepend?: boolean },
  ): Disposable {
    const list = this.listeners.get(event) ?? [];
    const entry: StoredListener = {fn: listener as (...args: never[]) => unknown};
    if (options?.prepend) {
      list.unshift(entry);
    } else {
      list.push(entry);
    }
    this.listeners.set(event, list);

    let disposed = false;
    return () => {
      if (disposed) return;
      disposed = true;
      const current = this.listeners.get(event);
      if (!current) return;
      const idx = current.indexOf(entry);
      if (idx >= 0) {
        current.splice(idx, 1);
      }
      if (current.length === 0) {
        this.listeners.delete(event);
      }
    };
  }

  /** 观察型分发：依次调用所有监听器，单点异常记日志但不阻断后续。 */
  emit<E extends EmitEventName>(event: E, payload: EventPayload<E>): void {
    const list = this.listeners.get(event);
    if (!list || list.length === 0) return;
    for (const item of [...list]) {
      try {
        (item.fn as (p: EventPayload<E>) => void)(payload);
      } catch (err) {
        console.error(`事件监听异常: event=${event}`, err);
      }
    }
  }

  /**
   * 拦截型分发：监听器返回严格 `boolean`（`true` 即拦截，停止后续调用）；
   * 异常直接上抛，避免策略失败被静默吞掉。
   */
  bail<E extends BailEventName>(event: E, payload: EventPayload<E>): boolean {
    const list = this.listeners.get(event);
    if (!list || list.length === 0) return false;
    for (const item of [...list]) {
      const handled = (item.fn as (p: EventPayload<E>) => boolean)(payload);
      if (handled === true) {
        return true;
      }
    }
    return false;
  }

  /**
   * 洋葱模型包裹分发：监听器需显式调用 `next()` 向下委托，不调用即短路；
   * 异常直接上抛。
   */
  waterfall<E extends WaterfallEventName>(
    event: E,
    payload: EventPayload<E>,
    fallback: () => EventResult<E>,
  ): EventResult<E> {
    const list = this.listeners.get(event);
    if (!list || list.length === 0) {
      return fallback();
    }
    const snapshot = [...list];
    const dispatchAt = (index: number): EventResult<E> => {
      if (index >= snapshot.length) {
        return fallback();
      }
      const item = snapshot[index];
      return (item.fn as (p: EventPayload<E>, next: () => EventResult<E>) => EventResult<E>)(
        payload,
        () => dispatchAt(index + 1),
      );
    };
    return dispatchAt(0);
  }

  /** 返回指定事件当前监听器数量，用于装配诊断。 */
  countListeners(event: string): number {
    return this.listeners.get(event)?.length ?? 0;
  }

  /** 清空全部监听器，仅用于测试隔离。 */
  reset(): void {
    this.listeners.clear();
  }
}

/** 默认全局事件总线实例。 */
export const globalEventBus = new EventBus();
