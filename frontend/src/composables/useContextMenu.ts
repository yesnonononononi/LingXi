/**
 * 右键菜单的全局状态与落点探测。
 *
 * <p>模块级单例：一屏只有一个右键菜单，任何组件（消息正文、输入框、图片预览）都不需要各自挂一套。
 * 视觉与交互在 {@link ../components/common/ContextMenu.vue}。</p>
 *
 * <p>落点探测只在事件发生那一刻做一次：菜单项与动作算好就冻结，避免用户先右键再改选区
 * 出现「菜单说能复制、点了没东西」的错位。</p>
 *
 * <p>落点探测与组件自带命令共用同一个浮层：落点带 {@link IMAGE_MENU_TARGET_ATTR} 时是图片命令
 * （复制/另存为，知道本机路径时再加「在文件管理器中打开」），落在本地文件链接上时是在文件管理器中打开，
 * 其余按文本编辑四项；拥有自己上下文（如注入的预览能力）的组件走 {@link openCommandMenu} 自交命令。
 * 加命令就在这里加一条分支，别在别处另挂一套监听。</p>
 */
import {reactive} from 'vue';
import type {
  ContextMenuItem,
  ContextMenuCommand,
  ContextMenuContext,
  ContextMenuTarget,
  ImageMenuCommand,
  LocalFileMenuCommand,
  SelectionSourceKind,
} from '../utils/contextMenu';
import {
  IMAGE_MENU_NAME_ATTR,
  IMAGE_MENU_SRC_ATTR,
  IMAGE_MENU_TARGET_ATTR,
  MESSAGE_ID_ATTR,
  MESSAGE_ROLE_ATTR,
  isTextEditCommand,
  mergePageMenuItems,
  resolveImageMenuItems,
  resolveLocalFileMenuItems,
  resolveSelectionMenuItems,
  resolveTextMenuItems,
  readSelectionTextWithin,
} from '../utils/contextMenu';
import {askAi} from './useAskAi';
import {extractLocalFileName, LOCAL_FILE_PATH_ATTR} from '../utils/localFileLink';
import {copyImageToClipboard, revealFileInFolder, runTextEditCommand, saveImageFile} from '../utils/platform';

/** 菜单项的执行动作：图片命令自己带动作，文本命令走主进程白名单。 */
export type ContextMenuAction = (target: ContextMenuTarget) => void | Promise<void>;

/** 右键菜单的可见状态。 */
export interface ContextMenuState {
  open: boolean;
  /** 右键落点（屏幕坐标，未经夹取） */
  x: number;
  y: number;
  items: ContextMenuItem[];
  /**
   * 浮层挂载容器；null 表示 `body`。
   *
   * <p>为什么需要它：图片预览用 `dialog.showModal()`，元素进了浏览器的顶层（top layer），
   * z-index 再大也压不过它 —— 挂在 body 的菜单会藏到对话框底下，既看不见也点不到。
   * 所以落在模态框里的右键必须把菜单挂进那个对话框。</p>
   */
  mountTarget: HTMLElement | null;
  /** 非文本命令的执行动作，按命令 id 取；缺失时该命令走文本命令通路。 */
  actions: Partial<Record<ContextMenuCommand, ContextMenuAction>>;
  /**
   * 右键那一刻冻结的落点快照。
   *
   * <p>必须随菜单一起冻结：`runMenuCommand` 会先关闭菜单（粘贴要求焦点回到原输入框）再执行动作，
   * 关闭时 `state` 被清空，动作只能靠这个字段拿到选中的原文与来源。</p>
   */
  target: ContextMenuTarget | null;
}

/** 文本可编辑元素的候选选择器。 */
const EDITABLE_SELECTOR = 'textarea, input, [contenteditable]';

/** 这些 input 类型没有文本可编辑语义，右键不该给剪切/粘贴。 */
const NON_TEXT_INPUT_TYPES: readonly string[] = [
  'button', 'checkbox', 'color', 'file', 'hidden', 'image', 'radio', 'range', 'reset', 'submit',
];

/** 单例状态：整屏共用一份。 */
const state = reactive<ContextMenuState>({
  open: false,
  x: 0,
  y: 0,
  items: [],
  mountTarget: null,
  actions: {},
  target: null,
});

/**
 * 页面贡献的菜单命令。
 *
 * <p>为什么让页面自己登记，而不是在探测层里判「当前是不是聊天页」：探测层只知道鼠标落点，
 * 不知道哪个路由在用；页面知道自己的命令该怎么执行（聊天页的「侧栏对话」要动它自己的面板状态）。
 * 登记是挂载时的那一次动作，卸载时撤销，所以没登记它的页面上菜单行为完全不变。</p>
 */
export interface PageMenuContribution {
  /**
   * 右键那一刻算一次菜单项：**只返回此刻可用的命令**，不可用的干脆不出（菜单里不留灰项）。
   *
   * @returns 本页贡献的菜单项，顺序即展示顺序；没有可用命令时返回空数组
   */
  items(): readonly ContextMenuItem[];
  /** 命令 id 到执行动作的映射，与 {@link items} 声明的 id 一一对应。 */
  readonly actions: Partial<Record<ContextMenuCommand, ContextMenuAction>>;
}

/** 当前页面的贡献；null 表示这一页没有任何页面级命令。 */
let pageMenu: PageMenuContribution | null = null;

/**
 * 登记当前页面的右键命令，返回撤销函数。
 *
 * <p>后登记的覆盖先登记的：一个浮层只服务一屏，同时只该有一页说了算。</p>
 *
 * @param contribution 页面贡献
 * @returns 撤销登记的函数（页面卸载时调用，且只撤销自己那一份）
 */
export const registerPageMenu = (contribution: PageMenuContribution): (() => void) => {
  pageMenu = contribution;
  return () => {
    if (pageMenu === contribution) {
      pageMenu = null;
    }
  };
};

/**
 * 判断一个 input 是否承载文本编辑。
 *
 * @param element 命中的 input
 * @returns 文本类（含 number/date 等可选中文本的类型）时为 true
 */
const isTextInput = (element: HTMLInputElement): boolean =>
  !NON_TEXT_INPUT_TYPES.includes((element.type || 'text').toLowerCase());

/**
 * 读取 input / textarea 内部选区是否非空。
 *
 * <p>不能用 `window.getSelection()` 判：输入框的选区不属于文档选区，读出来永远是空串，
 * 会让「选中一段文字后右键 → 复制是灰的」。</p>
 *
 * @param element 可编辑元素
 * @returns 存在非空选区时为 true
 */
const hasInputSelection = (element: HTMLInputElement | HTMLTextAreaElement): boolean => {
  const start = element.selectionStart;
  const end = element.selectionEnd;
  return start !== null && end !== null && start !== end;
};

/**
 * 探测右键落点的编辑能力与选区状态。
 *
 * @param target 事件目标节点
 * @returns 供 {@link resolveTextMenuItems} 使用的上下文
 */
/** 邻近文本的单侧字符数：够模型认出指代对象，又不至于把整条消息塞进请求体。 */
const NEARBY_RADIUS = 200;

/**
 * 取选区周围的一段正文，帮模型消除指代。
 *
 * <p>用 `textContent` 而不是 DOM 结构：模型只需要字面上下文，标签与注释反而是噪音。
 * 空白统一压成单空格，否则跨段落的选区在原文里匹配不到位置。</p>
 *
 * @param container 选区所在的消息容器
 * @param selectionText 已 trim 的选区文本
 * @returns 邻近文本；容器为空或定位不到选区时返回空串
 */
const readNearbyText = (container: Element | null, selectionText: string): string => {
  const text = (container?.textContent ?? '').replace(/\s+/g, ' ').trim();
  const target = selectionText.replace(/\s+/g, ' ').trim();
  if (!text || !target) {
    return '';
  }
  const index = text.indexOf(target);
  if (index < 0) {
    return '';
  }
  const start = Math.max(0, index - NEARBY_RADIUS);
  const end = Math.min(text.length, index + target.length + NEARBY_RADIUS);
  return text.slice(start, end);
};

/**
 * 判定选区来源类别。
 *
 * <p>P0 只消费 {@code message}；{@code code} / {@code input} 由探测层统一给出，
 * 后续页面（文件预览代码行、输入框草稿）登记自己的命令时直接复用，不必再改这里。</p>
 *
 * @param element 落点元素
 * @param editable 落点是否在文本可编辑元素内
 * @returns 来源类别；三类都不沾时返回 null
 */
const resolveSourceKind = (element: Element | null, editable: boolean): SelectionSourceKind | null => {
  if (element?.closest(`[${MESSAGE_ROLE_ATTR}]`)) {
    return 'message';
  }
  if (editable) {
    return 'input';
  }
  if (element?.closest('pre, code')) {
    return 'code';
  }
  return null;
};

/**
 * 采集右键那一刻的落点快照。
 *
 * <p>菜单动作只能从这里拿选中内容：`runMenuCommand` 会先关菜单再执行，关闭会清空 `state`。</p>
 *
 * @param event 触发菜单的鼠标事件
 * @param selectionText 已 trim 的选区文本
 * @returns 冻结的落点快照
 */
const readSelectionTarget = (event: MouseEvent, selectionText: string): ContextMenuTarget => {
  const element = event.target instanceof Element ? event.target : null;
  const editableElement = element?.closest(EDITABLE_SELECTOR) ?? null;
  const editable = editableElement instanceof HTMLElement
    && !(editableElement instanceof HTMLInputElement && !isTextInput(editableElement));
  const messageElement = element?.closest(`[${MESSAGE_ROLE_ATTR}]`) ?? null;
  return {
    selectionText,
    nearbyText: readNearbyText(messageElement, selectionText),
    sourceKind: resolveSourceKind(element, editable),
    sourceRole: messageElement?.getAttribute(MESSAGE_ROLE_ATTR) || null,
    messageId: messageElement?.getAttribute(MESSAGE_ID_ATTR) || null,
    x: event.clientX,
    y: event.clientY,
  };
};

/**
 * 采集落点上下文。
 *
 * @param target 右键落点
 * @param documentSelection 落在落点内的文档选区文本（见 {@link readSelectionTextWithin}）
 * @returns 文本命令需要的落点上下文
 */
const probeContext = (target: EventTarget | null, documentSelection: string): ContextMenuContext => {
  const element = target instanceof Element ? target.closest(EDITABLE_SELECTOR) : null;
  const editable = element instanceof HTMLElement
    && !(element instanceof HTMLInputElement && !isTextInput(element));

  if (!editable) {
    return {editable: false, readOnly: true, hasSelection: documentSelection.length > 0};
  }

  const typed = element as HTMLInputElement | HTMLTextAreaElement;
  const readOnly = typed.readOnly === true || typed.disabled === true;
  // 输入框的选区不属于文档选区，要单独读 selectionStart/End
  const hasSelection = element instanceof HTMLInputElement || element instanceof HTMLTextAreaElement
    ? hasInputSelection(typed)
    : documentSelection.length > 0;
  return {editable: true, readOnly, hasSelection};
};

/**
 * 图片命令的执行动作表：复制指到剪贴板，保存指到系统对话框，知道本机路径时再加定位。
 *
 * @param src 可复制的图片地址（blob:/data:/http(s)）
 * @param name 另存为的默认文件名
 * @param localPath 本机绝对路径；空串表示不是本机文件
 */
const imageActions = (
  src: string,
  name: string,
  localPath: string
): Partial<Record<ImageMenuCommand | LocalFileMenuCommand, ContextMenuAction>> => ({
  copyImage: () => void copyImageToClipboard(src),
  saveImage: () => void saveImageFile(src, name),
  ...(localPath ? {revealLocalFile: () => void revealFileInFolder(localPath)} : {}),
});

/**
 * 探测图片落点并打开图片菜单。
 *
 * <p>src 优先读显式属性（`ImageLightbox` 的大图会写），否则回落到落点里的 `<img>`：
 * 正文里的本地图片是「字节后到」的，渲染期拿不到地址，属性上就没有可写的值。</p>
 *
 * @param event 触发菜单的鼠标事件
 * @returns 真的弹出时为 true
 */
const openImageMenu = (event: MouseEvent): boolean => {
  const element = event.target instanceof Element
    ? event.target.closest(`[${IMAGE_MENU_TARGET_ATTR}]`)
    : null;
  if (!(element instanceof HTMLElement)) {
    return false;
  }
  const image = element instanceof HTMLImageElement ? element : element.querySelector('img');
  const src = element.getAttribute(IMAGE_MENU_SRC_ATTR)
    || image?.currentSrc
    || image?.getAttribute('src')
    || '';
  if (!src) {
    // 图还没落到 DOM 上：交给下面的文件菜单，至少还能定位原文件
    return false;
  }
  const name = element.getAttribute(IMAGE_MENU_NAME_ATTR) ?? '';
  const localPath = element.getAttribute(LOCAL_FILE_PATH_ATTR) ?? '';
  // 图片菜单不需要选区，但快照仍然冻结：菜单动作统一从它取落点
  state.target = readSelectionTarget(event, '');
  state.items = resolveImageMenuItems(!!localPath);
  state.actions = imageActions(src, name, localPath);
  // 落在模态 dialog 里就必须挂进 dialog：body 层的浮层会被 top layer 盖住
  state.mountTarget = element.closest('dialog');
  state.x = event.clientX;
  state.y = event.clientY;
  state.open = true;
  return true;
};

const copyTextToClipboard = async (text: string): Promise<void> => {
  if (!text) return;
  try {
    if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text);
    }
  } catch (err) {
    console.error('复制到剪贴板失败:', err);
  }
};

/**
 * 本地文件链接命令的执行动作表：定位到文件管理器，或复制绝对路径 / 文件名。
 *
 * @param path 链接声明的本机绝对路径
 */
const localFileActions = (path: string): Partial<Record<LocalFileMenuCommand, ContextMenuAction>> => ({
  revealLocalFile: () => void revealFileInFolder(path),
  copyLocalFilePath: () => void copyTextToClipboard(path),
  copyLocalFileName: () => void copyTextToClipboard(extractLocalFileName(path)),
});

/**
 * 探测本地文件链接落点并打开文件菜单。
 *
 * <p>能被正文渲染成链接的只有绝对路径（见 utils/localFileLink.ts 的判定），
 * 所以这里不需要会话与工作区上下文，直接读盘定位。</p>
 *
 * @param event 触发菜单的鼠标事件
 * @returns 真的弹出时为 true
 */
const openLocalFileMenu = (event: MouseEvent): boolean => {
  const element = event.target instanceof Element
    ? event.target.closest(`[${LOCAL_FILE_PATH_ATTR}]`)
    : null;
  if (!(element instanceof HTMLElement)) {
    return false;
  }
  const path = element.getAttribute(LOCAL_FILE_PATH_ATTR) ?? '';
  if (!path) {
    return false;
  }
  state.target = readSelectionTarget(event, '');
  state.items = resolveLocalFileMenuItems();
  state.actions = localFileActions(path);
  state.mountTarget = element.closest('dialog');
  state.x = event.clientX;
  state.y = event.clientY;
  state.open = true;
  return true;
};

/**
 * 由组件自己交命令的浮层入口：会话附件卡片这类落点，「出哪几条、每条怎么执行」都在拥有它上下文的组件里
 * （右侧预览能力是 ChatView 注入的），探测层只知道鼠标落点，凑不出这些动作。
 *
 * <p>浮层、坐标夹取、top layer、键盘接管与命令派发仍是同一套（同一份 {@code state}）：组件只交出
 * 此刻可用的命令与动作表。落点的 contextmenu 必须先 {@code preventDefault}，否则文档监听会再按文本命令弹一次。</p>
 *
 * @param event 触发菜单的鼠标事件
 * @param commands 此刻可用的命令；空数组表示不弹
 * @param actions 命令 id 到执行动作的映射
 * @returns 真的弹出时为 true（调用方据此 preventDefault）
 */
const openCommandMenu = (
  event: MouseEvent,
  commands: readonly ContextMenuItem[],
  actions: Partial<Record<ContextMenuCommand, ContextMenuAction>>
): boolean => {
  if (!commands.length) return false;
  state.items = [...commands];
  // 快照在打开这一刻冻结：命令执行前会先关菜单，届时 state 已清空（见 ContextMenuTarget）
  state.target = readSelectionTarget(event, '');
  state.actions = actions;
  state.mountTarget = null;
  state.x = event.clientX;
  state.y = event.clientY;
  state.open = true;
  return true;
};

/**
 * 尝试在落点处打开菜单。
 *
 * <p>顺序即优先级：图片 → 本地文件链接 → 文本命令（并入页面登记的常驻项）。</p>
 *
 * @param event 触发菜单的鼠标事件
 * @returns 真的弹出时为 true（调用方据此 preventDefault）；一条可用命令都没有时为 false
 */
const openTextMenu = (event: MouseEvent): boolean => {
  if (openImageMenu(event)) {
    return true;
  }
  if (openLocalFileMenu(event)) {
    return true;
  }
  const pageItems = pageMenu?.items() ?? [];
  // 快照在打开这一刻冻结：菜单动作执行前会先关闭菜单，届时 state 已清空。
  // 选区只认落在落点内的那一份，文本命令与「问 AI」共用同一判据。
  const selectionText = readSelectionTextWithin(event.target);
  const target = readSelectionTarget(event, selectionText);
  // 顺序固定：文本命令 → 选区命令（问 AI）→ 页面命令
  const items = mergePageMenuItems(resolveTextMenuItems(probeContext(event.target, selectionText)), [
    ...resolveSelectionMenuItems(target),
    ...pageItems,
  ]);
  if (!items.length) {
    return false;
  }
  state.items = items;
  state.target = target;
  // 「问 AI」是内置动作，写在页面动作之后：页面不许劫持它
  state.actions = {...pageMenu?.actions, askAi: snapshot => void askAi(snapshot)};
  state.mountTarget = null;
  state.x = event.clientX;
  state.y = event.clientY;
  state.open = true;
  return true;
};

/** 关闭菜单并清空上一轮的项与动作，避免下次打开到测量完成之间闪一帧旧菜单。 */
const closeTextMenu = (): void => {
  state.open = false;
  state.items = [];
  state.actions = {};
  state.mountTarget = null;
  state.target = null;
};

/**
 * 执行一条命令并收起菜单。
 *
 * <p>先收菜单再执行：粘贴要求焦点仍在原来的输入框里，菜单不抢焦点（见组件里的
 * `pointerdown.prevent`），顺序反了会让主进程的 `paste` 落到菜单上。图片命令同理 ——
 * 保存对话框是模态的，菜单留着只会变成一层动不了的浮层。</p>
 *
 * @param command 要执行的命令
 */
const runMenuCommand = (command: ContextMenuCommand): void => {
  const action = state.actions[command];
  // 快照必须先取出：下面 closeTextMenu 会把 state 清空（见 ContextMenuTarget）
  const target = state.target;
  closeTextMenu();
  if (action) {
    if (target) {
      void action(target);
    } else {
      // 动作依赖落点快照却没冻结成功：留一条 warn，不猜一个空快照往下执行
      console.warn(`菜单命令缺少落点快照: ${command}`);
    }
    return;
  }
  if (isTextEditCommand(command)) {
    void runTextEditCommand(command);
    return;
  }
  // 动作表里没有、又不是文本命令：新增命令忘了挂动作。宁可留一条 warn，也不静默吞掉
  console.warn(`菜单命令没有对应动作: ${command}`);
};

/**
 * 右键菜单组合式函数。
 *
 * @returns { state, openCommandMenu, openTextMenu, closeTextMenu, runMenuCommand }。
 */
export const useContextMenu = () => {
  return {state, openCommandMenu, openTextMenu, closeTextMenu, runMenuCommand};
};
