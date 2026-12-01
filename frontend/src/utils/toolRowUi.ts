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
import {AgentToolName} from './toolNames';
import type {ToolMeta} from './toolMeta';
import {isFileMutationTool, isReadFileTool, resolveToolMeta} from './toolMeta';
import {parseToolDiff} from './toolDiff';
import {toObject} from './json';

/** 工具行的头部元信息（分类 / 目标 / 行范围 / 描述 / 命令 / 详情）。 */
export interface ToolRowMeta extends ToolMeta {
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

/** diff 中的一行；行号未知（历史消息没有区间下发）时为 null，绝不编造。 */
export interface EditDiffLine {
  kind: 'add' | 'del';
  lineNumber: number | null;
  text: string;
}

/**
 * 解析工具行的头部元信息。
 *
 * @param tool 工具调用轨迹
 */
export function resolveToolRowMeta(tool: ToolCallTrace): ToolRowMeta {
  const meta = resolveToolMeta({ toolName: tool.toolName, args: tool.args ?? tool.query });
  const detail = tool.toolName === AgentToolName.ExecuteCommand ? meta.command : meta.description;
  return { ...meta, detail };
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
 * 工具执行状态 → 指示灯样式。
 *
 * <p>契约 §2.3：`pending`（挂起待人工决策）与 `unknown`（状态未知）**不得**显示为成功或失败。</p>
 *
 * @param status 工具状态
 */
export function toolStatusDotClass(status?: string): string {
  switch (status) {
    case 'calling':
    case 'pending':
      return 'bg-lx-warning lx-live-dot';
    case 'failed':
      return 'bg-lx-danger';
    case 'unknown':
      return 'bg-lx-surface-active';
    default:
      return 'bg-lx-success';
  }
}

/** 是否处于「进行中」（已请求 / 挂起待决断）——用于展示执行中占位。 */
export function isToolInProgress(status?: string): boolean {
  return status === 'calling' || status === 'pending';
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
export function canExpandToolRow(toolName?: string, status?: string): boolean {
  if (!toolName) return false;
  if (isFileMutationTool(toolName) && isToolInProgress(status)) return false;
  return !isReadFileTool(toolName);
}

/**
 * 头部行的交互样式：能展开时才是按钮，读文件这类没有详情的行不该有「可点」的视觉暗示。
 *
 * <p>样式集中在此的理由同 {@link toolStatusDotClass}：模板里只保留一次类绑定，避免分支散落。</p>
 */
export function toolRowHeaderClass(tool: ToolCallTrace, dark: boolean): string[] {
  // dark 基底刻意不带 text-glow-*：text-shadow 是继承属性，挂在行容器上等于粘到每个
  // `truncate` 子元素上，被其自身 overflow:hidden 裁成矩形灰盒。发光只留给行内不可裁剪的
  // 分类名（标题强调），守卫见 tests/processRowGlowClipping.test.cjs。
  const base = dark ? 'text-lx-secondary' : 'text-lx-tertiary';
  if (!canExpandToolRow(tool.toolName, tool.status)) return [base, 'cursor-default'];
  return [base, 'cursor-pointer hover:text-lx-primary'];
}

/**
 * 把 `edit_file` 调用渲染成按行的 diff。
 *
 * <p>纯前端渲染：文本取自工具入参，行号取自后端随事件下发的区间（`oldStartLine` /
 * `newStartLine`，0 表示该侧不存在）。因此流式过程中**不需要**再请求文件内容或差异文本，
 * 也不会把全文塞进事件流。</p>
 *
 * <p>返回 null 表示这不是一次有内容的编辑（两侧文本都为空），不渲染 diff 区。</p>
 */
export function buildEditDiffLines(input: {
  query?: string;
  oldStartLine?: number;
  newStartLine?: number;
}): EditDiffLine[] | null {
  const args = toObject(input.query, {});
  const oldText = typeof args.oldText === 'string' ? args.oldText : '';
  const newText = typeof args.newText === 'string' ? args.newText : '';
  if (!oldText && !newText) return null;
  const lines = [
    ...toDiffLines('del', oldText, input.oldStartLine),
    ...toDiffLines('add', newText, input.newStartLine)
  ];
  return lines.length ? lines : null;
}

/** 一段文本 → diff 行；末尾换行只表示该行结束，不额外产生一条空行。 */
function toDiffLines(kind: 'add' | 'del', text: string, startLine?: number): EditDiffLine[] {
  if (!text) return [];
  const parts = text.replace(/\r\n/g, '\n').split('\n');
  if (parts.length && parts[parts.length - 1] === '') parts.pop();
  const first = typeof startLine === 'number' && startLine > 0 ? startLine : null;
  return parts.map((line, index) => ({
    kind,
    lineNumber: first === null ? null : first + index,
    text: line
  }));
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
    || trimmed.toLowerCase() === 'thought for') {
    return t('chat.message.deepThought');
  }
  return trimmed;
}
