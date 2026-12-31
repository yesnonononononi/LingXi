/**
 * 快捷键的单一真源（纯函数，无 Vue / 无副作用）。
 *
 * <p>绑定文本统一写成「修饰键 + 键」的规范形式：修饰键只认 `Mod`（Windows/Linux = Ctrl，
 * macOS = ⌘）、`Alt`、`Shift`，顺序固定。存进后端的、界面上比较的、事件里匹配的，
 * 全是这一份规范文本 —— 三处各写一套拼装，冲突检测就会漏（`Ctrl+Shift+K` 与
 * `shift+ctrl+k` 会被当成两个不同的键）。</p>
 *
 * <p>为什么以 `event.key` 为准：中文输入法激活时 `key` 会漂移，但 `code` 又与键盘布局
 * 对不上（用户看到的是字，不是物理位置）。这里以 `key` 为准，并在匹配时做同样的归一化。</p>
 */

/** 快捷键动作清单：新增动作只需在这里加一项，再补默认值与展示名。 */
export const SHORTCUT_ACTIONS = [
  'toggleSidebar',
  'togglePreview',
  'toggleSettings',
  'newSession',
  'sendMessage',
  'insertNewline',
  'interruptAndSend',
  'goToDefinition',
  'goToDefinitionBack',
] as const;

export type ShortcutAction = (typeof SHORTCUT_ACTIONS)[number];

/**
 * 生效范围：`global` 由窗口级监听统一分发；`input` 只属于输入框自己的 keydown。
 *
 * <p>输入框动作绝不能进全局分发 —— 否则在输入框里按 Enter 会先被窗口监听吃掉一次，
 * 用户看到的要么是发两遍，要么是压根不换行。</p>
 */
export type ShortcutScope = 'global' | 'input';

/**
 * 绑定表：动作 id → 组合键文本。
 *
 * <p>键集合不限于内置动作 —— 插件动作（`plugin:<插件 id>:<动作 id>`）与内置动作共用同一张表，
 * 所以这里是开放字典而不是联合类型；未知键（插件停用期间）原样透传，重新启用即复原。</p>
 */
export type ShortcutMap = Record<string, string>;

/** 需要窗口级监听分发的动作：与 {@link SHORTCUT_SCOPES} 中的 `global` 一一对应。 */
export type GlobalShortcutAction =
  | 'toggleSidebar' | 'togglePreview' | 'toggleSettings' | 'newSession'
  | 'goToDefinition' | 'goToDefinitionBack';

export const SHORTCUT_SCOPES: Record<ShortcutAction, ShortcutScope> = {
  toggleSidebar: 'global',
  togglePreview: 'global',
  toggleSettings: 'global',
  newSession: 'global',
  sendMessage: 'input',
  insertNewline: 'input',
  interruptAndSend: 'input',
  goToDefinition: 'global',
  goToDefinitionBack: 'global',
};

/** 全局分发只走这几个动作；新增动作时若漏了这里，它会被静默当成输入框专用。 */
export const GLOBAL_SHORTCUT_ACTIONS = (Object.keys(SHORTCUT_SCOPES) as ShortcutAction[])
  .filter(action => SHORTCUT_SCOPES[action] === 'global') as GlobalShortcutAction[];

/** 默认绑定：与历史硬编码行为保持一致（预览面板原本就是 Ctrl+\）。 */
export const DEFAULT_SHORTCUTS: ShortcutMap = {
  toggleSidebar: 'Mod+B',
  togglePreview: 'Mod+\\',
  toggleSettings: 'Mod+,',
  newSession: 'Mod+N',
  sendMessage: 'Enter',
  insertNewline: 'Shift+Enter',
  interruptAndSend: 'Mod+Enter',
  // 预览面板源码跳转：Mod+B 已是侧边栏开关，跳转改用功能键
  goToDefinition: 'F12',
  goToDefinitionBack: 'Alt+ArrowLeft',
};

/** 内置动作的展示名（设置页优先用 i18n 文案，这里只是无文案时的兜底）。 */
const HOST_SHORTCUT_LABELS: Record<ShortcutAction, string> = {
  toggleSidebar: '收起/展开会话侧边栏',
  togglePreview: '显示/隐藏右侧预览框',
  toggleSettings: '打开/关闭设置页',
  newSession: '新建会话',
  sendMessage: '发送消息',
  insertNewline: '输入框换行',
  interruptAndSend: '打断当前执行并发送',
  goToDefinition: '跳转到定义',
  goToDefinitionBack: '返回上一处代码跳转',
};

/** 动作归属：`host` 表示宿主内置，其余值一律是插件 id。 */
export const HOST_SHORTCUT_OWNER = 'host';

/**
 * 动作描述符：快捷键系统的唯一动作真源。
 *
 * <p>没人"拥有"这张表的写入权 —— 内置动作与插件动作走同一个注册表
 * （{@link file://./../shortcuts/actionRegistry.ts}），设置页、冲突检测、
 * 窗口分发都只读它，因此新增动作（无论谁提的）都不需要改这三处的任何一处。</p>
 */
export interface ShortcutDescriptor {
  /** 动作 id：内置动作用固定名，插件动作用 `plugin:<插件 id>:<动作 id>`。 */
  readonly id: string;
  /** 展示名；设置页对内置动作会优先取 i18n 文案。 */
  readonly label: string;
  readonly owner: string;
  /** 归属展示名（插件名称），内置动作为空。 */
  readonly ownerLabel?: string;
  readonly scope: ShortcutScope;
  readonly defaultKeys: string;
  /** 应用失焦时也触发（仅 global 范围、仅桌面端）。 */
  readonly system?: boolean;
}

/** 内置动作描述符：与 {@link SHORTCUT_ACTIONS} / {@link SHORTCUT_SCOPES} / {@link DEFAULT_SHORTCUTS} 对齐。 */
export const HOST_SHORTCUT_DESCRIPTORS: readonly ShortcutDescriptor[] = SHORTCUT_ACTIONS.map(action => ({
  id: action,
  label: HOST_SHORTCUT_LABELS[action],
  owner: HOST_SHORTCUT_OWNER,
  scope: SHORTCUT_SCOPES[action],
  defaultKeys: DEFAULT_SHORTCUTS[action],
}));

const MODIFIER_TOKENS = new Set(['mod', 'ctrl', 'control', 'cmd', 'command', 'meta', '⌘', '⌃']);
const ALT_TOKENS = new Set(['alt', 'option', '⌥']);
const SHIFT_TOKENS = new Set(['shift', '⇧']);

/** 功能键：自带独立语义，不需要再配修饰键。 */
const FUNCTION_KEYS = [
  'F1', 'F2', 'F3', 'F4', 'F5', 'F6', 'F7', 'F8', 'F9', 'F10', 'F11', 'F12',
] as const;

/** 具名键：单个字符以外的键必须出现在这里，否则判为不可解析（防止把拼错的键名存进去）。 */
const NAMED_KEYS = [
  'Enter', 'Escape', 'Tab', 'Space', 'Backspace', 'Delete', 'Insert',
  'ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight', 'Home', 'End', 'PageUp', 'PageDown',
  ...FUNCTION_KEYS,
] as const;

const NAMED_KEY_BY_LOWER = new Map<string, string>(NAMED_KEYS.map(name => [name.toLowerCase(), name]));
const EVENT_MODIFIER_KEYS = new Set(['Control', 'Meta', 'Alt', 'Shift', 'CapsLock', 'Dead', 'Unidentified']);
/**
 * 键名归一化失败时按物理位置兜底。
 *
 * <p>中文输入法激活时 `event.key` 会变成 '、' 之类的字符，按 `key` 比就永远匹配不上；
 * 这些标点键在任意布局下位置固定，用 `code` 兜得住。字母键**不做**兜底 ——
 * 输入法处理中的 `key` 是 'Process'，用 code 兜会让 Ctrl+B 在打字时误触发。</p>
 */
const KEY_BY_CODE = new Map<string, string>([
  ['Backslash', '\\'], ['Comma', ','], ['Period', '.'], ['Slash', '/'], ['Semicolon', ';'],
  ['Quote', "'"], ['BracketLeft', '['], ['BracketRight', ']'], ['Backquote', '`'],
  ['Minus', '-'], ['Equal', '='], ['Space', 'Space'],
]);

export interface ShortcutBinding {
  mod: boolean;
  alt: boolean;
  shift: boolean;
  key: string;
}

/** 只取判定所需的字段，KeyboardEvent 与测试里的假事件都能直接传入。 */
export interface ShortcutKeyEvent {
  key: string;
  /** 物理键位，仅在 key 归一化失败时用于标点键兜底。 */
  code?: string;
  ctrlKey?: boolean;
  metaKey?: boolean;
  altKey?: boolean;
  shiftKey?: boolean;
}

/** 单个绑定的非法原因，由界面翻译成中文文案。 */
export type ShortcutProblem = 'empty' | 'unparsable' | 'needs-modifier';

export interface ShortcutConflict {
  /** 冲突的规范文本（展示用）。 */
  text: string;
  /** 抢同一个组合的动作 id（内置动作 id 与插件动作 id 同表比较）。 */
  actions: string[];
}

/** 归一化单个键名：字母统一大写，空格转 Space，具名键按规范名返回。 */
function normalizeKey(raw: string): string | null {
  if (!raw) return null;
  if (raw === ' ') return 'Space';
  if (raw.length === 1) return /[a-z]/i.test(raw) ? raw.toUpperCase() : raw;
  return NAMED_KEY_BY_LOWER.get(raw.toLowerCase()) ?? null;
}

/** 解析规范文本；无法解析返回 null（区别于「空」）。 */
export function parseShortcut(text: string | null | undefined): ShortcutBinding | null {
  const trimmed = (text ?? '').trim();
  if (!trimmed) return null;
  const tokens = trimmed.split('+');
  const keyToken = tokens.pop() ?? '';
  let mod = false;
  let alt = false;
  let shift = false;
  for (const token of tokens) {
    const word = token.trim().toLowerCase();
    if (MODIFIER_TOKENS.has(word)) mod = true;
    else if (ALT_TOKENS.has(word)) alt = true;
    else if (SHIFT_TOKENS.has(word)) shift = true;
    // 未知修饰键直接判不可解析：静默忽略会把「Ctrl+Alt+K」存成「Alt+K」这种假绑定
    else return null;
  }
  const key = normalizeKey(keyToken.trim());
  if (!key) return null;
  return { mod, alt, shift, key };
}

/** 组装规范文本（修饰键顺序固定：Mod → Alt → Shift → 键）。 */
export function formatBindingText(binding: ShortcutBinding): string {
  const parts: string[] = [];
  if (binding.mod) parts.push('Mod');
  if (binding.alt) parts.push('Alt');
  if (binding.shift) parts.push('Shift');
  parts.push(binding.key);
  return parts.join('+');
}

/** 把任意写法收敛成规范文本；不可解析返回 null。 */
export function canonicalShortcutText(text: string | null | undefined): string | null {
  const binding = parseShortcut(text);
  return binding ? formatBindingText(binding) : null;
}

/**
 * 从事件里取规范键名。
 *
 * <p>字母、数字与具名键以 `event.key` 为准（它们不会被输入法改写）；标点键优先按 `code`
 * 还原 —— 中文输入法激活时反斜杠会报成 '、'，只比 `key` 就永远匹配不上。
 * 字母键刻意**不**走 `code` 兜底：输入法处理中 `key` 是 'Process'，
 * 用 `code` 兜会让 Ctrl+B 在打字时误触发。</p>
 */
function resolveEventKey(event: ShortcutKeyEvent): string | null {
  const direct = normalizeKey(event.key);
  if (direct && (direct.length > 1 || /[A-Za-z0-9]/.test(direct))) return direct;
  const fallback = event.code ? KEY_BY_CODE.get(event.code) ?? null : null;
  return fallback ?? direct;
}

/** 从按键事件反推规范文本：只按下修饰键时返回 null（那不是一个组合键）。 */
export function shortcutFromEvent(event: ShortcutKeyEvent): string | null {
  if (!event.key || EVENT_MODIFIER_KEYS.has(event.key)) return null;
  const key = resolveEventKey(event);
  if (!key) return null;
  return formatBindingText({
    mod: Boolean(event.ctrlKey || event.metaKey),
    alt: Boolean(event.altKey),
    shift: Boolean(event.shiftKey),
    key,
  });
}

/**
 * 校验一个绑定是否可用。
 *
 * <p>除输入框里的 Enter 与功能键之外，一律要求带 Mod 或 Alt：Shift+字母 在输入框里就是「打个大写」，
 * 允许它等于把正常输入当成快捷键。Shift 不算命令修饰键。</p>
 */
export function validateShortcutText(text: string | null | undefined, scope: ShortcutScope): ShortcutProblem | null {
  if (!(text ?? '').trim()) return 'empty';
  const binding = parseShortcut(text);
  if (!binding) return 'unparsable';
  if (binding.mod || binding.alt) return null;
  if (binding.key === 'Enter' && scope === 'input') return null;
  if ((FUNCTION_KEYS as readonly string[]).includes(binding.key)) return null;
  return 'needs-modifier';
}

/** 事件是否命中某个绑定文本。 */
export function matchesShortcut(event: ShortcutKeyEvent, text: string | null | undefined): boolean {
  const binding = parseShortcut(text);
  if (!binding) return false;
  return shortcutFromEvent(event) === formatBindingText(binding);
}

/**
 * 找出绑到同一个组合的多个动作。
 *
 * <p>先归一化再比：`Mod+Shift+K` 与 `shift+mod+k` 是同一个键，不归一的话用户在界面上
 * 两次输入看起来不同、实际互相覆盖，设置页会给出「没问题」的假绿灯。</p>
 */
export function findShortcutConflicts(
  map: Partial<Record<string, string>> | null | undefined,
  descriptors: readonly ShortcutDescriptor[] = HOST_SHORTCUT_DESCRIPTORS,
): ShortcutConflict[] {
  const byText = new Map<string, string[]>();
  for (const descriptor of descriptors) {
    const text = canonicalShortcutText(map?.[descriptor.id]);
    if (!text) continue;
    const actions = byText.get(text);
    if (actions) actions.push(descriptor.id);
    else byText.set(text, [descriptor.id]);
  }
  const conflicts: ShortcutConflict[] = [];
  byText.forEach((actions, text) => {
    if (actions.length > 1) conflicts.push({ text, actions });
  });
  return conflicts;
}

/**
 * 把后端下发的原始映射收敛成一份完整绑定表。
 *
 * <p>已声明动作的缺项、非法项一律回落其默认值：老档没有这个字段、或键名拼错时，
 * 界面与运行时都必须还能用，而不是「快捷键集体失灵」。**未声明的键原样保留** ——
 * 那是已停用插件的绑定，透传才能让插件重新启用时立刻复原用户改过的键。</p>
 */
export function normalizeShortcutMap(
  raw: Partial<Record<string, string>> | null | undefined,
  descriptors: readonly ShortcutDescriptor[] = HOST_SHORTCUT_DESCRIPTORS,
): ShortcutMap {
  const normalized: ShortcutMap = {};
  const declared = new Set(descriptors.map(descriptor => descriptor.id));
  for (const [id, text] of Object.entries(raw ?? {})) {
    if (declared.has(id)) continue;
    const canonical = canonicalShortcutText(text);
    if (canonical) normalized[id] = canonical;
  }
  for (const descriptor of descriptors) {
    const text = canonicalShortcutText(raw?.[descriptor.id]);
    normalized[descriptor.id] = text && !validateShortcutText(text, descriptor.scope)
      ? text
      : descriptor.defaultKeys;
  }
  return normalized;
}

/** 展示文案：macOS 用符号，其它平台用 Ctrl / Alt / Shift 全称。 */
export function formatShortcutLabel(text: string | null | undefined, platform?: string): string {
  const binding = parseShortcut(text);
  if (!binding) return '';
  const isMac = platform === 'darwin';
  const parts: string[] = [];
  if (binding.mod) parts.push(isMac ? '⌘' : 'Ctrl');
  if (binding.alt) parts.push(isMac ? '⌥' : 'Alt');
  if (binding.shift) parts.push(isMac ? '⇧' : 'Shift');
  parts.push(binding.key === 'Space' ? 'Space' : binding.key);
  return parts.join('+');
}
