import type {Disposable, PluginRuntimeApi, PluginRuntimeExitInfo, PluginRuntimeSnapshot,} from './types';
import type {PluginRuntimeEvent} from '../utils/platform';

/**
 * 插件 node 运行时的渲染层桥。
 *
 * <p>进程在主进程起（utilityProcess，跑在用户账号下），这里只做三件事：转发调用、
 * 按插件 id 分发事件、回收订阅。目录解析、体检、`native` 权限判定一律留在主进程 ——
 * 渲染层的入参不参与「能不能起进程」的判断。</p>
 *
 * <p>为什么模块级只留一条 IPC 订阅：主进程只有一条 `plugins:runtime-event` 广播通道，
 * 每个插件各订阅一次会让同一事件被投递 N 遍；这里按 pluginId 扇出，没有订阅者时退订。</p>
 */

export interface PluginRuntimeBridge extends PluginRuntimeApi {
  /** 停进程 + 退订：由宿主在插件停用时调用，插件拿不到。 */
  readonly dispose: () => void;
}

type RuntimeEventCallback = (event: PluginRuntimeEvent) => void;

const subscribers = new Map<string, Set<RuntimeEventCallback>>();
let runtimeUnsubscribe: Disposable | undefined;
let pageUnloadHooked = false;

function resolveApi() {
  if (typeof window === 'undefined') return undefined;
  return window.electronAPI?.plugins;
}

/** 页面卸载（重载/关窗）不会销毁 webContents，主进程收不到任何信号，只能由渲染层开口。 */
function ensurePageUnloadHook(): void {
  if (pageUnloadHooked || typeof window === 'undefined') return;
  pageUnloadHooked = true;
  window.addEventListener('pagehide', () => {
    if (subscribers.size === 0) return;
    void resolveApi()?.runtimeStopAll?.().catch(err => {
      console.error('[pluginRuntime] 页面卸载停止全部运行时失败:', err);
    });
  });
}

function ensureSubscribed(): void {
  if (runtimeUnsubscribe) return;
  const api = resolveApi();
  if (!api?.onRuntimeEvent) return;
  runtimeUnsubscribe = api.onRuntimeEvent(event => {
    const callbacks = subscribers.get(event?.pluginId);
    if (!callbacks) return;
    for (const callback of [...callbacks]) {
      try {
        callback(event);
      } catch (err) {
        console.error(`[pluginRuntime] 插件 ${event?.pluginId ?? 'unknown'} 运行时事件监听异常:`, err);
      }
    }
  });
}

function releaseWhenIdle(): void {
  if (subscribers.size > 0 || !runtimeUnsubscribe) return;
  runtimeUnsubscribe();
  runtimeUnsubscribe = undefined;
}

/**
 * 建一个插件的运行时桥。
 *
 * <p>订阅挂在插件名下、`dispose` 一起收掉：插件停用后残留的回调会往已卸载的组件里写状态。</p>
 */
export function buildPluginRuntimeApi(pluginId: string): PluginRuntimeBridge {
  let disposed = false;
  const listeners = new Set<RuntimeEventCallback>();

  const subscribe = (callback: RuntimeEventCallback): Disposable => {
    if (disposed) return () => {};
    let bucket = subscribers.get(pluginId);
    if (!bucket) {
      bucket = new Set();
      subscribers.set(pluginId, bucket);
    }
    bucket.add(callback);
    listeners.add(callback);
    ensurePageUnloadHook();
    ensureSubscribed();
    return () => {
      bucket?.delete(callback);
      listeners.delete(callback);
      if (bucket && bucket.size === 0) subscribers.delete(pluginId);
      releaseWhenIdle();
    };
  };

  const requireApi = () => {
    const api = resolveApi();
    if (!api?.runtimeStart) throw new Error('插件 node 运行时需要桌面客户端');
    return api;
  };

  return {
    async start() {
      const reply = await requireApi().runtimeStart(pluginId);
      if (!reply.ok) throw new Error(reply.error ?? '插件运行时启动失败');
      const started = reply.result;
      return {status: started?.status ?? 'running', pid: started?.pid ?? null};
    },

    async stop() {
      const api = resolveApi();
      if (!api?.runtimeStop) return;
      const reply = await api.runtimeStop(pluginId);
      if (!reply.ok) throw new Error(reply.error ?? '插件运行时停止失败');
    },

    async request<T = unknown>(method: string, params?: unknown): Promise<T> {
      const result = await requireApi().runtimeCall({pluginId, method, params});
      if (!result.ok) throw new Error(result.error ?? `插件运行时调用失败：${method}`);
      return result.result as T;
    },

    on(event: string, listener: (payload: unknown) => void): Disposable {
      return subscribe(incoming => {
        if (incoming.kind === 'event' && incoming.event === event) listener(incoming.payload);
      });
    },

    onExit(listener: (info: PluginRuntimeExitInfo) => void): Disposable {
      return subscribe(incoming => {
        if (incoming.kind !== 'exit') return;
        listener({
          code: typeof incoming.code === 'number' ? incoming.code : -1,
          starting: incoming.starting === true,
          stderrTail: incoming.stderrTail ?? [],
        });
      });
    },

    async status(): Promise<PluginRuntimeSnapshot> {
      const reply = await requireApi().runtimeStatus(pluginId);
      const detail = reply.result;
      if (!reply.ok || !detail) throw new Error(reply.error ?? '读取插件运行时状态失败');
      return {
        status: detail.status,
        pid: detail.pid,
        exitCode: detail.exit ? detail.exit.code : null,
        diagnostics: detail.diagnostics,
      };
    },

    dispose() {
      if (disposed) return;
      disposed = true;
      const bucket = subscribers.get(pluginId);
      for (const listener of listeners) bucket?.delete(listener);
      listeners.clear();
      if (bucket && bucket.size === 0) subscribers.delete(pluginId);
      releaseWhenIdle();
      // 停进程是异步的，但插件停用流程不能等它：宿主会自己结算在飞请求
      void resolveApi()?.runtimeStop?.(pluginId)?.catch(err => {
        console.error(`[pluginRuntime] 插件 ${pluginId} 停用时停止运行时失败:`, err);
      });
    },
  };
}

/** 单测用：清空模块级订阅（真实环境靠插件停用的 dispose）。 */
export function resetPluginRuntimeForTest(): void {
  subscribers.clear();
  runtimeUnsubscribe?.();
  runtimeUnsubscribe = undefined;
  pageUnloadHooked = false;
}
