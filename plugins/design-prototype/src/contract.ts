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

/** 标签条里的一页（宿主 `UnifiedPreviewTab` 的插件侧子集）。 */
export interface PluginTabView {
  readonly key: string;
  readonly kind: string;
  readonly targetId: string;
  readonly title: string;
  readonly pluginId?: string;
  readonly iconPath?: string;
  readonly data?: unknown;
}

/**
 * 常驻层 owner：内容区只渲染激活标签，切走即卸载；要跨标签保住编辑态的画布挂这里，
 * 自己按 `activeTabKey` 做 `v-show`。
 */
export interface PreviewPanelOverlayOwner {
  readonly isDark: boolean;
  readonly sessionId: string | number | null;
  readonly activeTabKey: string;
  readonly tabs: readonly PluginTabView[];
  readonly actions: PreviewPanelActions;
  readonly ensureSession?: (titleSeed?: string) => Promise<string | number | null | undefined>;
}

/** 空白新标签页 owner：卡片据此拼 `new:<tabId>` 才在原地打开而不是多开一页。 */
export interface PreviewNewTabCardOwner {
  readonly isDark: boolean;
  readonly tabId: string;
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
    /** chain 槽：内容区按 `select` 抢占渲染，返回值作为 `matched` 传给组件。 */
    readonly contribute: {
      (name: 'preview.panel.content', item: {
        readonly key: string;
        readonly priority?: number;
        readonly select: (owner: PreviewPanelOwner) => unknown;
        readonly component: unknown;
      }): Disposable;
      /** list 槽：常驻层与新标签页卡片，宿主按 owner 渲染，不需要 `select`。 */
      (name: 'preview.panel.overlay' | 'preview.newTab.cards', item: {
        readonly key: string;
        readonly priority?: number;
        readonly component: unknown;
      }): Disposable;
    };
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
