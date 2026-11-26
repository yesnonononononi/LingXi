/**
 * 按键名归一：DOM / Playwright 词表 → Electron sendInputEvent 的 keyCode 词表。
 *
 *实测结论（2026-11-19，内置浏览器真机探针）：`sendInputEvent` 只认 Electron
 * accelerator 词表。`Escape`/`Tab`/`Backspace`/单字符两套词表同名所以碰巧可用，
 * `ArrowDown` 这类 DOM 名会派发出一个 key 为空、keyCode 为 0 的事件——页面收得到、
 * 但等于没按，且工具返回 ok。所以这里必须显式翻译，未知键名直接报错而不是放行。
 *
 * 另一套词表是 CDP（{@link toCdpKeyEvents}）：面板收起、原生视图不可见时
 * `sendInputEvent` 会被 Chromium 吞掉，只能走 `Input.dispatchKeyEvent`。
 */

const {TOOL_ERROR, toolError} = require('./errors.cjs');

/** DOM 键名 → Electron keyCode。只收录两套词表真的不同的名字。 */
const KEY_ALIASES = Object.freeze({
  ArrowUp: 'Up',
  ArrowDown: 'Down',
  ArrowLeft: 'Left',
  ArrowRight: 'Right',
  // Electron 的 accelerator 词表里是 Return；实测旧实现一直用这个映射，保持一致
  Enter: 'Return',
  Space: 'Space',
  Esc: 'Escape',
  Del: 'Delete',
});

/** Electron 原生认得的具名键（大小写不敏感比较）。 */
// 不收 Enter：它走 KEY_ALIASES 翻成 Return，收进来会让小写 enter 命中这里而绕过映射
const ELECTRON_NAMED_KEYS = Object.freeze([
  'Tab', 'Backspace', 'Delete', 'Insert', 'Return', 'Escape',
  'Up', 'Down', 'Left', 'Right', 'Home', 'End', 'PageUp', 'PageDown',
  'Space', 'Capslock', 'Numlock', 'Scrolllock', 'Printscreen',
  'VolumeUp', 'VolumeDown', 'VolumeMute',
  'MediaNextTrack', 'MediaPreviousTrack', 'MediaStop', 'MediaPlayPause',
  ...Array.from({length: 24}, (_item, index) => `F${index + 1}`),
]);

/** 修饰键别名 → Electron modifiers 取值。 */
const MODIFIER_ALIASES = Object.freeze({
  ctrl: 'control',
  control: 'control',
  shift: 'shift',
  alt: 'alt',
  option: 'alt',
  meta: 'meta',
  command: 'meta',
  cmd: 'meta',
});

const NAMED_KEY_LOOKUP = new Map(ELECTRON_NAMED_KEYS.map(key => [key.toLowerCase(), key]));

/**
 * 把模型给的键名翻译成 Electron keyCode。
 *
 * @param key 模型传入的键名，如 ArrowDown / Enter / a
 * @returns Electron 认得的 keyCode
 * @throws ToolError 键名为空或不在任何一套词表里
 */
function toInputKeyCode(key) {
  const raw = typeof key === 'string' ? key.trim() : '';
  if (!raw) {
    throw toolError(TOOL_ERROR.INVALID_ARGUMENT, 'key 不能为空');
  }
  if (KEY_ALIASES[raw]) return KEY_ALIASES[raw];
  if (raw.length === 1) return raw;
  const named = NAMED_KEY_LOOKUP.get(raw.toLowerCase());
  if (named) return named;
  if (KEY_ALIASES[canonicalize(raw)]) return KEY_ALIASES[canonicalize(raw)];
  throw toolError(
    TOOL_ERROR.UNSUPPORTED_KEY,
    `不支持的按键: ${raw}。方向键写 ArrowUp/ArrowDown/ArrowLeft/ArrowRight，`
      + '其余写 Tab、Enter、Escape、Backspace、Delete、Home、End、F1~F24 或单个字符',
  );
}

/** 把 arrowdown / arrow_down 之类的写法折回 ArrowDown。 */
function canonicalize(raw) {
  const lowered = raw.toLowerCase();
  for (const alias of Object.keys(KEY_ALIASES)) {
    if (alias.toLowerCase() === lowered) return alias;
  }
  return '';
}

/**
 * 归一修饰键列表：别名折成 Electron 取值，未知修饰键直接报错。
 *
 * @param modifiers 模型传入的字符串数组
 * @returns Electron modifiers 数组
 */
function normalizeModifiers(modifiers) {
  if (!Array.isArray(modifiers)) return [];
  const result = [];
  for (const item of modifiers) {
    const raw = typeof item === 'string' ? item.trim().toLowerCase() : '';
    if (!raw) continue;
    const normalized = MODIFIER_ALIASES[raw];
    if (!normalized) {
      throw toolError(
        TOOL_ERROR.UNSUPPORTED_KEY,
        `不支持的修饰键: ${item}。可用 control / shift / alt / meta`,
      );
    }
    if (!result.includes(normalized)) result.push(normalized);
  }
  return result;
}

/** DOM 具名键 → CDP 需要的 key/code/虚拟键码（Enter 与 Space 带文本）。 */
const CDP_NAMED_KEYS = Object.freeze(Object.assign(Object.fromEntries(
  Array.from({length: 24}, (_item, index) => {
    const name = `F${index + 1}`;
    return [name, {key: name, code: name, vk: 112 + index}];
  }),
), {
  Tab: {key: 'Tab', code: 'Tab', vk: 9},
  Enter: {key: 'Enter', code: 'Enter', vk: 13, text: '\r'},
  Escape: {key: 'Escape', code: 'Escape', vk: 27},
  Backspace: {key: 'Backspace', code: 'Backspace', vk: 8},
  Delete: {key: 'Delete', code: 'Delete', vk: 46},
  Insert: {key: 'Insert', code: 'Insert', vk: 45},
  Home: {key: 'Home', code: 'Home', vk: 36},
  End: {key: 'End', code: 'End', vk: 35},
  PageUp: {key: 'PageUp', code: 'PageUp', vk: 33},
  PageDown: {key: 'PageDown', code: 'PageDown', vk: 34},
  ArrowUp: {key: 'ArrowUp', code: 'ArrowUp', vk: 38},
  ArrowDown: {key: 'ArrowDown', code: 'ArrowDown', vk: 40},
  ArrowLeft: {key: 'ArrowLeft', code: 'ArrowLeft', vk: 37},
  ArrowRight: {key: 'ArrowRight', code: 'ArrowRight', vk: 39},
  Space: {key: ' ', code: 'Space', vk: 32, text: ' '},
}));

/** 小写写法 → DOM 具名键。两套词表（DOM / Electron）都收，模型怎么写都落到同一个键。 */
const CDP_KEY_NAMES = new Map([
  ['enter', 'Enter'], ['return', 'Enter'],
  ['tab', 'Tab'],
  ['escape', 'Escape'], ['esc', 'Escape'],
  ['backspace', 'Backspace'],
  ['delete', 'Delete'], ['del', 'Delete'], ['insert', 'Insert'],
  ['home', 'Home'], ['end', 'End'],
  ['pageup', 'PageUp'], ['pagedown', 'PageDown'],
  ['arrowup', 'ArrowUp'], ['up', 'ArrowUp'],
  ['arrowdown', 'ArrowDown'], ['down', 'ArrowDown'],
  ['arrowleft', 'ArrowLeft'], ['left', 'ArrowLeft'],
  ['arrowright', 'ArrowRight'], ['right', 'ArrowRight'],
  ['space', 'Space'], ['spacebar', 'Space'],
  ...Array.from({length: 24}, (_item, index) => [`f${index + 1}`, `F${index + 1}`]),
]);

/** CDP 修饰键是位掩码，不是 Electron 的字符串数组。 */
const CDP_MODIFIER_BITS = Object.freeze({alt: 1, control: 2, meta: 4, shift: 8});

/** 单字符键：字母与数字给准确的 code，其余标点只保证文本能打出来。 */
function describeChar(char) {
  if (/[a-z]/i.test(char)) {
    const upper = char.toUpperCase();
    return {key: char, code: `Key${upper}`, vk: upper.charCodeAt(0), text: char};
  }
  if (/[0-9]/.test(char)) return {key: char, code: `Digit${char}`, vk: char.charCodeAt(0), text: char};
  return {key: char, code: '', vk: char.toUpperCase().charCodeAt(0), text: char};
}

function toCdpKeyDescriptor(key) {
  const raw = typeof key === 'string' ? key.trim() : '';
  if (!raw) throw toolError(TOOL_ERROR.INVALID_ARGUMENT, 'key 不能为空');
  if (raw.length === 1) return describeChar(raw);
  const domName = CDP_KEY_NAMES.get(raw.toLowerCase());
  if (!domName) {
    throw toolError(
      TOOL_ERROR.UNSUPPORTED_KEY,
      `不支持的按键: ${raw}。方向键写 ArrowUp/ArrowDown/ArrowLeft/ArrowRight，`
        + '其余写 Tab、Enter、Escape、Backspace、Delete、Home、End、F1~F24 或单个字符',
    );
  }
  return CDP_NAMED_KEYS[domName];
}

/**
 * 把按键翻成一组 CDP 事件（keyDown → 可选的 char → keyUp）。
 *
 * <p>页面认的是事件序列：带文本的键必须给 keyDown 带 text 再补一条 char，否则输入框拿不到字符；
 * 带 control/meta 的组合键按 Chromium 的习惯不产生文本。</p>
 *
 * @param key 模型传入的键名
 * @param modifiers Electron 词表的修饰键数组（{@link normalizeModifiers} 的返回值）
 * @returns Input.dispatchKeyEvent 的参数数组，按顺序发送
 */
function toCdpKeyEvents(key, modifiers) {
  const descriptor = toCdpKeyDescriptor(key);
  let mask = 0;
  for (const item of Array.isArray(modifiers) ? modifiers : []) {
    mask |= CDP_MODIFIER_BITS[item] ?? 0;
  }
  const base = {
    key: descriptor.key,
    code: descriptor.code,
    windowsVirtualKeyCode: descriptor.vk,
    nativeVirtualKeyCode: descriptor.vk,
    modifiers: mask,
  };
  const events = [{type: 'keyDown', ...base}];
  if (descriptor.text && !(mask & (CDP_MODIFIER_BITS.control | CDP_MODIFIER_BITS.meta))) {
    events[0].text = descriptor.text;
    events[0].unmodifiedText = descriptor.text;
    events.push({type: 'char', ...base, text: descriptor.text, unmodifiedText: descriptor.text});
  }
  events.push({type: 'keyUp', ...base});
  return events;
}

module.exports = {
  KEY_ALIASES,
  MODIFIER_ALIASES,
  ELECTRON_NAMED_KEYS,
  toInputKeyCode,
  normalizeModifiers,
  toCdpKeyDescriptor,
  toCdpKeyEvents,
};
