import type {ToolCallEndEvent, ToolCallPrepareEvent, ToolCallStartEvent} from '../../types/Event';
import type {ChatMessage, ToolCallTrace} from '../../types/chat';
import {toObject} from '../../utils/json';
import {hasStreamingLineStat, resolveToolCategory, resolveToolExecutionStatus, TOOL_CATEGORY} from '../../utils/toolMeta';
import {applyArgChunk, editsDiffStat, scanEditArgs, streamEditLineStat} from '../../utils/partialToolArgs';
import {parseToolDiff} from '../../utils/toolDiff';
import {applyTextPlacement, getTurnState, renderTurnState, writeResponseText, writeToolTrace} from './turnRenderState';

/** 调用身份来自框架事件，准备、开始和收尾更新同一份轮次状态。 */
export function consumeToolEvent(
  bubble: ChatMessage,
  event: ToolCallPrepareEvent | ToolCallStartEvent | ToolCallEndEvent
): boolean {
  const requestId = event.type === 'TOOL_CALL_PREPARE' ? event.toolCallId : event.requestId;
  if (!requestId) return false;
  const previous = getTurnState(bubble).tools[requestId];
  const toolName = event.toolName ?? previous?.toolName;
  if (!toolName) return false;
  const status = event.type === 'TOOL_CALL_PREPARE' || event.type === 'TOOL_CALL'
    ? 'calling'
    : resolveToolExecutionStatus(event.resultStatus);
  const isExternal = event.isExternal ?? previous?.isExternal;
  const trace: ToolCallTrace = { id: requestId, toolName,
    category: isExternal ? TOOL_CATEGORY.DEFAULT : resolveToolCategory(toolName), status,
    order: event.order, responseId: event.responseId,
    isExternal: event.isExternal,
    ...(event.type === 'TOOL_CALL_PREPARE' ? { preparing: true as const } : {}) };
  if (event.type !== 'TOOL_CALL_PREPARE' && event.args !== undefined) {
    trace.query = event.args;
    trace.args = toObject(event.args, {});
  }
  // 参数流式生成期间的实时增删行数：此刻后端还没有文件差异可给，只有前端能算。
  if (!isExternal && event.type === 'TOOL_CALL_PREPARE' && hasStreamingLineStat(toolName)) {
    const streamArgs = applyArgChunk(previous?.streamArgs ?? '', event.partialArgsOffset, event.partialArguments);
    if (streamArgs) {
      trace.streamArgs = streamArgs;
      // 偏移对不上被丢掉的分片不会改变参数原文，重算一遍只是白烧主线程。
      if (streamArgs !== previous?.streamArgs) writeStreamLineStat(trace, streamArgs);
    }
  }
  // 完整入参到达后重算一次：分片丢了任何一帧，这里都会把数字收敛到真实值。
  if (!isExternal && event.type === 'TOOL_CALL' && hasStreamingLineStat(toolName) && event.args) {
    writeExactLineStat(trace, event.args);
  }
  if (event.type === 'TOOL_COMPLETED') {
    trace.result = event.output;
    // 终态全文是权威来源，运行中的增量必须让位，否则刷新前会一直显示半截输出。
    trace.liveOutput = undefined;
    if (!isExternal) {
      const fileEdit = event.metaData?.fileEdit;
      const diff = parseToolDiff({ toolName, result: event.output,
        plusLines: fileEdit?.plusLines, minusLines: fileEdit?.minusLines });
      trace.plusLines = diff?.plusLines ?? undefined;
      trace.minusLines = diff?.minusLines ?? undefined;
      // 行号区间与记录标识只用于按行渲染 diff 和事后撤销，缺失时保持 undefined，不编造 0 之外的值。
      if (fileEdit) {
        trace.oldStartLine = fileEdit.oldStartLine;
        trace.oldEndLine = fileEdit.oldEndLine;
        trace.newStartLine = fileEdit.newStartLine;
        trace.newEndLine = fileEdit.newEndLine;
        trace.editRanges = fileEdit.ranges;
        trace.recordId = fileEdit.recordId;
        trace.executionId = event.executionId ?? trace.executionId;
      }
    }
  }
  writeToolTrace(bubble, trace);
  if (event.responseId && event.isBody !== undefined) {
    writeResponseText(bubble, `text:${event.responseId}`, 'TEXT', 0, '');
    applyTextPlacement(bubble, `text:${event.responseId}`, event.isBody);
  }
  renderTurnState(bubble);
  return true;
}

/**
 * 流式帧：用参数里的 `oldText` / `newText` 算块内增删行数并写进轨迹。
 *
 * <p>只写算得出的可信数字 —— 另一侧还没出现、或当前行只吐了一半时什么都不写。
 * 「还没到」和「确实是 0」是两件事，后者会先闪一个假的 `+0 −N`。</p>
 */
function writeStreamLineStat(trace: ToolCallTrace, rawArgs: string): void {
  const stat = streamEditLineStat(scanEditArgs(rawArgs));
  if (!stat) return;
  trace.plusLines = stat.plus;
  trace.minusLines = stat.minus;
}

/** 完整入参到达后的精确口径；各处两侧都没有内容时不写，避免先闪一个 `+0 −0`。 */
function writeExactLineStat(trace: ToolCallTrace, rawArgs: string): void {
  const stat = editsDiffStat(scanEditArgs(rawArgs).items);
  if (!stat) return;
  trace.plusLines = stat.plus;
  trace.minusLines = stat.minus;
}

/** 编辑类工具在参数未生成完时的展开判定见 `toolRowUi.canExpandToolRow`，与计数同属展示层口径。 */
