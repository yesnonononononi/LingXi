import type {Disposable, PluginDesignCanvasApi} from './types';

/**
 * 设计画布 MCP 桥的插件视图。
 *
 * <p>宿主把主进程的 `design-mcp:request` 直接转给插件，应答原样回传：桥本身不解包语义，
 * 「谁该应答」仍靠插件自己的激活判定（多标签并存时只有当前激活的画布回答）。</p>
 *
 * <p>订阅必须经宿主的 `track` 登记：插件停用要能摘掉监听，否则停用的画布还在抢答 Agent 请求。</p>
 */
export function buildPluginDesignCanvasContext(track: (fn: Disposable) => Disposable): PluginDesignCanvasApi {
  const bridge = window.electronAPI?.designMcp;
  return {
    onRequest(handler) {
      if (!bridge?.onRequest) return () => {};
      return track(bridge.onRequest(handler));
    },
    respond(response) {
      bridge?.respond(response);
    },
  };
}
