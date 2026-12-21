/**
 * 右键菜单的纯规则层：命令可用性判定 + 浮层坐标夹取。
 *
 * <p>这里刻意不碰 DOM：落点是否可编辑、有没有选区，由 {@link ../composables/useContextMenu}
 * 探测后当参数喂进来，规则本身在 node 里就能测。</p>
 *
 * <p>同一个浮层承载四组命令：文本编辑（剪切/复制/粘贴/全选）、图片（复制图片/保存图片）、
 * 本地文件链接（在文件管理器中打开）、会话附件卡片（预览/在文件管理器中打开）。
 * 分组口径见 {@link isTextEditCommand} —— 组件不自己判断命令属于哪一组。</p>
 *
 * <p>同一口径贯穿全组：**菜单只出此刻能执行的命令**，不可用的命令不渲染灰项，一条可用都没有就不弹菜单。</p>
 */

/** 右键菜单能派发的文本命令（与主进程 `edit:command` 的白名单一一对应）。 */
export type TextEditCommand = 'cut' | 'copy' | 'paste' | 'selectAll';

/** 图片预览上的命令：复制到系统剪贴板、另存到用户选定的位置。 */
export type ImageMenuCommand = 'copyImage' | 'saveImage';

/** 正文本地文件链接上的命令：定位到文件管理器，或通过二级菜单复制绝对路径 / 文件名。 */
export type LocalFileMenuCommand =
  | 'revealLocalFile'
  | 'copyLocalFile'
  | 'copyLocalFilePath'
  | 'copyLocalFileName';

/**
 * 会话附件卡片上的命令：在右侧预览框里打开、把本机副本交给系统文件管理器。
 *
 * <p>「在文件管理器中打开」与本地文件链接就是同一件事，所以直接复用 {@link LocalFileMenuCommand}
 * 那条命令与文案，不另开一个同义的 id。</p>
 */
export type AttachmentMenuCommand = 'previewAttachment' | 'revealLocalFile';

/**
 * 页面贡献的命令：只有某一页有意义的动作（当前只有聊天页的「侧栏对话」）。
 *
 * <p>它跟文本/图片命令的区别是**谁决定有没有**：这三组由落点探测决定，
 * 页面命令由页面挂载时登记（见 {@link ../composables/useContextMenu} 的 `registerPageMenu`），
 * 所以没登记它的页面上，右键菜单与改动前逐字节一致。页面不出这一项时返回空数组。</p>
 */
export type SelectionMenuCommand = 'askAi';

export type PageMenuCommand = 'openSideChat' | 'reloadPage' | 'openSettings';

/** 终端插件扩展的右键菜单命令：仅走插件自定义回调，不进主进程 edit:command 白名单。 */
export type TerminalMenuCommand = 'analyzeOutput';

/** 同一个浮层承载的全部命令。 */
export type ContextMenuCommand = TextEditCommand | ImageMenuCommand | LocalFileMenuCommand | AttachmentMenuCommand | SelectionMenuCommand | PageMenuCommand | TerminalMenuCommand;

/**
 * 一个菜单项：只有命令 id。文案由组件按 `contextMenu.<command>` 取 i18n。
 *
 * <p>菜单里**只有此刻能执行的命令**：不可用的命令由 {@link resolveTextMenuItems} 这类规则函数
 * 直接筛掉，不留「灰着但不能点」的占位项。命令类型是泛型参数：文本菜单与图片菜单各自钉死
 * 自己的命令集合，拿错集合在编译期就红。</p>
 */
export interface ContextMenuItem<C extends ContextMenuCommand = ContextMenuCommand> {
  readonly command: C;
  /** 可选二级子菜单项；存在时该项仅作为父级触发器展开子菜单。 */
  readonly children?: readonly ContextMenuItem<C>[];
}

/**
 * 图片预览大图上的落点属性（只有 `ImageLightbox` 的大图带它）。
 *
 * <p>右键菜单是全站唯一的浮层，它靠这组属性认出「右键落在可操作的图片上」并把命令换成图片两项；
 * 属性名写在这里而不是各组件里，免得渲染方与探测方各记一份字面量。</p>
 */
export const IMAGE_MENU_TARGET_ATTR = 'data-lx-image-menu';
/** 图片源地址（data: / blob: / http(s)）。 */
export const IMAGE_MENU_SRC_ATTR = 'data-lx-image-src';
/** 可读名称，作为保存对话框的默认文件名。 */
export const IMAGE_MENU_NAME_ATTR = 'data-lx-image-name';

/**
 * 消息正文容器上的落点属性：让右键菜单知道「选中的是哪条消息」。
 *
 * <p>渲染方是 {@code components/chat/ChatMessageItem.vue}，探测方是
 * {@link ../composables/useContextMenu}。属性名写在这里而不是各组件里，
 * 免得渲染方与探测方各记一份字面量。</p>
 */
export const MESSAGE_ID_ATTR = 'data-lx-message-id';
/** 消息角色（user / assistant），用于让「问 AI」知道这段原文是谁说的。 */
export const MESSAGE_ROLE_ATTR = 'data-lx-message-role';

/**
 * 选区来源类别。
 *
 * <p>P0 只用到 {@code message}；其余两个值留给后续页面（文件预览的代码行、输入框草稿）
 * 登记自己的落点，届时探测与请求体都不用再改。</p>
 */
export type SelectionSourceKind = 'message' | 'code' | 'input';

/**
 * 右键那一刻冻结的落点快照。
 *
 * <p>为什么必须冻结：`runMenuCommand` 是**先关菜单再执行动作**（粘贴要求焦点回到原输入框），
 * 关菜单会把 `state` 清空。动作只能从这个参数拿选中内容与来源，事后去读 `state` 永远是空。</p>
 */
export interface ContextMenuTarget {
  /** 选中的纯文本（已 trim，可能为空） */
  readonly selectionText: string;
  /** 选区前后的邻近文本，帮助模型消除指代；取不到时为空串 */
  readonly nearbyText: string;
  /** 选区来源类别；null 表示来源不明 */
  readonly sourceKind: SelectionSourceKind | null;
  /** 来源消息角色（user / assistant）；非消息来源时为 null */
  readonly sourceRole: string | null;
  /** 来源消息标识；非消息来源时为 null */
  readonly messageId: string | null;
  /** 来源文件名（带扩展名，不含目录）；取不到时为 null，仅用于让解释认出语言与用途 */
  readonly fileName?: string | null;
  /** 右键落点（视口坐标），浮层据此出现在鼠标附近 */
  readonly x: number;
  readonly y: number;
}

/**
 * 命令是否属于文本编辑那一组。
 *
 * <p>判定放这里而不是在组件里 `if`：组件只管把命令交给对应的实现，分组口径应当跟命令定义
 * 待在同一处，否则新增图片命令时容易漏改组件里的链式判断。</p>
 *
 * @param command 菜单命令
 * @returns 属于剪切/复制/粘贴/全选时为 true
 */
export function isTextEditCommand(command: ContextMenuCommand): command is TextEditCommand {
  return command === 'cut' || command === 'copy' || command === 'paste' || command === 'selectAll';
}

/** 右键落点上下文。 */
export interface ContextMenuContext {
  /** 落点是否落在文本可编辑元素内（文本类 input / textarea / contenteditable） */
  readonly editable: boolean;
  /** 可编辑元素是否只读或禁用；非可编辑落点视为只读 */
  readonly readOnly: boolean;
  /** 当前是否存在非空选区 */
  readonly hasSelection: boolean;
}

/** 菜单项顺序固定（剪切 → 复制 → 粘贴 → 全选），不可用的项直接不出现在菜单里。 */
const MENU_ORDER: readonly TextEditCommand[] = ['cut', 'copy', 'paste', 'selectAll'];

/** 图片菜单项顺序固定（复制 → 另存为）。 */
const IMAGE_MENU_ORDER: readonly ImageMenuCommand[] = ['copyImage', 'saveImage'];

/** 本地文件链接菜单项顺序固定（在文件管理器中打开 → 复制[绝对路径 / 文件名]）。 */
const LOCAL_FILE_MENU_ITEMS: readonly ContextMenuItem<LocalFileMenuCommand>[] = [
  {command: 'revealLocalFile'},
  {
    command: 'copyLocalFile',
    children: [
      {command: 'copyLocalFilePath'},
      {command: 'copyLocalFileName'},
    ],
  },
];

/** 会话附件卡片菜单项顺序固定（预览 → 在文件管理器中打开）。 */
const ATTACHMENT_MENU_ORDER: readonly AttachmentMenuCommand[] = ['previewAttachment', 'revealLocalFile'];

/**
 * 按落点上下文算出此刻能执行的文本命令（顺序固定，不可用的直接不出现）。
 *
 * <p>规则：剪切要求「可写 + 有选区」；复制只要求有选区（正文选中也能复制）；
 * 粘贴要求可写；全选只要求落在可编辑元素上（只读输入框也允许选中，和系统原生菜单一致）。
 * 一条可用都没有时返回空数组，调用方据此不弹菜单。</p>
 *
 * @param context 落点上下文
 * @returns 只含可用命令、顺序取自 {@link MENU_ORDER} 的菜单项
 */
export function resolveTextMenuItems(context: ContextMenuContext): Array<ContextMenuItem<TextEditCommand>> {
  const writable = context.editable && !context.readOnly;
  const available: Record<TextEditCommand, boolean> = {
    cut: writable && context.hasSelection,
    copy: context.hasSelection,
    paste: writable,
    selectAll: context.editable,
  };
  return MENU_ORDER.filter(command => available[command]).map(command => ({command}));
}

/**
 * 图片预览的右键项：复制 / 另存为，来源是本机文件时再补一条「在文件管理器中打开」。
 *
 * <p>「来源是本机文件」= 落点带本地文件路径（正文里的本地图片就是这种）；图还没加载出来、
 * src 为空的情况由探测方退回到纯文件菜单，不在这里预先筛掉任何一项。</p>
 *
 * @param hasLocalPath 是否知道图片来源的本机路径
 * @returns 顺序固定的菜单项（复制 → 另存为 → 可选定位）
 */
export function resolveImageMenuItems(
  hasLocalPath = false
): Array<ContextMenuItem<ImageMenuCommand | LocalFileMenuCommand>> {
  const items: Array<ContextMenuItem<ImageMenuCommand | LocalFileMenuCommand>> =
    IMAGE_MENU_ORDER.map(command => ({command}));
  if (hasLocalPath) {
    items.push({command: 'revealLocalFile'});
  }
  return items;
}

/**
 * 本地文件链接的右键项：在文件管理器中打开，恒可用。
 *
 * <p>不做「路径不存在就不出项」：链接是否还指向存在的文件要读盘才知道，右键那一刻拿不到，
 * 预先筛掉只会变成「明明有路径却点不了」。真失败由 `revealFileInFolder` 打日志。</p>
 *
 * @returns 恒为一项的菜单项
 */
export function resolveLocalFileMenuItems(): Array<ContextMenuItem<LocalFileMenuCommand>> {
  return LOCAL_FILE_MENU_ITEMS.map(item => (
    item.children ? {command: item.command, children: item.children.map(child => ({command: child.command}))} : {command: item.command}
  ));
}

/**
 * 会话附件卡片的右键项：恒有「在文件管理器中打开」，纯文本附件再往前补一项「预览」。
 *
 * <p>预览框只读得懂文本与图（见 `src-tauri/src/file_preview.rs` 的读取分流），PDF / Office 附件是二进制，
 * 点进去只能得到一句「二进制文件无法按代码预览」。所以按附件类别决定出不出预览项，
 * 而不是弹一个必然失败的灰项。</p>
 *
 * @param kind 附件类别（{@code text} / {@code document} / {@code image}）；缺失按不可预览处理
 * @returns 顺序固定的菜单项
 */
export function resolveAttachmentMenuItems(kind?: string | null): Array<ContextMenuItem<AttachmentMenuCommand>> {
  const previewable = kind === 'text';
  return ATTACHMENT_MENU_ORDER
    .filter(command => command !== 'previewAttachment' || previewable)
    .map(command => ({command}));
}

/**
 * 选区命令：有非空选区就给一项「问 AI」，没有就一项都不给。
 *
 * <p>与文本命令同属「落点决定有没有」那一组，区别只在判据是选区原文而不是可编辑性：
 * 只读正文、代码预览里选中一段话，同样能问 AI。</p>
 *
 * @param target 触发那一刻冻结的落点快照
 * @returns 有选区时恒为一项，否则为空
 */
export function resolveSelectionMenuItems(
  target: ContextMenuTarget
): Array<ContextMenuItem<SelectionMenuCommand>> {
  return target.selectionText.trim() ? [{command: 'askAi'}] : [];
}
/**
 * 读取**落在指定落点内**的文档选区文本。
 *
 * <p>为什么必须判归属：文档选区是全局的，右键落在别处时它还留在原地。照单全收的话，
 * 点一下只读面板也会冒出「问 AI」，解释的却是刚才在别处选中的文字 —— 说得通，但完全不是用户的意思。
 * 判据是 `Range.intersectsNode`：跨行选区里右键任意一行都算命中，选中 A 再右键 B 则不算。</p>
 *
 * @param target 右键落点
 * @returns 去掉首尾空白的选区文本；选区不在落点内（或无选区）时为空串
 */
export function readSelectionTextWithin(target: EventTarget | null): string {
  const selection = typeof window === 'undefined' || typeof window.getSelection !== 'function'
    ? null
    : window.getSelection();
  if (!selection || selection.rangeCount === 0 || !(target instanceof Node)) {
    return '';
  }
  return selection.getRangeAt(0).intersectsNode(target) ? selection.toString().trim() : '';
}

/**
 * 把落点算出的文本命令与其余常驻命令（选区命令、页面命令）合成一份菜单。
 *
 * <p>各来源都只交「此刻可用」的命令，所以这里只是拼接：落点没有可用文本命令（空白处、
 * 只读正文无选区）时自然只剩常驻项。拼接结果为空时调用方不弹菜单，退回浏览器默认行为。</p>
 *
 * @param textItems 落点算出的文本命令（只含可用项）
 * @param nextItems 选区命令与页面登记的命令（只含可用项）
 * @returns 供浮层渲染的最终菜单项
 */
export function mergePageMenuItems(
  textItems: readonly ContextMenuItem[],
  nextItems: readonly ContextMenuItem[]
): Array<ContextMenuItem> {
  return [...textItems, ...nextItems];
}

/** 浮层尺寸。 */
export interface MenuSize {
  readonly width: number;
  readonly height: number;
}

/** 视口尺寸。 */
export interface ViewportSize {
  readonly width: number;
  readonly height: number;
}

/** 屏幕坐标点。 */
export interface MenuPoint {
  readonly x: number;
  readonly y: number;
}

/**
 * 把菜单左上角夹进视口：靠近右/下边缘时向左上翻转，绝不超出可视区。
 *
 * @param point 右键落点（屏幕坐标）
 * @param size 菜单实测尺寸
 * @param viewport 视口尺寸
 * @param margin 距视口边缘的留白
 * @returns 调整后的左上角坐标
 */
export function clampMenuPosition(
  point: MenuPoint,
  size: MenuSize,
  viewport: ViewportSize,
  margin = 8
): MenuPoint {
  return {
    x: Math.max(margin, Math.min(point.x, viewport.width - size.width - margin)),
    y: Math.max(margin, Math.min(point.y, viewport.height - size.height - margin)),
  };
}
