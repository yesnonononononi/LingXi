/**
 * 右侧预览面板扩展点声明：把「内容渲染 / 标签图标 / 顶栏动作 / 文件工具栏动作 / 标签右键菜单」正名为标准槽位。
 *
 * <p>此前这几处全是 <code>FilePreviewPanel</code> 里的硬编码 <code>v-if</code> 分支，
 * 插件只能靠 CSS 盖住面板，改不了任何一个格子。这里只声明装配面：
 * 面板的几何、宽度动画、菜单容器与目录树列宽仍归宿主。</p>
 */
import type {PreviewTabKind, UnifiedPreviewTab} from '../../types/previewPanel';
import type {Disposable, SlotDeclaration} from '../slots/contract';
import type {SlotRegistry} from '../slots/registry';

/** 面板内可用的动作集合：内容渲染器要切换/关闭标签时用，由宿主注入，插件不自己 emit。 */
export interface PreviewPanelActions {
  readonly activateTab: (key: string) => void;
  readonly closeTab: (tab: UnifiedPreviewTab) => void;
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

/** 内容区 owner：`select` 据此判断要不要接管当前激活标签。 */
export interface PreviewPanelContentOwner {
  readonly kind: PreviewTabKind;
  readonly isDark: boolean;
  readonly sessionId: string | number | null;
  /** 当前激活标签；新标签页模式下可能取不到。 */
  readonly tab: UnifiedPreviewTab | null;
  readonly tabs: readonly UnifiedPreviewTab[];
  readonly actions: PreviewPanelActions;
  /** 按需创建并绑定持久化会话（插件不许自己造临时 ID，要落盘就先调它）。 */
  readonly ensureSession?: (titleSeed?: string) => Promise<string | null | undefined>;
}

/**
 * 常驻层 owner：内容区只渲染「当前激活标签」，切走就卸载。
 *
 * <p>要跨标签保住编辑态（未保存画稿、撤销栈、内存批注）的插件把视图挂在这里，
 * 自己按 `activeTabKey` 决定 `v-show`。层本身 `pointer-events: none`，插件根元素要自己开回 `auto`。</p>
 */
export interface PreviewPanelOverlayOwner {
  readonly isDark: boolean;
  readonly sessionId: string | number | null;
  /** 当前激活工作区的本机目录；供终端等常驻面板插件在新建会话时定位默认工作目录。 */
  readonly workspaceDir?: string | null;
  readonly activeTabKey: string;
  readonly tabs: readonly UnifiedPreviewTab[];
  readonly actions: PreviewPanelActions;
  readonly ensureSession?: (titleSeed?: string) => Promise<string | null | undefined>;
}

/** 顶栏动作 owner：按钮挂在标签条右侧、内置图标按钮之前。 */
export interface PreviewPanelTopbarOwner {
  readonly isDark: boolean;
  readonly kind: PreviewTabKind;
  readonly sessionId: string | number | null;
  readonly treeVisible: boolean;
}

/** 文件工具栏动作 owner：按钮排在「复制 / 刷新 / 打开 / 定位」之后。 */
export interface PreviewPanelFileActionsOwner {
  readonly isDark: boolean;
  readonly path: string;
  readonly name: string;
  readonly hasEdit: boolean;
  readonly isMarkdown: boolean;
  readonly loading: boolean;
}

/** 标签图标 owner：按 `entryKey`（标签类型）分派。 */
export interface PreviewPanelTabIconOwner {
  readonly kind: PreviewTabKind;
  readonly isDark: boolean;
  readonly tab: UnifiedPreviewTab;
}

/** 新标签页卡片 owner：插件卡片自己用 `ctx.previewTabs.open({replaceKey: 'new:' + tabId})` 顶掉这一页。 */
export interface PreviewNewTabCardOwner {
  readonly isDark: boolean;
  /** 当前空白新标签页 id；插件据此拼 `replaceKey`，卡片才在原地打开而不是多开一张。 */
  readonly tabId: string;
}

/** 标签右键菜单 owner：容器与内置四项归宿主，插件只往来加行（行要自带 `role="menuitem"`）。 */
export interface PreviewPanelTabMenuOwner {
  readonly isDark: boolean;
  readonly tab: UnifiedPreviewTab;
  readonly tabs: readonly UnifiedPreviewTab[];
  readonly sessionId: string | number | null;
  readonly actions: {
    readonly closeTab: (tab: UnifiedPreviewTab) => void;
    readonly closeOthers: (tab: UnifiedPreviewTab) => void;
    readonly closeAll: () => void;
    readonly copyPath: (tab: UnifiedPreviewTab) => void;
    readonly closeMenu: () => void;
  };
}

/** 新标签页卡片的动作载荷：`design` / `files` / `url` / `page`。 */
export interface PreviewNewTabAction {
  readonly type: 'url' | 'page' | 'design' | 'files';
  readonly tabId: string;
  readonly url?: string;
}

declare module '../slots/contract' {
  interface SlotMap {
    /** 预览面板内容区（chain：插件按 `select` 抢占渲染，未命中回落宿主内置视图）。 */
    'preview.panel.content': {
      readonly kind: 'chain';
      readonly owner: PreviewPanelContentOwner;
      readonly matched: Readonly<Record<string, unknown>>;
    };
    /** 标签条图标（keyed：按标签类型分派，未命中回落宿主内置图标）。 */
    'preview.tab.icon': {
      readonly kind: 'keyed';
      readonly owner: PreviewPanelTabIconOwner;
      readonly entryKey: PreviewTabKind;
    };
    /** 面板顶栏扩展动作（list）。 */
    'preview.panel.topbarActions': {
      readonly kind: 'list';
      readonly owner: PreviewPanelTopbarOwner;
    };
    /** 文件工具栏扩展动作（list）。 */
    'preview.panel.fileActions': {
      readonly kind: 'list';
      readonly owner: PreviewPanelFileActionsOwner;
    };
    /** 标签右键菜单扩展行（list）：排在宿主内置四项之后。 */
    'preview.tab.contextMenu': {
      readonly kind: 'list';
      readonly owner: PreviewPanelTabMenuOwner;
    };
    /** 面板常驻层（list）：内容区之外始终挂载的一层，插件用它保住跨标签的编辑态。 */
    'preview.panel.overlay': {
      readonly kind: 'list';
      readonly owner: PreviewPanelOverlayOwner;
    };
    /**
     * 新标签页卡片（list）：插件在这里放自己的入口卡片。
     *
     * <p>入口由插件声明而不是宿主写死，插件停用/卸载后卡片自然消失，
     * 不会留下一个「点了没反应」的死入口。</p>
     */
    'preview.newTab.cards': {
      readonly kind: 'list';
      readonly owner: PreviewNewTabCardOwner;
    };
  }
}

declare module '../events/defineEvent' {
  interface ExtEvents {
    /**
     * 新标签页卡片被点下（`bail`）：插件返回 `true` 表示自己接管。
     *
     * <p>给的是「谁去开这个标签」而不是「宿主已经开了」：设计原型这类能力搬进插件后，
     * 卡片仍由宿主渲染，但开哪个标签只有插件自己知道（它要用 `replaceKey` 顶掉空白页）。</p>
     */
    'preview/new-tab': {readonly kind: 'bail'; readonly payload: PreviewNewTabAction};
  }
}

/** 声明预览面板扩展槽位（chain / keyed / list 语义各异，不能走 declareSingleSlots 批量）。 */
export function declarePreviewPanelSlots(registry: SlotRegistry): Disposable[] {
  return [
    registry.declareSlot('preview.panel.content', {kind: 'chain'} as SlotDeclaration<'preview.panel.content'>),
    registry.declareSlot('preview.tab.icon', {kind: 'keyed'} as SlotDeclaration<'preview.tab.icon'>),
    registry.declareSlot('preview.panel.topbarActions', {kind: 'list'} as SlotDeclaration<'preview.panel.topbarActions'>),
    registry.declareSlot('preview.panel.fileActions', {kind: 'list'} as SlotDeclaration<'preview.panel.fileActions'>),
    registry.declareSlot('preview.tab.contextMenu', {kind: 'list'} as SlotDeclaration<'preview.tab.contextMenu'>),
    registry.declareSlot('preview.panel.overlay', {kind: 'list'} as SlotDeclaration<'preview.panel.overlay'>),
    registry.declareSlot('preview.newTab.cards', {kind: 'list'} as SlotDeclaration<'preview.newTab.cards'>),
  ];
}
