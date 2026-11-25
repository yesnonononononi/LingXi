/**
 * 插件悬浮窗口容器页引导脚本。
 *
 * <p>读取 URL 参数 `?plugin=<id>&window=<winId>&entry=<rel>`，
 * 通过 `lx-plugin://` 动态导入插件窗口入口并调用其导出的 `activateWindow(ctx)`。
 * 若入口未导出 `activateWindow`，直接抛错并保持空白，不做静默降级。</p>
 */

interface PluginWindowStorage {
  get<T>(key: string, fallback: T): T;
  set(key: string, value: unknown): void;
  remove(key: string): void;
}

interface PluginWindowBootstrapContext {
  readonly pluginId: string;
  readonly windowId: string;
  readonly rootElement: HTMLElement;
  readonly window: unknown;
  readonly storage: PluginWindowStorage;
  readonly system: {
    prefersReducedMotion: () => Promise<boolean>;
  };
  readonly styles: {
    add: (css: string, key?: string) => () => void;
  };
}

function buildScopedStorage(pluginId: string): PluginWindowStorage {
  const prefix = `lx_plugin_data:${pluginId}:`;
  return {
    get<T>(key: string, fallback: T): T {
      try {
        const raw = localStorage.getItem(`${prefix}${key}`);
        return raw === null ? fallback : (JSON.parse(raw) as T);
      } catch {
        return fallback;
      }
    },
    set(key: string, value: unknown): void {
      try {
        localStorage.setItem(`${prefix}${key}`, JSON.stringify(value));
      } catch {
        // 忽略存储配额异常
      }
    },
    remove(key: string): void {
      try {
        localStorage.removeItem(`${prefix}${key}`);
      } catch {
        // 忽略存储异常
      }
    },
  };
}

function buildWindowStyles(pluginId: string) {
  return {
    add(css: string, key = 'default'): () => void {
      const id = `lx-plugin-win-style:${pluginId}:${key}`;
      const prev = document.getElementById(id);
      if (prev) prev.remove();
      const el = document.createElement('style');
      el.id = id;
      el.textContent = css;
      document.head.appendChild(el);
      return () => {
        el.remove();
      };
    },
  };
}

async function bootstrapPluginWindow(): Promise<void> {
  const params = new URLSearchParams(window.location.search);
  const pluginId = (params.get('plugin') ?? '').trim();
  const windowId = (params.get('window') ?? '').trim();
  const entry = (params.get('entry') ?? 'dist/window.js').trim().replace(/^\.?\//, '');

  if (!pluginId || !windowId) {
    throw new Error('插件窗口缺少必要的查询参数：plugin 与 window');
  }

  const windowApi = (window as unknown as { pluginWindowAPI?: { prefersReducedMotion?: () => Promise<boolean> } })
    .pluginWindowAPI;
  if (!windowApi) {
    throw new Error('缺少 window.pluginWindowAPI 预加载桥');
  }

  const rootElement = document.getElementById('app');
  if (!rootElement) {
    throw new Error('插件窗口容器缺少 #app 挂载节点');
  }

  const entryUrl = `lx-plugin://${pluginId}/${entry}`;
  const cssCandidate = entry.replace(/\.m?js$/i, '.css');
  if (cssCandidate !== entry) {
    const link = document.createElement('link');
    link.rel = 'stylesheet';
    link.href = `lx-plugin://${pluginId}/${cssCandidate}`;
    document.head.appendChild(link);
  }

  const mod = (await import(/* @vite-ignore */ entryUrl)) as {
    activateWindow?: (ctx: PluginWindowBootstrapContext) => unknown;
    default?: { activateWindow?: (ctx: PluginWindowBootstrapContext) => unknown };
  };
  const activateWindow = mod.activateWindow ?? mod.default?.activateWindow;
  if (typeof activateWindow !== 'function') {
    throw new Error(`插件 ${pluginId} 的窗口入口 ${entry} 未导出 activateWindow(ctx)`);
  }

  const cleanup = await activateWindow({
    pluginId,
    windowId,
    rootElement,
    window: windowApi,
    storage: buildScopedStorage(pluginId),
    system: {
      prefersReducedMotion: () => windowApi.prefersReducedMotion?.() ?? Promise.resolve(false),
    },
    styles: buildWindowStyles(pluginId),
  });

  if (typeof cleanup === 'function') {
    window.addEventListener('beforeunload', () => {
      try {
        cleanup();
      } catch {
        // 卸载阶段忽略插件清理异常
      }
    });
  }
}

void bootstrapPluginWindow().catch((err) => {
  console.error('[plugin-window] 窗口初始化失败:', err);
});
