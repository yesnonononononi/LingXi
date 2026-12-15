import {ref, watch, type Ref} from 'vue';
import {WorkflowAPI} from '../../services/workflow';
import {isOk} from '../../utils/api';
import {compareWorkflowRunsDesc, type WorkflowRunVO} from '../../types/workflow';

/**
 * 当前会话的工作流运行列表（刷新可回查 + 随工作流事件自动对账）。
 *
 * <p>页面刷新时右侧工作流预览面板是关闭的，需要一条轻量且不抢主对话焦点的入口
 * 供用户重新打开正在跑或历史运行中的工作流视图。</p>
 */
export function useSessionWorkflowRuns(
  sessionId: Readonly<Ref<string | null>>,
  revision: Readonly<Ref<number>>,
) {
  const runs = ref<WorkflowRunVO[]>([]);
  let requestVersion = 0;

  const refresh = async (): Promise<void> => {
    const targetSessionId = sessionId.value;
    const version = ++requestVersion;
    if (!targetSessionId) {
      runs.value = [];
      return;
    }
    try {
      const res = await WorkflowAPI.listRuns(targetSessionId);
      if (version !== requestVersion || sessionId.value !== targetSessionId) return;
      if (!isOk(res.code)) return;
      runs.value = [...(res.data ?? [])].sort(compareWorkflowRunsDesc);
    } catch (err) {
      if (version === requestVersion) {
        console.warn('[useSessionWorkflowRuns] 读取会话工作流运行列表失败:', err);
      }
    }
  };

  watch([sessionId, revision], () => {
    void refresh();
  }, {immediate: true});

  return {runs};
}
