import {computed, onScopeDispose, ref, type Ref, watch} from 'vue';
import {BackgroundTaskAPI} from '../../services/backgroundTask';
import {
    type BackgroundTask,
    type BackgroundTaskChanged,
    type BackgroundTaskOutput,
    isBackgroundTask,
    isTaskActive
} from '../../types/backgroundTask';
import {isOk} from '../../utils/api';
import {t} from '../../i18n';

type TaskAPI = typeof BackgroundTaskAPI;

/** 有活跃任务时的兜底回查间隔：主路径是 SSE 的 backgroundTaskChanged。 */
const ACTIVE_POLL_SECONDS = 5;
/** 空闲时的兜底间隔：一条任务都没有就不值得 5 秒一次，留个慢速兜底防漏事件。 */
const IDLE_POLL_SECONDS = 15;

/** 事件只触发回查；切换会话、请求乱序和断线都不能在界面制造执行状态。 */
export function useBackgroundTasks(sessionId: Readonly<Ref<string | null>>, api: TaskAPI = BackgroundTaskAPI) {
  const tasks = ref<BackgroundTask[]>([]);
  const error = ref('');
  const loading = ref(false);
  const now = ref(Date.now());
  const selectedId = ref<string | null>(null);
  const detail = ref<BackgroundTask | null>(null);
  const detailError = ref('');
  /** 正在流式展示的任务：前后台命令串行执行，同一时刻只有一条在跑。 */
  const liveTaskId = ref<string | null>(null);
  /** 已渲染到 DOM 的输出。只在 rAF 里写入，见 {@link scheduleRender}。 */
  const liveOutput = ref('');
  /** 已接收但尚未渲染的增量：合并到这里，每帧最多写一次 liveOutput。 */
  let pendingOutput = '';
  /** 已接收字符总数（含待渲染部分）。缺口判定必须用它，不能用 liveOutput.length。 */
  let receivedChars = 0;
  /** 已排队待执行的渲染帧；undefined 表示没有排队。 */
  let renderFrame: number | undefined;
  const reading = ref(false);
  const stoppingId = ref<string | null>(null);
  const stopError = ref('');
  const deletingId = ref<string | null>(null);
  const deletingFinished = ref(false);
  const deleteError = ref('');
  let epoch = 0;
  let disposed = false;
  let flight: Promise<void> | null = null;
  let dirty = false;
  let listController: AbortController | undefined;
  let detailController: AbortController | undefined;
  let stopController: AbortController | undefined;
  let deleteController: AbortController | undefined;
  let detailRevision = 0;
  let sincePoll = 0;
  const message = (cause: unknown) => cause instanceof Error ? cause.message : t('chat.backgroundTasks.loadFailed');

  function refresh(): Promise<void> {
    if (disposed || !sessionId.value) return Promise.resolve();
    // 任何一次真实回查（轮询兜底 / 事件 / 切会话 / 停止后）都重新起算间隔，
    // 避免事件刚拉过一轮、下一个 tick 又按旧计数补一枪。
    sincePoll = 0;
    dirty = true;
    if (flight) return flight;
    const currentEpoch = epoch;
    const owner = sessionId.value;
    listController = new AbortController();
    const signal = listController.signal;
    loading.value = true;
    flight = Promise.resolve().then(async () => {
      try {
        do {
          dirty = false;
          const response = await api.list(owner, signal);
          if (disposed || currentEpoch !== epoch) return;
          if (!isOk(response.code) || !Array.isArray(response.data)
              || !response.data.every(task => isBackgroundTask(task) && task.sessionId === owner)) {
            throw new Error(response.errMsg || t('chat.backgroundTasks.invalidData'));
          }
          if (dirty) continue;
          tasks.value = response.data;
          error.value = '';
        } while (dirty && !disposed && currentEpoch === epoch);
      } catch (cause) {
        if (!disposed && currentEpoch === epoch && !signal.aborted) error.value = message(cause);
      } finally {
        if (currentEpoch === epoch) { loading.value = false; flight = null; }
      }
    });
    return flight;
  }

  function closeOutput() {
    detailRevision += 1;
    detailController?.abort();
    selectedId.value = null;
    detail.value = null;
    detailError.value = '';
    reading.value = false;
    liveTaskId.value = null;
    liveOutput.value = '';
    resetStreaming();
  }

  /**
   * 丢弃待渲染增量与已接收水位。
   *
   * <p>切换任务、关闭面板、销毁实例时都必须调用：水位跟着任务走，留着会把下一条任务的
   * 增量当成「已经覆盖过」而静默丢弃。</p>
   */
  function resetStreaming() {
    pendingOutput = '';
    receivedChars = 0;
    cancelRender();
  }

  function cancelRender() {
    if (renderFrame !== undefined) cancelAnimationFrame(renderFrame);
    renderFrame = undefined;
  }

  /**
   * 把待渲染增量合并成一帧写入 {@code liveOutput}。
   *
   * <p>为什么不能就地追加：SSE 每 100ms 一段，每段都改 {@code liveOutput} 就会触发一次
   * 文本节点替换 + {@code scrollHeight} 强制同步布局。合并到每帧一次，多个任务的增量也落在
   * 同一帧里，渲染开销与事件速率解耦。</p>
   */
  function scheduleRender() {
    if (renderFrame !== undefined) return;
    renderFrame = requestAnimationFrame(() => {
      renderFrame = undefined;
      if (disposed || !pendingOutput) return;
      liveOutput.value += pendingOutput;
      pendingOutput = '';
    });
  }

  /**
   * 接收一段输出增量。
   *
   * <p>规则只有三条：已经覆盖的整段丢掉；与已覆盖文本恰好接上就追加；出现缺口（离线期间丢过事件）
   * 就回一次快照对齐。缺口必须重取，不能假定事件按顺序到达。</p>
   */
  function onOutput(event: BackgroundTaskOutput) {
    if (event.sessionId !== sessionId.value || event.taskId !== liveTaskId.value) return;
    // 缺口判定用「已接收」水位：待渲染增量还没进 liveOutput，用渲染长度会把它们误判成缺口。
    if (event.offset + event.chunk.length <= receivedChars) return;
    if (event.offset > receivedChars) { void read(event.taskId); return; }
    pendingOutput += event.chunk.slice(receivedChars - event.offset);
    receivedChars = event.offset + event.chunk.length;
    scheduleRender();
  }

  async function read(taskId: string) {
    if (disposed || !sessionId.value) return;
    detailController?.abort();
    detailController = new AbortController();
    const signal = detailController.signal;
    const revision = ++detailRevision;
    const currentEpoch = epoch;
    const owner = sessionId.value;
    selectedId.value = taskId;
    if (detail.value?.id !== taskId) detail.value = null;
    if (liveTaskId.value !== taskId) {
      liveTaskId.value = taskId;
      liveOutput.value = '';
      // 水位跟着任务走：不清会把下一条任务的增量当成已覆盖而丢掉。
      resetStreaming();
    }
    reading.value = true;
    detailError.value = '';
    try {
      const response = await api.read(owner, taskId, signal);
      if (disposed || currentEpoch !== epoch || revision !== detailRevision) return;
      if (!isOk(response.code) || !isBackgroundTask(response.data)
          || response.data.sessionId !== owner || response.data.id !== taskId) {
        throw new Error(response.errMsg || t('chat.backgroundTasks.invalidData'));
      }
      detail.value = response.data;
      // 快照与增量来自同一条流，快照一定是已展示文本的前缀：只接受更长的快照，
      // 否则正在跑的增量会被一份稍旧的快照回退掉。待渲染增量未进 liveOutput，
      // 必须按「已接收」水位比较，否则会把它们连同快照一起丢掉。
      const snapshot = response.data.output ?? '';
      if (snapshot.length >= receivedChars) {
        cancelRender();
        pendingOutput = '';
        receivedChars = snapshot.length;
        liveOutput.value = snapshot;
      }
    } catch (cause) {
      if (!disposed && currentEpoch === epoch && revision === detailRevision && !signal.aborted) detailError.value = message(cause);
    } finally {
      if (currentEpoch === epoch && revision === detailRevision) reading.value = false;
    }
  }

  async function stop(taskId: string) {
    if (disposed || !sessionId.value || stoppingId.value) return;
    const currentEpoch = epoch;
    const owner = sessionId.value;
    stopController = new AbortController();
    const signal = stopController.signal;
    stoppingId.value = taskId;
    stopError.value = '';
    try {
      const response = await api.stop(owner, taskId, signal);
      if (disposed || currentEpoch !== epoch) return;
      if (!isOk(response.code) || !isBackgroundTask(response.data)
          || response.data.id !== taskId || response.data.sessionId !== owner) {
        throw new Error(response.errMsg || t('chat.backgroundTasks.invalidData'));
      }
      // 停止按钮的回执也是服务端事实，不能在请求发出时先标成已停止。
      tasks.value = tasks.value.map(task => task.id === taskId ? response.data! : task);
      if (selectedId.value === taskId) detail.value = response.data;
      await refresh();
    } catch (cause) {
      if (!disposed && currentEpoch === epoch && !signal.aborted) stopError.value = message(cause);
    } finally { if (currentEpoch === epoch) stoppingId.value = null; }
  }

  /** 批量操作也逐条走后端删除约束，部分失败不能让界面提前丢掉记录。 */
  async function removeTasks(taskIds: string[], batch: boolean) {
    if (disposed || !sessionId.value || deletingId.value || deletingFinished.value || !taskIds.length) return;
    const currentEpoch = epoch;
    const owner = sessionId.value;
    deleteController = new AbortController();
    const signal = deleteController.signal;
    deletingFinished.value = batch;
    deleteError.value = '';
    const failures: string[] = [];
    try {
      for (const taskId of taskIds) {
        if (disposed || currentEpoch !== epoch || signal.aborted) return;
        deletingId.value = taskId;
        try {
          const response = await api.remove(owner, taskId, signal);
          if (disposed || currentEpoch !== epoch || signal.aborted) return;
          if (!isOk(response.code)) throw new Error(response.errMsg || t('chat.backgroundTasks.deleteFailed'));
          if (flight) dirty = true;
          tasks.value = tasks.value.filter(task => task.id !== taskId);
          if (selectedId.value === taskId) closeOutput();
        } catch (cause) {
          if (disposed || currentEpoch !== epoch || signal.aborted) return;
          failures.push(cause instanceof Error ? cause.message : t('chat.backgroundTasks.deleteFailed'));
          deleteError.value = batch
            ? t('chat.backgroundTasks.batchDeleteFailed', { count: failures.length, message: failures[0]! })
            : failures[0]!;
        }
      }
    } finally {
      if (currentEpoch === epoch) { deletingId.value = null; deletingFinished.value = false; }
    }
  }

  async function removeTask(taskId: string) { await removeTasks([taskId], false); }
  async function removeFinished() {
    await removeTasks(tasks.value.filter(task => !isTaskActive(task)).map(task => task.id), true);
  }

  function onTaskChanged(event: BackgroundTaskChanged) {
    if (event.sessionId !== sessionId.value) return;
    void refresh();
    if (selectedId.value === event.taskId) void read(event.taskId);
  }

  watch(sessionId, () => {
    epoch += 1;
    listController?.abort(); stopController?.abort(); deleteController?.abort(); closeOutput();
    flight = null; dirty = false; tasks.value = [];
    error.value = ''; stopError.value = ''; stoppingId.value = null; loading.value = false;
    deleteError.value = ''; deletingId.value = null; deletingFinished.value = false;
    void refresh();
  }, { immediate: true, flush: 'sync' });

  const timer = setInterval(() => {
    now.value = Date.now();
    sincePoll += 1;
    // 隐藏页不发请求，但计数照走：切回前台时立刻补一次，而不是再等一整个间隔。
    if (typeof document !== 'undefined' && document.hidden) return;
    const interval = tasks.value.some(task => isTaskActive(task)) ? ACTIVE_POLL_SECONDS : IDLE_POLL_SECONDS;
    if (sincePoll < interval) return;
    if (!flight) void refresh();
    if (selectedId.value && tasks.value.some(task => task.id === selectedId.value && isTaskActive(task))) {
      void read(selectedId.value);
    }
  }, 1000);
  onScopeDispose(() => {
    disposed = true; epoch += 1;
    clearInterval(timer);
    listController?.abort(); detailController?.abort(); stopController?.abort(); deleteController?.abort();
    resetStreaming();
  });

  return { sessionId, tasks, error, loading, now, selectedId, detail, detailError, reading, stoppingId, stopError,
    deletingId, deletingFinished, deleteError, liveOutput,
    finishedCount: computed(() => tasks.value.filter(task => !isTaskActive(task)).length),
    runningCount: computed(() => tasks.value.filter(task => task.status === 'RUNNING').length),
    pendingCount: computed(() => tasks.value.filter(task => task.status === 'PENDING').length),
    refresh, read, closeOutput, stop, removeTask, removeFinished, onTaskChanged, onOutput };
}
export type BackgroundTasksState = ReturnType<typeof useBackgroundTasks>;
