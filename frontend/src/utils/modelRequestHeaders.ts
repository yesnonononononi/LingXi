/**
 * 模型与提供商「自定义请求头」的编辑行模型与提交校验。
 *
 * <p>页面不让用户手写 {@code {{sessionId}}} 这类占位符：动态变量由变量菜单插入，用户只选
 * 「会话 ID / 根会话 ID / 执行 ID」。这里负责把编辑行翻译成交给后端的映射、校验名称与取值，
 * 并识别「后端回显的脱敏值」——原样回传即表示不动库中原值。</p>
 */
import {MODEL_HEADER_MASKED_VALUE} from '../types/chat';

/** 可插入的动态变量；运行期由宿主按本次执行填入，界面只给中文标签。 */
export const HEADER_VARIABLE_TOKENS = ['sessionId', 'rootSessionId', 'executionId'] as const;

/** 动态变量名。 */
export type HeaderVariableToken = (typeof HEADER_VARIABLE_TOKENS)[number];

/** RFC 9110 field-name 的 token 字符集，与后端 ModelHeaders 校验同源。 */
const HEADER_NAME_PATTERN = /^[!#$%&'*+\-.^_`|~0-9A-Za-z]+$/;

/** 由 HTTP 序列化器自己管理的头：配置了只会破坏请求，后端直接拒绝。 */
const RESERVED_HEADER_NAMES = new Set(['host', 'content-length', 'transfer-encoding', 'connection', 'content-type']);

/** 与后端一致的占位符语法；每次现建实例，避免共享正则的 lastIndex 残留。 */
const placeholderPattern = () => /\{\{\s*([a-zA-Z0-9_]+)\s*\}\}/g;

/** 提交校验的失败原因；文案由调用方按 code 取 i18n，模块本身不依赖语言。 */
export type ModelHeaderErrorCode =
  | 'nameFormat'
  | 'nameReserved'
  | 'nameDuplicate'
  | 'valueRequired'
  | 'valueControlChar'
  | 'variableUnknown';

/** 失败原因附带的定位信息：出问题的头名，或不被支持的变量名。 */
export interface ModelHeaderErrorDetails {
  name?: string;
  variable?: string;
}

/** 请求头行校验失败；调用方捕获后按 {@link code} 显示文案。 */
export class ModelHeaderError extends Error {
  readonly code: ModelHeaderErrorCode;
  readonly details: ModelHeaderErrorDetails;

  constructor(code: ModelHeaderErrorCode, details: ModelHeaderErrorDetails = {}) {
    super(details.name ? `${code}: ${details.name}` : code);
    this.name = 'ModelHeaderError';
    this.code = code;
    this.details = details;
  }
}

/** 每个失败原因对应的 i18n 文案 key；集中一处，新增 code 时不会漏翻。 */
export const HEADER_ERROR_MESSAGE_KEYS: Record<ModelHeaderErrorCode, string> = {
  nameFormat: 'settings.models.headerErrNameFormat',
  nameReserved: 'settings.models.headerErrNameReserved',
  nameDuplicate: 'settings.models.headerErrNameDuplicate',
  valueRequired: 'settings.models.headerErrValueRequired',
  valueControlChar: 'settings.models.headerErrValueControlChar',
  variableUnknown: 'settings.models.headerErrVariableUnknown',
};

/** 一行编辑态请求头：名称、值与「是否屏蔽提供商同名头」（仅模型表单可用）。 */
export interface ModelHeaderRow {
  name: string;
  value: string;
  /** 模型侧：显式屏蔽提供商继承的同名头，提交空串。 */
  suppressed: boolean;
}

/** 后端回显的脱敏值：界面不出示字面量，未改动时原样回传。 */
export function isMaskedHeaderValue(value: string | null | undefined): boolean {
  return value === MODEL_HEADER_MASKED_VALUE;
}

/**
 * 把接口返回的请求头映射铺成编辑行。
 *
 * <p>空串在模型侧是「屏蔽提供商同名头」的语义，因此开启 allowSuppress 时还原成
 * {@link ModelHeaderRow.suppressed} 开关，而不是让用户对着一行空值猜它的意思；提供商侧不允许这条语义，
 * 空值就如实显示为空值，交给用户补上。</p>
 *
 * @param headers 接口返回的请求头（可能为空）
 * @param options allowSuppress：是否把空串认作屏蔽开关（仅模型表单为真）
 * @returns 编辑行列表
 */
export function rowsFromHeaders(
  headers?: Record<string, string> | null,
  options: { allowSuppress?: boolean } = {},
): ModelHeaderRow[] {
  if (!headers) return [];
  const allowSuppress = options.allowSuppress === true;
  return Object.entries(headers).map(([name, value]) => ({
    name,
    value: value ?? '',
    suppressed: allowSuppress && value === '',
  }));
}

/**
 * 统计值里实际出现的动态变量（去重，按出现顺序）。
 *
 * @param value 请求头取值
 * @returns 变量名列表；不含变量时为空数组
 */
export function variablesIn(value: string): HeaderVariableToken[] {
  const found: HeaderVariableToken[] = [];
  if (!value) return found;
  for (const match of value.matchAll(placeholderPattern())) {
    const token = match[1] as HeaderVariableToken;
    if (HEADER_VARIABLE_TOKENS.includes(token) && !found.includes(token)) {
      found.push(token);
    }
  }
  return found;
}

/**
 * 在光标处插入一个动态变量占位符；脱敏回显值视为空白，编辑即替换。
 *
 * @param value 当前取值
 * @param token 要插入的变量
 * @param caret 光标位置；缺省或非法时追加到末尾
 * @returns 新取值与插入后的光标位置
 */
export function insertHeaderVariable(
  value: string,
  token: HeaderVariableToken,
  caret?: number | null,
): { value: string; caret: number } {
  const base = isMaskedHeaderValue(value) ? '' : (value ?? '');
  const placeholder = `{{${token}}}`;
  const at = caret === null || caret === undefined || caret < 0 ? base.length : Math.min(caret, base.length);
  return {
    value: base.slice(0, at) + placeholder + base.slice(at),
    caret: at + placeholder.length,
  };
}

/**
 * 把编辑行校验并压成提交给后端的请求头映射。
 *
 * <p>整行为空的行直接忽略（用户加了行又没填）；名称按 token 规则与保留头校验，重复按大小写
 * 不敏感判定；模型表单里打开了屏蔽开关的行提交空串，提供商表单则要求值必填。</p>
 *
 * @param rows 编辑行
 * @param options allowSuppress：是否允许「屏蔽提供商同名头」（仅模型表单为真）
 * @returns 请求头映射；未填任何有效行时为空对象
 * @throws ModelHeaderError 名称、取值或重复项不合规
 */
export function rowsToHeaders(rows: ModelHeaderRow[], options: { allowSuppress?: boolean } = {}): Record<string, string> {
  const allowSuppress = options.allowSuppress === true;
  const headers: Record<string, string> = {};
  const seen = new Map<string, string>();
  for (const row of rows) {
    const name = (row.name ?? '').trim();
    const value = (row.value ?? '').trim();
    const suppressed = allowSuppress && row.suppressed;
    if (!name && !value && !suppressed) continue;
    validateHeaderName(name);
    const key = name.toLowerCase();
    const previous = seen.get(key);
    if (previous !== undefined) {
      throw new ModelHeaderError('nameDuplicate', {name: previous});
    }
    if (suppressed) {
      seen.set(key, name);
      headers[name] = '';
      continue;
    }
    if (!value) {
      throw new ModelHeaderError('valueRequired', {name});
    }
    validateHeaderValue(name, value);
    seen.set(key, name);
    headers[name] = value;
  }
  return headers;
}

function validateHeaderName(name: string): void {
  if (!name || !HEADER_NAME_PATTERN.test(name)) {
    throw new ModelHeaderError('nameFormat', {name});
  }
  if (RESERVED_HEADER_NAMES.has(name.toLowerCase())) {
    throw new ModelHeaderError('nameReserved', {name});
  }
}

function validateHeaderValue(name: string, value: string): void {
  if (/[\r\n\0]/.test(value)) {
    throw new ModelHeaderError('valueControlChar', {name});
  }
  for (const match of value.matchAll(placeholderPattern())) {
    const token = match[1];
    if (!HEADER_VARIABLE_TOKENS.includes(token as HeaderVariableToken)) {
      throw new ModelHeaderError('variableUnknown', {name, variable: token});
    }
  }
}
