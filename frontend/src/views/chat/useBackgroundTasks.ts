import {computed, onScopeDispose, reactive, ref, type Ref, watch} from 'vue';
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
import {toast} from '../../composables/useToast';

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
  /**
   * 单条任务的流式输出状态。
   *
   * <p>必须按任务分桶而不是共用一个单值：同一个 feed 会同时喂给右侧预览面板与列表内嵌视图，
   * 两个面板各自在看不同任务；共用一个单值会让后挂载的那个顶掉前者，关掉任意一个面板又会把
   * 另一个的输出一并清空。</p>
   */
  interface OutputBucket {
    /** 已渲染到 DOM 的输出。只在渲染帧里写入，见 {@link scheduleRender}。 */
    output: string;
    /** 已接收但尚未渲染的增量：合并到这里，每帧最多写一次 {@code output}。 */
    pending: string;
    /** 已接收字符总数（含待渲染部分）。缺口判定必须用它，不能用 {@code output.length}。 */
    received: number;
    /** 已排队待执行的渲染帧；undefined 表示没有排队。 */
    frame: number | undefined;
  }

  /**
   * 有面板正在查看的任务的输出桶，键是任务 ID。
   *
   * <p>只有桶存在时才接收增量：没有面板在看这条任务时不必缓存，面板挂载后 {@link read}
   * 会拿快照补齐。桶在 {@link closeOutput}（面板关闭、任务删除）与切会话、实例销毁时释放。</p>
   */
  const outputBuckets = reactive(new Map<string, OutputBucket>());
  const reading = ref(false);
  const stoppingId = ref<string | null>(null);
  const deletingId = ref<string | null>(null);
  const deletingFinished = ref(false);
  /**
   * 数据源存活标记：随本组合式创建置 true，仅在作用域销毁（onScopeDispose）时置 false。
   * 供右侧预览面板判断来源会话的实时流是否仍可用；不存在清不掉的风险（单向终结）。
   */
  const active = ref(true);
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

  /**
   * 关闭一条任务的输出视图。
   *
   * @param taskId 要关闭的任务；只释放它自己的输出桶与详情态，别的任务正在看的输出不受影响。
   */
  function closeOutput(taskId: string) {
    // 只有正在被查看的那条任务才需要收掉详情态与在途读取，别动别的任务的输出与请求。
    if (selectedId.value === taskId) {
      detailRevision += 1;
      detailController?.abort();
      selectedId.value = null;
      detail.value = null;
      detailError.value = '';
      reading.value = false;
    }
    releaseBucket(taskId);
  }

  /** 释放输出桶：取消它排队的渲染帧并丢掉已接收水位。 */
  function releaseBucket(taskId: string) {
    const bucket = outputBuckets.get(taskId);
    if (!bucket) return;
    cancelRender(bucket);
    outputBuckets.delete(taskId);
  }

  /**
   * 取一条任务已渲染的输出文本。
   *
   * <p>没有桶（没有任何面板在看这条任务）时返回空串：面板挂载时 {@link read} 会拿快照补齐。</p>
   *
   * @param taskId 任务 ID
   * @returns 已渲染到 DOM 的输出文本
   */
  function taskOutput(taskId: string): string {
    return outputBuckets.get(taskId)?.output ?? '';
  }

  function cancelRender(bucket: OutputBucket) {
    if (bucket.frame !== undefined) cancelAnimationFrame(bucket.frame);
    bucket.frame = undefined;
  }

  /**
   * 把一条任务待渲染的增量合并成一帧写入它的 {@code output}。
   *
   * <p>为什么不能就地追加：SSE 每 100ms 一段，每段都改 {@code output} 就会触发一次
   * 文本节点替换 + {@code scrollHeight} 强制同步布局。合并到每帧一次，多个任务的增量也落在
   * 同一帧里，渲染开销与事件速率解耦。</p>
   */
  function scheduleRender(bucket: OutputBucket) {
    if (bucket.frame !== undefined) return;
    bucket.frame = requestAnimationFrame(() => {
      bucket.frame = undefined;
      if (disposed || !bucket.pending) return;
      bucket.output += bucket.pending;
      bucket.pending = '';
    });
  }

  /**
   * 接收一段输出增量。
   *
   * <p>规则只有三条：已经覆盖的整段丢掉；与已覆盖文本恰好接上就追加；出现缺口（离线期间丢过事件）
   * 就回一次快照对齐。缺口必须重取，不能假定事件按顺序到达。</p>
   */
  function onOutput(event: BackgroundTaskOutput) {
    if (event.sessionId !== sessionId.value) return;
    // 没有桶说明当前没有面板在看这条任务：不缓存，面板挂载时 read() 会拉快照。
    const bucket = outputBuckets.get(event.taskId);
    if (!bucket) return;
    // 缺口判定用「已接收」水位：待渲染增量还没进 output，用渲染长度会把它们误判成缺口。
    if (event.offset + event.chunk.length <= bucket.received) return;
    if (event.offset > bucket.received) { void read(event.taskId); return; }
    bucket.pending += event.chunk.slice(bucket.received - event.offset);
    bucket.received = event.offset + event.chunk.length;
    scheduleRender(bucket);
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
    // 首次查看这条任务时建桶；已有桶（面板重读、轮询刷新）保留已渲染文本，只按快照对齐水位。
    if (!outputBuckets.has(taskId)) {
      outputBuckets.set(taskId, {output: '', pending: '', received: 0, frame: undefined});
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
      // 否则正在跑的增量会被一份稍旧的快照回退掉。待渲染增量未进 output，
      // 必须按「已接收」水位比较，否则会把它们连同快照一起丢掉。
      const snapshot = response.data.output ?? '';
      const current = outputBuckets.get(taskId);
      if (current && snapshot.length >= current.received) {
        cancelRender(current);
        current.pending = '';
        current.received = snapshot.length;
        current.output = snapshot;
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
      if (!disposed && currentEpoch === epoch && !signal.aborted) toast(message(cause), 'danger');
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
          // 记录已经不存在，输出桶跟着释放；被删任务若正被查看，closeOutput 会一并收起详情态。
          closeOutput(taskId);
        } catch (cause) {
          if (disposed || currentEpoch !== epoch || signal.aborted) return;
          failures.push(cause instanceof Error ? cause.message : t('chat.backgroundTasks.deleteFailed'));
        }
      }
      if (failures.length > 0 && !disposed && currentEpoch === epoch && !signal.aborted) {
        toast(batch ? t('chat.backgroundTasks.batchDeleteFailed', { count: failures.length, message: failures[0]! }) : failures[0]!, 'danger');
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

  /**
   * 关闭全部任务的输出视图。
   *
   * <p>只在切换会话与实例销毁时使用：这两个场景下旧会话的所有桶都必须一起释放，
   * 逐条调 {@code closeOutput(taskId)} 会漏掉当前没有面板在看的桶。</p>
   */
  function closeAllOutputs() {
    detailRevision += 1;
    detailController?.abort();
    selectedId.value = null;
    detail.value = null;
    detailError.value = '';
    reading.value = false;
    for (const taskId of [...outputBuckets.keys()]) releaseBucket(taskId);
  }

  watch(sessionId, () => {
    epoch += 1;
    listController?.abort(); stopController?.abort(); deleteController?.abort(); closeAllOutputs();
    flight = null; dirty = false; tasks.value = [];
    error.value = ''; stoppingId.value = null; loading.value = false;
    deletingId.value = null; deletingFinished.value = false;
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
    disposed = true; active.value = false; epoch += 1;
    clearInterval(timer);
    listController?.abort(); detailController?.abort(); stopController?.abort(); deleteController?.abort();
    closeAllOutputs();
  });

  return { sessionId, active, tasks, error, loading, now, selectedId, detail, detailError, reading, stoppingId,
    deletingId, deletingFinished, taskOutput,
    finishedCount: computed(() => tasks.value.filter(task => !isTaskActive(task)).length),
    runningCount: computed(() => tasks.value.filter(task => task.status === 'RUNNING').length),
    pendingCount: computed(() => tasks.value.filter(task => task.status === 'PENDING').length),
    refresh, read, closeOutput, stop, removeTask, removeFinished, onTaskChanged, onOutput };
}
export type BackgroundTasksState = ReturnType<typeof useBackgroundTasks>;
