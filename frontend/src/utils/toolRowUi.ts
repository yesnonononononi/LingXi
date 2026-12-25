/**
 * 工具行（以及思考标题）的纯展示逻辑。
 *
 * <p>这些函数原来内联在 520 行的 `ProcessDetails.vue` 里，既无法单测、又和模板耦合。
 * 外提后：`ToolCallRenderer` 只做「读 props + 绑模板」，判定规则全部可被
 * `tests/toolRowUi.test.ts` 直接断言（不编译 SFC）。</p>
 *
 * <p>铁律：本模块只做展示派生，不判断「过程是否结束」—— 呈现模式判据唯一一处定义在
 * `processSegments.resolveProcessSegmentMode`。</p>
 */
import type {ChatMessage, ToolCallTrace} from '../types/chat';
import {t} from '../i18n';
import {extractLastSegment} from './path';
import {AgentToolName} from './toolNames';
import type {ToolMeta} from './toolMeta';
import {hasFilePathTarget, isFileMutationTool, isReadFileTool, resolveToolMeta, TOOL_CATEGORY} from './toolMeta';
import {parseToolDiff} from './toolDiff';

/** 工具行的头部元信息（分类 / 目标 / 行范围 / 描述 / 命令 / 详情）。 */
export interface ToolRowMeta extends ToolMeta {
  /** 头部展示的目标文本：文件类工具只显文件名，其余工具原样展示。 */
  targetText: string;
  /** 目标的全量文本（文件类工具即完整路径），只进 tooltip。 */
  targetTitle: string;
  /** 详情栏展示的一行摘要：命令工具取命令行，其余取描述。 */
  detail: string;
}

/** 增删行统计；`undefined` 表示该侧没有数据（模板据此决定是否渲染）。 */
export interface ToolRowDiffStat {
  plusLines?: number;
  minusLines?: number;
}

/**
 * 头部 diff 的展示口径：0 侧不单独出现，两侧都为 0 就整块不显示。
 *
 * <p>唯一实现：主过程行（`ToolCallRenderer`）与子会话抽屉（`SubSessionDetailDrawer`）都用它 ——
 * 同一份数据两处长成两个样子，用户只会以为是两套统计。</p>
 *
 * <p>口径：`+0 -3` 里那个 0 是噪音，只留真实的一侧；两侧都是 0 说明这次编辑没有改到行，
 * 用 `+0 −0` 表达「什么都没发生」不如不显示。</p>
 *
 * @param stat 已解析出的增删行数（`null` 表示不是编辑工具或没有可用数据）
 */
export function visibleDiffSides(stat: ToolRowDiffStat | null): ToolRowDiffStat | null {
  if (!stat) return null;
  if (stat.plusLines === 0 && stat.minusLines === 0) return null;
  return {
    plusLines: stat.plusLines === 0 ? undefined : stat.plusLines,
    minusLines: stat.minusLines === 0 ? undefined : stat.minusLines,
  };
}

/**
 * 解析工具行的头部元信息。
 *
 * <p>目标文本分两路：文件类工具（读 / 写 / 删 / 图）只显文件名，完整路径进 tooltip ——
 * 深目录路径会把整行挤成「…/Su…」，用户既看不出是哪个文件，也点不到预览；
 * 其余工具的 target 本身就是一个短值（搜索关键词、记忆篇名、MCP 工具名、任务名），原样展示。</p>
 *
 * @param tool 工具调用轨迹
 */
export function resolveToolRowMeta(tool: ToolCallTrace): ToolRowMeta {
  if (tool.isExternal) {
    return {
      category: TOOL_CATEGORY.DEFAULT,
      target: '',
      description: '',
      command: '',
      lineRange: '',
      targetText: '',
      targetTitle: '',
      detail: '',
    };
  }
  const meta = resolveToolMeta({ toolName: tool.toolName, args: tool.args ?? tool.query });
  const detail = tool.toolName === AgentToolName.ExecuteCommand ? meta.command : meta.description;
  const target = cleanDisplayPath(meta.target);
  const targetText = hasFilePathTarget(tool.toolName) ? extractLastSegment(target) : target;
  // 只有被截短的才给 tooltip：hover 显示与眼前一模一样的字符串是纯噪音。
  return {
    ...meta,
    targetText,
    targetTitle: target === targetText ? '' : target,
    detail,
  };
}

/**
 * 工具行的增删行统计。
 *
 * <p>统一走 `utils/toolDiff.ts` 的 `parseToolDiff`（收敛原因见该模块头注释）；
 * 这里只把「未知（null）」适配成模板约定的 `null`，UI 输出不变。</p>
 *
 * @param tool 工具调用轨迹
 * @param fileEdits 消息上的权威编辑记录（`parseToolDiff` 的最后一路数据源）
 */
export function resolveToolRowDiff(
  tool: ToolCallTrace,
  fileEdits?: ChatMessage['fileEdits']
): ToolRowDiffStat | null {
  if (tool.isExternal) return null;
  const target = resolveToolMeta({ toolName: tool.toolName, args: tool.args ?? tool.query }).target;
  const stat = parseToolDiff({
    toolName: tool.toolName,
    category: tool.category,
    plusLines: tool.plusLines,
    minusLines: tool.minusLines,
    result: tool.result,
    description: tool.description,
    target,
    fileEdits,
    context: `toolCall ${tool.id}`,
  });
  if (!stat) return null;
  return {
    plusLines: stat.plusLines ?? undefined,
    minusLines: stat.minusLines ?? undefined,
  };
}

/**
 * 工具执行状态 → 文字标签。
 *
 * <p>成功态不挂任何标记（那是常态），只有需要用户注意的非成功态才返回标签，模板不渲染 null。</p>
 *
 * <p>契约 §2.3：`pending`（挂起待人工决策）与 `unknown`（状态未知）**不得**显示为成功或失败。</p>
 *
 * @param status 工具状态
 */
export interface ToolStatusText {
  /** 展示文案 */
  label: string;
  /** 语义色文字类 */
  toneClass: string;
}

export function toolStatusText(status?: string): ToolStatusText | null {
  switch (status) {
    case 'calling':
      return {label: t('chat.message.toolStatus.calling'), toneClass: 'lx-sweep-text'};
    case 'pending':
      return {label: t('chat.message.toolStatus.pending'), toneClass: 'text-lx-warning'};
    case 'failed':
      return {label: t('chat.message.toolStatus.failed'), toneClass: 'text-lx-danger'};
    case 'unknown':
      return {label: t('chat.message.toolStatus.unknown'), toneClass: 'text-lx-muted'};
    default:
      return null;
  }
}

/** 是否处于「进行中」（已请求 / 挂起待决断）——用于展示执行中占位。 */
export function isToolInProgress(status?: string): boolean {
  return status === 'calling' || status === 'pending';
}

/**
 * 这次调用是否真的产出了结果（改动已落盘 / 文件已删除）。
 *
 * <p><b>为什么展示层要单独判一次</b>：编辑类工具的正文与行号都是从**入参**推出来的，
 * 而入参只说明「打算怎么改」：定位不唯一、类型缺失、越界拒绝、审批被驳回时一行都没写。
 * 照着参数画 diff 等于告诉用户文件变了 —— 这是编数据，与同一张卡片头部已按状态清空的
 * `+N −M` 也自相矛盾。判定只有这一处，头部与正文共用。</p>
 *
 * <p>`unknown` 不算：它是「没有结论」，不是「成功」。</p>
 *
 * @param status 工具状态
 */
export function isMutationApplied(status?: string): boolean {
  return status === 'success';
}

/**
 * 该工具是否有可展开的详情。
 *
 * <p>读文件没有：头部一行已给全（读了哪个文件），展开拿不到头部没有的信息，
 * 只会把「路径 + 状态」重复一遍。其余工具（命令、编辑、检索等）保留详情。</p>
 *
 * <p>编辑类工具在**未终结**时也不给展开：它的详情是「按参数渲染出来的 diff」，参数还在流式
 * 生成时展开看到的是半截内容 —— 那份改动还没发生，展示出来就是假信息。</p>
 */
export function canExpandToolRow(toolName?: string, status?: string, isExternal?: boolean): boolean {
  if (!toolName) return false;
  if (isExternal) return true;
  if (isFileMutationTool(toolName) && isToolInProgress(status)) return false;
  return !isReadFileTool(toolName);
}

/**
 * 头部行的交互样式：能展开时才是按钮，读文件这类没有详情的行不该有「可点」的视觉暗示。
 *
 * <p>样式集中在此的理由同 {@link toolStatusText}：模板里只保留一次类绑定，避免分支散落。</p>
 */
export function toolRowHeaderClass(tool: ToolCallTrace, dark: boolean): string[] {
  const base = dark ? 'text-lx-secondary' : 'text-lx-tertiary';
  if (!canExpandToolRow(tool.toolName, tool.status, tool.isExternal)) return [base, 'cursor-default'];
  return [base, 'cursor-pointer hover:text-lx-primary'];
}

/**
 * 外部 ACP 工具的原始入参/结果文本格式化：合法 JSON 对象或数组做缩进排版，
 * 避免单行压缩 JSON 拉出横向滚动条；非 JSON 文本保持原样。
 */
export function formatExternalToolPayload(raw?: string | null): string {
  if (!raw) return '';
  const trimmed = raw.trim();
  if ((trimmed.startsWith('{') && trimmed.endsWith('}'))
    || (trimmed.startsWith('[') && trimmed.endsWith(']'))) {
    try {
      return JSON.stringify(JSON.parse(trimmed), null, 2);
    } catch {
      return raw;
    }
  }
  return raw;
}

/** 去掉路径尾部的 `(+N -M)` 统计后缀（diff 统计另有独立展示位）。 */
export function cleanDisplayPath(val?: string): string {
  if (!val) return '';
  return val.replace(/\s*\(\+\d+\s+-\d+\)$/, '').trim();
}

/**
 * 思考标题文案：后端给的 `Thought for` / `思考` 等一律归一成「深度思考」。
 *
 * @param title 原始标题
 */
export function formatThoughtTitle(title?: string): string {
  if (!title) return t('chat.message.deepThought');
  const trimmed = title.trim();
  if (trimmed === 'Thought for' || trimmed === 'Thought' || trimmed === '思考过程' || trimmed === '思考'
    || trimmed.toLowerCase() === 'thought for' || trimmed.toLowerCase() === 'thinking') {
    return t('chat.message.deepThought');
  }
  return trimmed;
}
