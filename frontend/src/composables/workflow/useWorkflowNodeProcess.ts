import {ref, watch, type ComputedRef} from 'vue';
import type {ChatSession} from '../../types/chat';
import type {WorkflowNodeRunVO} from '../../types/workflow';
import {
  useChildSessionTranscript,
  type ChildSessionTranscriptState,
} from '../../views/chat/useChildSessionTranscript';

const TERMINAL_NODE_STATUSES = new Set(['SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED']);

export interface UseWorkflowNodeProcessOptions {
  /** 当前根会话（与团队线共用会话树，按需自动补树） */
  currentActiveSession: ComputedRef<ChatSession | null | undefined>;
  /** 当前运行态选中的冻结节点 */
  selectedNodeRun: ComputedRef<WorkflowNodeRunVO | null>;
  /** 画布运行态对账信号（工作流事件 / 断线重连时递增） */
  revision: ComputedRef<number>;
}

/**
 * 工作流节点运行过程桥接器：
 * 把画布选中的 {@link WorkflowNodeRunVO} 接入公共子会话轨迹引擎 {@link useChildSessionTranscript}，
 * 做到点击节点原地拉取轨迹、终态自动对账、切换根会话静默重置，完全不触碰团队侧栏状态。
 */
export function useWorkflowNodeProcess(
  options: UseWorkflowNodeProcessOptions,
): ChildSessionTranscriptState {
  const { currentActiveSession, selectedNodeRun, revision } = options;

  const viewingSubSessionId = ref<string | number | null>(null);

  const transcript = useChildSessionTranscript({
    currentActiveSession,
    viewingSubSessionId,
    ensureTreeOnMissing: true,
  });

  // 选中节点变化或刚分配 subSessionId 时自动装载过程轨迹
  watch(
    () => selectedNodeRun.value?.subSessionId ?? null,
    subId => {
      void transcript.load(subId, false);
    },
    { immediate: true },
  );

  // 节点进入终态，或关联子会话从 RUNNING/SUSPENDED 落到 IDLE 时，作废分页缓存并定点刷新一次权威历史
  watch(
    () => [
      selectedNodeRun.value?.subSessionId ?? null,
      selectedNodeRun.value?.status ?? null,
      transcript.viewingSubSession.value?.runStatus ?? null,
      transcript.viewingSubSession.value?.lastOutcome ?? null,
    ] as const,
    ([subId, nodeStatus, subRunStatus], prev) => {
      if (!subId) return;
      const prevSubStatus = prev?.[2] ?? null;
      const prevNodeStatus = prev?.[1] ?? null;
      const nodeJustSettled = nodeStatus !== null
        && TERMINAL_NODE_STATUSES.has(nodeStatus)
        && nodeStatus !== prevNodeStatus;
      const subJustSettled = (prevSubStatus === 'RUNNING' || prevSubStatus === 'SUSPENDED')
        && subRunStatus === 'IDLE';
      if (nodeJustSettled || subJustSettled) {
        void transcript.handleTerminated(String(subId));
      }
    },
  );

  // 工作流事件 / 断线重连推进：若已有 subSessionId 但树或首屏消息尚未就绪，顺手补齐一次
  watch(revision, () => {
    const subId = selectedNodeRun.value?.subSessionId ?? null;
    if (!subId) return;
    if (
      !transcript.viewingSubSession.value
      || (transcript.messages.value.length === 0 && !transcript.isLoading.value)
    ) {
      void transcript.load(subId, true);
    }
  });

  // 切走根会话时清理轨迹缓存与选中态，避免跨会话残影
  watch(
    () => currentActiveSession.value?.id ?? null,
    (next, prev) => {
      if (next !== prev) {
        transcript.reset();
      }
    },
  );

  return transcript;
}
