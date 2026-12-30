/**
 * 3D 模型插件对宿主契约的最小声明。
 *
 * <p>插件不能直接 import 宿主源码，这里按实际使用字段对齐 `frontend/src/plugins/types.ts`。</p>
 */
export type Disposable = () => void;

export interface WorkspaceBinaryFileResult {
  readonly path: string;
  readonly name: string;
  readonly size: number;
  readonly bytes: Uint8Array;
}

export interface PluginWorkspaceApi {
  readonly readBinaryFile: (request: {
    readonly sessionId?: string | number | null;
    readonly path: string;
  }) => Promise<WorkspaceBinaryFileResult>;
}

export interface PluginStorage {
  get: <T>(key: string, fallback: T) => T;
  set: (key: string, value: unknown) => void;
}

export interface PluginTabView {
  readonly key: string;
  readonly kind: string;
  readonly targetId: string;
  readonly pluginId?: string;
  readonly title?: string;
  readonly address?: string;
  readonly data?: unknown;
}

export interface PreviewPanelActions {
  readonly activateTab: (key: string) => void;
  readonly closeTab: (tab: PluginTabView) => void;
  readonly createNewTab: () => void;
  readonly sendToChat: (payload: {
    readonly prompt: string;
    readonly files?: File[];
    readonly autoSend?: boolean;
  }) => void;
}

export interface PreviewPanelOverlayOwner {
  readonly isDark: boolean;
  readonly sessionId: string | number | null;
  readonly workspaceDir?: string | null;
  readonly activeTabKey: string;
  readonly tabs: readonly PluginTabView[];
  readonly actions?: PreviewPanelActions;
}

export interface PreviewPanelContentOwner {
  readonly kind: string;
  readonly isDark: boolean;
  readonly sessionId: string | number | null;
  readonly tab?: PluginTabView;
  readonly tabs: readonly PluginTabView[];
  readonly actions?: PreviewPanelActions;
}

export interface PreviewNewTabCardOwner {
  readonly isDark: boolean;
  readonly tabId: string;
}

export interface PluginPreviewTabSpec {
  readonly id: string;
  readonly title: string;
  readonly iconPath?: string;
  readonly data?: unknown;
  readonly replaceKey?: string;
}

export interface ScopedPreviewTabsApi {
  open: (spec: PluginPreviewTabSpec) => string;
  update: (id: string, patch: {readonly title?: string; readonly iconPath?: string; readonly data?: unknown}) => void;
  close: (id: string) => void;
  closeAll: () => void;
}

export interface SlashCommandInput {
  readonly key: string;
  readonly name: string;
  readonly desc: string;
  readonly icon?: readonly string[];
  readonly run: () => void | Promise<void>;
}

export interface PluginCtx {
  readonly pluginId: string;
  readonly storage: PluginStorage;
  readonly workspace?: PluginWorkspaceApi;
  readonly previewTabs: ScopedPreviewTabsApi;
  readonly slots: {
    readonly contribute: (name: string, item: Record<string, unknown>) => Disposable;
  };
  readonly commands: {
    readonly register: (cmd: SlashCommandInput) => Disposable;
  };
}
