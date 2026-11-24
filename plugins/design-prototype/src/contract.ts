/**
 * 插件用到的宿主契约子集（本地声明）。
 *
 * <p>插件目录刻意没有 `node_modules`，所以不能 import 宿主的 `.ts` 类型文件；
 * 这里按 `frontend/src/plugins/types.ts` 的真实形状声明自己消费的那部分，
 * 宿主改契约时由 `tests/designPrototypePlugin.test.ts` 的接线断言兜住。</p>
 */

export interface Disposable {
  (): void;
}

export interface PreviewPanelActions {
  readonly sendToChat: (payload: {prompt: string; files?: File[]; autoSend?: boolean}) => void;
}

export interface PreviewPanelOwner {
  readonly isDark?: boolean;
  readonly sessionId?: string | number | null;
  readonly activeTabKey?: string;
  readonly tab?: {readonly targetId: string; readonly title?: string; readonly data?: unknown} | null;
  readonly ensureSession?: (titleSeed?: string) => Promise<string | number | null | undefined>;
  readonly actions?: PreviewPanelActions;
}

export interface WorkspaceApi {
  readonly writeDesignDocument: (request: {
    readonly sessionId: string | number;
    readonly path: string;
    readonly content: string;
  }) => Promise<{readonly path: string; readonly size: number}>;
  readonly watchFile: (
    request: {readonly sessionId: string | number; readonly path: string},
    onChange: (content: string) => void,
  ) => Promise<{readonly content: string; readonly path: string; readonly dispose: Disposable}>;
}

export interface DesignCanvasRequest {
  readonly requestId: string;
  readonly action: string;
  readonly payload?: Record<string, unknown>;
}

export interface DesignCanvasApi {
  readonly onRequest: (handler: (request: DesignCanvasRequest) => void) => Disposable;
  readonly respond: (response: {
    readonly requestId: string;
    readonly ok: boolean;
    readonly data?: unknown;
    readonly code?: string;
    readonly error?: string;
  }) => void;
}

export interface PluginCtx {
  readonly pluginId: string;
  readonly workspace?: WorkspaceApi;
  readonly designCanvas?: DesignCanvasApi;
  readonly previewTabs: {
    readonly open: (spec: {
      readonly id: string;
      readonly title: string;
      readonly iconPath?: string;
      readonly data?: unknown;
      readonly replaceKey?: string;
    }) => string;
    readonly close: (id: string) => void;
  };
  readonly slots: {
    readonly contribute: (
      name: 'preview.panel.content',
      item: {
        readonly key: string;
        readonly priority?: number;
        readonly select: (owner: PreviewPanelOwner) => unknown;
        readonly component: unknown;
      },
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
  readonly events?: {
    readonly on: (event: 'preview/new-tab', listener: (payload: {readonly type: string; readonly tabId: string}) => boolean) => Disposable;
  };
}
