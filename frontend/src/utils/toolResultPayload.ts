/**
 * 工具结果载荷解析（渲染桥接层的「载荷层」）。
 *
 * <p>职责只有一个：把 {@link ToolCallTrace.result} 那串原始文本解成
 * 「可读正文 + 解析出的对象 + 是否被截断」，让渲染器只关心怎么画。</p>
 *
 * <p>三条硬约束（来自后端逐工具实测，见 `.lingxi/design/tool-result-inventory.md`）：</p>
 * <ol>
 *   <li>成功 / 失败**不看形状**：`read_image` 失败也是 JSON，`edit_file` 失败却是纯文本，
 *       状态一律由 `tool.status` 判定，本模块不参与；</li>
 *   <li>每个工具都有 `maxOutput`，框架只保头部并追加 `[OUTPUT_TRUNCATED]` 标记，
 *       JSON 会被截在半个对象上 —— 这是预期降级，**不能**当成畸形 JSON 刷告警；</li>
 *   <li>非 JSON 文本原样保留，绝不臆断成对象。</li>
 * </ol>
 */
import type {ToolCallTrace} from '../types/chat';
import {parseJsonSafe} from './json';
import {unwrapToolResultEnvelope} from './toolMeta';
import {isToolInProgress} from './toolRowUi';

/** 框架截断标记：`...[OUTPUT_TRUNCATED]...` 或命令输出里的 `[OUTPUT_TRUNCATED] 命令输出超过…`。 */
const TRUNCATION_MARK = /\[OUTPUT_TRUNCATED\]/;

export interface ToolResultPayload {
  /** 信封解包后的可读正文：兜底渲染与「复制」共用同一份，避免两处口径。 */
  text: string;
  /** 解析成功的结果对象；纯文本、畸形 JSON、被截断的 JSON 一律为 null。 */
  json: Record<string, unknown> | null;
  /** 输出是否被框架按 `maxOutput` 截断：界面要显式告知，且此场景不算畸形。 */
  truncated: boolean;
}

/**
 * 解析一次工具结果。
 *
 * @param tool 工具调用轨迹（只读 `result`）
 * @returns 载荷；`result` 为空时给空正文与 null 对象
 */
export function resolveToolResultPayload(tool: Pick<ToolCallTrace, 'result'>): ToolResultPayload {
  const text = unwrapToolResultEnvelope(tool.result);
  const truncated = TRUNCATION_MARK.test(text);
  return {text, json: parseResultObject(text, truncated), truncated};
}

/**
 * 展示用的工具轨迹：运行中的前台命令把 `liveOutput` 当结果文本。
 *
 * <p>直通命令终态前 `result` 为空，审批命令 T1 会写入空 stdout 占位信封（`result` 非空），
 * 所以进行中阶段必须优先看 `liveOutput`；终态到达后 `liveOutput` 被清空，自动切回权威全文。</p>
 *
 * <p>结果区与详情头部（复制输出）共用这一条口径：两边各判一次就会出现
 * 「界面上有输出、复制出来是空的」。</p>
 *
 * @param tool 工具调用轨迹
 * @returns 未命中活输出时原对象；命中时给一份 `result` 被替换的副本
 */
export function resolveDisplayTool(tool: ToolCallTrace): ToolCallTrace {
  return tool.liveOutput && (isToolInProgress(tool.status) || !tool.result)
    ? {...tool, result: tool.liveOutput}
    : tool;
}

/** 解析结果对象：只有以 `{` 开头的文本才值得尝试，截断场景失败即静默降级。 */
function parseResultObject(text: string, truncated: boolean): Record<string, unknown> | null {
  const trimmed = text.trim();
  if (!trimmed.startsWith('{')) return null;
  if (truncated) return null;
  const parsed = parseJsonSafe<unknown>(trimmed, null, 'toolResult');
  return isPlainObject(parsed) ? parsed : null;
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}

/** 命令回执尾部的框架后缀：`Exiting code :N`；其后可跟一段括号语义说明（外壳退出码非命令成败）。 */
const EXIT_CODE_SUFFIX = /\s*Exiting code\s*:\s*(-?\d+)(?:\s*\([^()\n]*\))?\s*$/;

/**
 * 剥掉命令回执尾部的 {@code Exiting code :N} 及其语义说明。
 *
 * <p>退出码改为结构化字段（{@code tool.exitCode}）后，正文里再留这行就是重复噪音；
 * 但它**只可能出现在末尾**，正文中间出现的同名文本属于命令自己的输出，必须原样保留。</p>
 *
 * @param text 命令回执正文
 * @returns 去掉尾部后缀的正文
 */
export function stripExitCodeSuffix(text: string): string {
  return text.replace(EXIT_CODE_SUFFIX, '');
}
