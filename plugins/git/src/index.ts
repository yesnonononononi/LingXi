/**
 * 版本控制内置插件入口：在设置页「插件扩展」分组下注册「版本控制」Tab。
 */
import type {PluginBackendApi} from './api';
import {createGitSettingsComponent, type PluginLifecycle} from './GitRuntimeCard';

interface SettingsTabContribution {
  readonly id: string;
  readonly title: string;
  readonly component: unknown;
  readonly iconPath?: string;
  readonly order?: number;
}

interface PluginContext {
  readonly api?: PluginBackendApi;
  registerSettingsTab(tab: SettingsTabContribution): () => void;
}

/** 24x24 描边风格分支图标路径。 */
const TAB_ICON_PATH = 'M6 3v12M21 6a3 3 0 1 1-6 0a3 3 0 0 1 6 0ZM9 18a3 3 0 1 1-6 0a3 3 0 0 1 6 0ZM18 9a9 9 0 0 1-9 9';

export function activate(ctx: PluginContext): () => void {
  let disposed = false;
  const listeners = new Set<() => void>();

  const lifecycle: PluginLifecycle = {
    isDisposed: () => disposed,
    onDispose: (cleanup: () => void) => {
      if (disposed) {
        cleanup();
        return () => {};
      }
      listeners.add(cleanup);
      return () => {
        listeners.delete(cleanup);
      };
    },
  };

  const disposeTab = ctx.registerSettingsTab({
    id: 'version-control',
    title: '版本控制',
    iconPath: TAB_ICON_PATH,
    order: 200,
    component: createGitSettingsComponent(ctx.api, lifecycle),
  });

  return () => {
    if (disposed) return;
    disposed = true;
    for (const listener of [...listeners]) {
      listener();
    }
    listeners.clear();
    disposeTab();
  };
}

export default activate;
