import {computed, ref, watch, type Ref} from 'vue';
import {WorkflowAPI} from '../../services/workflow';
import {isOk} from '../../utils/api';
import {workflowRunSettled, type WorkflowRunVO} from '../../types/workflow';

const compareRunsDesc = (a: WorkflowRunVO, b: WorkflowRunVO): number => {
  const atA = a.createAt ?? a.startAt ?? '';
  const atB = b.createAt ?? b.startAt ?? '';
  if (atA !== atB) return atA > atB ? -1 : 1;
  if (a.id.length !== b.id.length) return b.id.length - a.id.length;
  if (a.id === b.id) return 0;
  return a.id > b.id ? -1 : 1;
};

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
  const loading = ref(false);
  let requestVersion = 0;

  const refresh = async (): Promise<void> => {
    const targetSessionId = sessionId.value;
    const version = ++requestVersion;
    if (!targetSessionId) {
      runs.value = [];
      loading.value = false;
      return;
    }
    loading.value = true;
    try {
      const res = await WorkflowAPI.listRuns(targetSessionId);
      if (version !== requestVersion || sessionId.value !== targetSessionId) return;
      if (!isOk(res.code)) return;
      runs.value = [...(res.data ?? [])].sort(compareRunsDesc);
    } catch (err) {
      if (version === requestVersion) {
        console.warn('[useSessionWorkflowRuns] 读取会话工作流运行列表失败:', err);
      }
    } finally {
      if (version === requestVersion) loading.value = false;
    }
  };

  watch([sessionId, revision], () => {
    void refresh();
  }, {immediate: true});

  const activeRun = computed<WorkflowRunVO | null>(() =>
    runs.value.find(run => !workflowRunSettled(run.status)) ?? null
  );
  const latestRun = computed<WorkflowRunVO | null>(() => runs.value[0] ?? null);

  return {
    runs,
    loading,
    activeRun,
    latestRun,
    refresh,
  };
}
