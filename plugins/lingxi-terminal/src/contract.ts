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
  /** 插件内标签 id（`previewTabs.open` 的那个 `id`）：同一插件多开时靠它区分各页。 */
  readonly targetId: string;
  readonly pluginId?: string;
  readonly title?: string;
  readonly data?: unknown;
}

export interface PreviewPanelActions {
  readonly activateTab: (key: string) => void;
  readonly closeTab: (tab: PluginTabView) => void;
  readonly createNewTab: () => void;
  readonly sendToChat: (payload: {readonly prompt: string; readonly files?: File[]; readonly autoSend?: boolean}) => void;
  readonly openTab: (payload: {
    readonly type: 'url' | 'page' | 'design' | 'files';
    readonly tabId: string;
    readonly url?: string;
  }) => void;
  readonly openFile?: (request: {
    readonly path: string;
    readonly line?: number;
    readonly sessionId?: string | number | null;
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

/** 新标签页卡片的 owner：只告诉插件「是哪一页」和主题，开标签由插件自己发起。 */
export interface PreviewNewTabCardOwner {
  readonly isDark: boolean;
  readonly tabId: string;
}

export interface TerminalShellInfo {
  readonly kind: string;
  readonly label: string;
  readonly path: string;
  readonly available: boolean;
}

/**
 * 快捷键动作声明（与宿主 `ShortcutContribution` 对齐）。
 *
 * <p>插件只声明「做什么」和默认键，**改键权归用户**：宿主设置页会把它和内置动作
 * 排在同一张表里，冲突检测、持久化都走宿主那一套。</p>
 */
export interface ShortcutContribution {
  readonly id: string;
  readonly label: string;
  readonly keys: string;
  readonly scope?: 'global' | 'input';
  readonly system?: boolean;
  readonly run: () => void;
}

/** 插件向设置弹窗注册的页签声明（与宿主 `SettingsTabContribution` 对齐）。 */
export interface SettingsTabContribution {
  readonly id: string;
  readonly title: string | (() => string);
  readonly component: unknown;
  readonly iconPath?: string;
  readonly order?: number;
}

export interface SpawnResult {
  readonly sessionId: string;
  readonly shell: string;
  readonly shellLabel: string;
  readonly shellPath: string;
  readonly pid: number;
}

/** 宿主右键菜单文本编辑与终端扩展命令（与 `frontend/src/utils/contextMenu.ts` 对齐）。 */
export type TerminalEditCommand = 'cut' | 'copy' | 'paste' | 'selectAll' | 'analyzeOutput';

export interface PluginCtx {
  readonly pluginId: string;
  readonly storage: PluginStorage;
  readonly runtime: PluginRuntimeApi;
  readonly styles: {
    readonly add: (css: string, options?: {readonly key?: string}) => Disposable;
  };
  readonly slots: {
    readonly contribute: {
      (
        name: 'preview.panel.overlay',
        item: {readonly key: string; readonly priority?: number; readonly component: unknown},
      ): Disposable;
      (
        name: 'preview.newTab.cards',
        item: {readonly key: string; readonly priority?: number; readonly component: unknown},
      ): Disposable;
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
  /** 声明快捷键动作：进宿主动作注册表，用户可在设置页改键。 */
  readonly registerShortcut: (contribution: ShortcutContribution) => Disposable;
  /** 注册插件设置页签：在设置 → 扩展分组下展示，停用插件时自动撤销。 */
  readonly registerSettingsTab: (tab: SettingsTabContribution) => Disposable;
  /** 宿主统一右键菜单通道。 */
  readonly contextMenu: {
    readonly openTextCommands: (
      event: MouseEvent,
      commands: readonly TerminalEditCommand[],
      actions?: Partial<Record<TerminalEditCommand, () => void | Promise<void>>>,
    ) => boolean;
  };
  readonly previewTabs: {
    readonly open: (spec: {
      readonly id: string;
      readonly title: string;
      readonly iconPath?: string;
      readonly data?: unknown;
      /** 要顶掉的标签键（如 `new:<id>`）：把当前空白新标签页原地变成终端，而不是并排多开。 */
      readonly replaceKey?: string;
    }) => string;
    readonly close: (id: string) => void;
    readonly closeAll: () => void;
  };
}
