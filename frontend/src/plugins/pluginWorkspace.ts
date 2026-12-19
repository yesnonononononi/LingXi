import {resolveBackendOrigin} from '../utils/apiConfig';
import {createLocalId} from '../utils/ids';
import type {Disposable, PluginWorkspaceApi, WorkspaceFileWatchResult} from './types';

/**
 * 插件的工作区写盘与文件监听桥。
 *
 * <p>安全边界全在主进程：写盘仍只允许 `.lingxi/design/*.html`（白名单 + 原子写 + realpath 复核），
 * 监听仍是「按目录 watch + watchId 归属 sender」。这里只做参数透传与订阅回收，
 * 不新增任何能绕开白名单的入口。</p>
 *
 * <p>只装配给受信（内置）插件：写盘与监听扩大的是宿主能力面，不该对用户随意安装的插件一视同仁。</p>
 */
export function buildPluginWorkspaceApi(track?: (fn: Disposable) => Disposable): PluginWorkspaceApi {
  const handlers = new Map<string, () => void>();
  let unsubscribe: Disposable | undefined;
  const baseUrl = (): string => resolveBackendOrigin();

  return {
    async writeDesignDocument(request) {
      const api = window.electronAPI;
      if (!api?.writeDesignDocument) throw new Error('设计原型保存需要桌面客户端');
      const result = await api.writeDesignDocument({
        sessionId: String(request.sessionId),
        baseUrl: baseUrl(),
        path: request.path,
        content: request.content,
      });
      if (!result.ok) throw new Error(result.error);
      return result.data;
    },

    async watchFile(request, onChange): Promise<WorkspaceFileWatchResult> {
      const api = window.electronAPI;
      const readFile = api?.previewFile;
      if (!readFile) throw new Error('监听工作区文件需要桌面客户端');
      const watchKey = createLocalId('plugin-watch');
      const sessionId = String(request.sessionId);
      let watchId = '';
      let disposed = false;

      const ensureSubscribed = (): void => {
        if (unsubscribe || !api.onFileChanged) return;
        unsubscribe = api.onFileChanged(change => {
          handlers.get(change.watchId)?.();
        });
      };

      const releaseWhenIdle = (): void => {
        if (handlers.size > 0 || !unsubscribe) return;
        unsubscribe();
        unsubscribe = undefined;
      };

      const resync = (): void => {
        read()
          .then(content => {
            if (!disposed) onChange(content);
          })
          .catch(() => {
            // 读失败（文件被删或目录被换）不抛给监听回调：下一次变更或显式保存会重新对齐
          });
      };

      // 首读返回的 watchId 就是订阅号；`previewFile` 按 watchKey 去重，重复读不会多开 watcher
      const read = async (): Promise<string> => {
        const result = await readFile({sessionId, path: request.path, baseUrl: baseUrl(), watchKey});
        if (!result.ok) throw new Error(result.error);
        const data = result.data;
        // 插件工作区读的是文本；图片走预览面板，不在这条契约里，明确报错而不是把字节塞进字符串。
        if (data.kind === 'image') throw new Error('图片文件不能按文本读取');
        if (data.truncated) throw new Error('文件过大，无法完整加载');
        if (data.watchId && data.watchId !== watchId) {
          handlers.delete(watchId);
          watchId = data.watchId;
          handlers.set(watchId, resync);
          ensureSubscribed();
        }
        return data.content;
      };

      const content = await read();
      const rawDispose: Disposable = () => {
        if (disposed) return;
        disposed = true;
        handlers.delete(watchId);
        if (watchId) {
          void api.unwatchFile?.(watchId)?.catch(err => {
            console.error(`[pluginWorkspace] 取消文件监听失败: watchId=${watchId}`, err);
          });
        }
        watchId = '';
        releaseWhenIdle();
      };
      const dispose = track ? track(rawDispose) : rawDispose;
      return {
        content,
        path: request.path,
        dispose,
      };
    },
  };
}
