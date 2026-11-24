/**
 * 终端插件对宿主契约的最小声明。
 *
 * <p>插件无法 import 宿主源码，所以这里按实际用到的字段抄一遍：字段名与
 * `frontend/src/plugins/types.ts` 对齐，宿主加字段不影响这里，删字段会在运行期暴露。</p>
 */
export type Disposable = () => void;

/** 宿主推来的运行时事件（与 `PluginRuntimeExitInfo` 一致）。 */
export interface RuntimeExitInfo {
  readonly code: number;
  readonly starting: boolean;
  readonly stderrTail: readonly string[];
}

export interface PluginRuntimeApi {
  readonly start: () => Promise<{readonly status: string; readonly pid: number | null}>;
  readonly stop: () => Promise<void>;
  readonly request: <T = unknown>(method: string, params?: unknown) => Promise<T>;
  readonly on: (event: string, listener: (payload: unknown) => void) => Disposable;
  readonly onExit: (listener: (info: RuntimeExitInfo) => void) => Disposable;
}

export interface PluginStorage {
  get: <T>(key: string, fallback: T) => T;
  set: (key: string, value: unknown) => void;
}

/** 预览面板标签（宿主 `UnifiedPreviewTab` 里用得到的字段）。 */
export interface PluginTabView {
  readonly key: string;
  readonly kind: string;
  readonly pluginId?: string;
  readonly title?: string;
  readonly data?: unknown;
}

export interface PreviewPanelOverlayOwner {
  readonly isDark: boolean;
  readonly sessionId: string | number | null;
  readonly activeTabKey: string;
  readonly tabs: readonly PluginTabView[];
}

export interface TerminalShellInfo {
  readonly kind: string;
  readonly label: string;
  readonly path: string;
  readonly available: boolean;
}

export interface SpawnResult {
  readonly sessionId: string;
  readonly shell: string;
  readonly shellLabel: string;
  readonly shellPath: string;
  readonly pid: number;
}

export interface PluginCtx {
  readonly pluginId: string;
  readonly storage: PluginStorage;
  readonly runtime: PluginRuntimeApi;
  readonly styles: {
    readonly add: (css: string, options?: {readonly key?: string}) => Disposable;
  };
  readonly slots: {
    readonly contribute: (
      name: 'preview.panel.overlay',
      item: {readonly key: string; readonly priority?: number; readonly component: unknown},
    ) => Disposable;
  };
  readonly commands: {
    readonly register: (cmd: {
      readonly key: string;
      readonly name: string;
      readonly desc: string;
      readonly run: () => void;
    }) => Disposable;
  };
  readonly previewTabs: {
    readonly open: (spec: {
      readonly id: string;
      readonly title: string;
      readonly iconPath?: string;
      readonly data?: unknown;
    }) => string;
    readonly close: (id: string) => void;
    readonly closeAll: () => void;
  };
  readonly registerSettingsTab: (tab: {
    readonly id: string;
    readonly title: string;
    readonly iconPath?: string;
    readonly order?: number;
    readonly component: unknown;
  }) => Disposable;
}
