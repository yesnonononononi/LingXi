/**
 * 设置页「版本控制」Tab：Git 运行时管理卡片与工作树目录设置卡片。
 *
 * <p>运行时状态机与轮询口径对标宿主 Node 运行时卡片：进入页面读取状态快照，
 * {@code status === 'DOWNLOADING'} 时按 1000ms 间隔轮询，组件卸载或插件停用后立即停止轮询；
 * 装卸动作互斥并在途禁用全部按钮，接口错误直接展示在卡片内部。</p>
 *
 * <p>工作树目录直接读写宿主设置行的 {@code git.worktreePath}：输入为空时保存即回到默认目录。
 * 新建工作树的落点（目录名与时间后缀）由后端生成，此处只决定根目录。</p>
 */
import {computed, defineComponent, h, onBeforeUnmount, onMounted, ref} from 'vue';
import styles from './runtime.module.css';
import {
  cancelGitRuntimeDownload,
  fetchGitRuntime,
  fetchWorktreeSettings,
  formatBytes,
  saveWorktreePath,
  startGitRuntimeDownload,
  uninstallGitRuntime,
  type GitRuntimeVO,
  type GitWorktreeSettings,
  type PluginApiResult,
  type PluginBackendApi,
} from './api';

/** 下载中状态轮询间隔（毫秒）。 */
const POLL_INTERVAL_MS = 1000;

/** 插件级停用协调器：停用时立即通知已挂载的视图停掉轮询。 */
export interface PluginLifecycle {
  readonly isDisposed: () => boolean;
  readonly onDispose: (cleanup: () => void) => () => void;
}

function clampPercent(raw: number | undefined): number {
  if (typeof raw !== 'number' || !Number.isFinite(raw)) return 0;
  return Math.max(0, Math.min(100, Math.round(raw)));
}

/** 生成状态摘要文案（仅文字标签，不使用彩色圆点）。 */
export function buildSummaryText(runtime: GitRuntimeVO | null, loading: boolean): string {
  if (!runtime) {
    return loading ? '正在读取状态' : '未安装';
  }
  if (runtime.status === 'INSTALLED') {
    const versionPart = runtime.version ? ` ${runtime.version}` : '';
    return `已安装${versionPart}（占用 ${formatBytes(Math.max(0, runtime.diskBytes))}）`;
  }
  if (runtime.status === 'DOWNLOADING') {
    const percent = clampPercent(runtime.percent);
    if (runtime.totalBytes > 0) {
      return `下载中 ${percent}%（${formatBytes(runtime.downloadedBytes)} / ${formatBytes(runtime.totalBytes)}）`;
    }
    return `下载中 ${percent}%`;
  }
  if (runtime.status === 'FAILED') {
    return '下载失败';
  }
  return '未安装';
}

/** 推导卡片内的提示行文案：优先不可用说明，其次失败原因。 */
export function buildHintInfo(runtime: GitRuntimeVO | null): {text: string; isError: boolean} {
  if (!runtime) return {text: '', isError: false};
  if (runtime.unavailableReason) {
    return {text: runtime.unavailableReason, isError: false};
  }
  if (runtime.status === 'FAILED' && runtime.error) {
    return {text: runtime.error, isError: true};
  }
  return {text: '', isError: false};
}

/** 创建「版本控制」设置页组件，绑定当前激活周期的后端桥与停用句柄。 */
export function createGitSettingsComponent(api: PluginBackendApi | undefined, lifecycle: PluginLifecycle) {
  return defineComponent({
    name: 'GitVersionControlTab',
    setup() {
      const runtime = ref<GitRuntimeVO | null>(null);
      const initialLoading = ref(true);
      const busy = ref(false);
      const requestError = ref('');
      const worktreePath = ref('');
      const worktreeDraft = ref('');
      const worktreeBusy = ref(false);
      const worktreeError = ref('');

      /**
       * 轮询句柄与实例释放标记：
       * - `pollTimer` 仅在 `schedulePolling` 置位，在 `stopPolling` 清除；
       * - `unmounted` 仅在 `onBeforeUnmount` 置位，阻止卸载后在途请求再次排程；
       * - `requestSeq` 单调递增，阻止滞后的轮询响应覆盖更新的装卸动作结果。
       */
      let pollTimer: ReturnType<typeof setTimeout> | null = null;
      let unmounted = false;
      let requestSeq = 0;

      const isActive = (): boolean => !unmounted && !lifecycle.isDisposed();

      const stopPolling = (): void => {
        if (pollTimer != null) {
          clearTimeout(pollTimer);
          pollTimer = null;
        }
      };

      const schedulePolling = (): void => {
        stopPolling();
        if (!isActive() || runtime.value?.status !== 'DOWNLOADING') return;
        pollTimer = setTimeout(() => {
          pollTimer = null;
          void reload();
        }, POLL_INTERVAL_MS);
      };

      const applySnapshot = (next: GitRuntimeVO): void => {
        runtime.value = next;
        requestError.value = '';
        schedulePolling();
      };

      const reload = async (): Promise<void> => {
        if (!isActive()) return;
        const seq = ++requestSeq;
        const result = await fetchGitRuntime(api);
        if (!isActive() || seq !== requestSeq) return;
        initialLoading.value = false;
        if (result.ok && result.data) {
          applySnapshot(result.data);
          return;
        }
        stopPolling();
        requestError.value = result.errMsg || '读取 Git 运行时状态失败';
      };

      const performAction = async (action: () => Promise<PluginApiResult<GitRuntimeVO>>): Promise<void> => {
        if (busy.value || !isActive()) return;
        busy.value = true;
        requestError.value = '';
        stopPolling();
        const seq = ++requestSeq;
        try {
          const result = await action();
          if (!isActive() || seq !== requestSeq) return;
          if (result.ok && result.data) {
            applySnapshot(result.data);
            return;
          }
          requestError.value = result.errMsg || '操作失败';
          schedulePolling();
        } finally {
          if (isActive()) {
            busy.value = false;
          }
        }
      };

      const applyWorktree = (settings: GitWorktreeSettings): void => {
        worktreePath.value = settings.worktreePath ?? '';
        worktreeDraft.value = worktreePath.value;
        worktreeError.value = '';
      };

      const reloadWorktree = async (): Promise<void> => {
        if (!isActive()) return;
        const result = await fetchWorktreeSettings(api);
        if (!isActive()) return;
        if (result.ok && result.data) {
          applyWorktree(result.data);
          return;
        }
        worktreeError.value = result.errMsg || '读取工作树目录失败';
      };

      const saveWorktree = async (): Promise<void> => {
        if (worktreeBusy.value || !isActive()) return;
        worktreeBusy.value = true;
        worktreeError.value = '';
        try {
          const result = await saveWorktreePath(api, worktreeDraft.value.trim());
          if (!isActive()) return;
          if (!result.ok) {
            worktreeError.value = result.errMsg || '保存工作树目录失败';
            return;
          }
          await reloadWorktree();
        } finally {
          worktreeBusy.value = false;
        }
      };

      const unsubscribeLifecycle = lifecycle.onDispose(() => {
        stopPolling();
      });

      onMounted(() => {
        void reload();
        void reloadWorktree();
      });

      onBeforeUnmount(() => {
        unmounted = true;
        stopPolling();
        unsubscribeLifecycle();
      });

      const downloading = computed(() => runtime.value?.status === 'DOWNLOADING');
      const progressPercent = computed(() => clampPercent(runtime.value?.percent));
      const summaryText = computed(() => buildSummaryText(runtime.value, initialLoading.value));
      const hintInfo = computed(() => buildHintInfo(runtime.value));
      const worktreeDirty = computed(() => worktreeDraft.value.trim() !== worktreePath.value);

      const renderActionButton = () => {
        const current = runtime.value;
        if (current?.status === 'DOWNLOADING') {
          return h(
            'button',
            {
              type: 'button',
              class: styles.secondaryBtn,
              disabled: busy.value,
              onClick: () => void performAction(() => cancelGitRuntimeDownload(api)),
            },
            '取消',
          );
        }
        if (current?.status === 'INSTALLED') {
          return h(
            'button',
            {
              type: 'button',
              class: styles.secondaryBtn,
              disabled: busy.value,
              onClick: () => void performAction(() => uninstallGitRuntime(api)),
            },
            '卸载',
          );
        }
        const isFailed = current?.status === 'FAILED';
        const downloadDisabled = busy.value || initialLoading.value || !current?.downloadable;
        return h(
          'button',
          {
            type: 'button',
            class: styles.primaryBtn,
            disabled: downloadDisabled,
            onClick: () => void performAction(() => startGitRuntimeDownload(api)),
          },
          isFailed ? '重试' : '下载',
        );
      };

      return () => {
        const hint = hintInfo.value;
        const inlineError = requestError.value && requestError.value !== hint.text ? requestError.value : '';

        return h('div', {class: styles.panel}, [
          h('section', {class: styles.card, 'aria-label': 'Git 运行时'}, [
            h('div', {class: styles.row}, [
              h('div', {class: styles.body}, [
                h('h5', {class: styles.title}, 'Git 运行时'),
                h(
                  'p',
                  {class: styles.desc},
                  '版本控制功能依赖独立的 Git 运行时，由应用按需下载到本机数据目录，不随安装包分发。',
                ),
                h('p', {class: styles.summary, role: 'status', 'aria-live': 'polite'}, summaryText.value),
                hint.text
                  ? h('p', {class: hint.isError ? styles.errorText : styles.hint}, hint.text)
                  : null,
                inlineError ? h('p', {class: styles.errorText, role: 'alert'}, inlineError) : null,
                downloading.value
                  ? h('progress', {
                      class: styles.progress,
                      value: progressPercent.value,
                      max: 100,
                      role: 'progressbar',
                      'aria-valuemin': 0,
                      'aria-valuemax': 100,
                      'aria-valuenow': progressPercent.value,
                      'aria-label': 'Git 运行时下载进度',
                    })
                  : null,
              ]),
              h('div', {class: styles.actions}, [renderActionButton()]),
            ]),
          ]),
          h('section', {class: styles.card, 'aria-label': '工作树目录'}, [
            h('div', {class: styles.row}, [
              h('div', {class: styles.body}, [
                h('h5', {class: styles.title}, '工作树目录'),
                h(
                  'p',
                  {class: styles.desc},
                  '新建工作树落在该目录下的「仓库名/lx_仓库名_小时分钟」；留空保存则回到默认目录。',
                ),
                h('input', {
                  class: styles.input,
                  type: 'text',
                  value: worktreeDraft.value,
                  placeholder: '留空使用默认目录',
                  'aria-label': '工作树根目录',
                  spellcheck: false,
                  disabled: worktreeBusy.value,
                  onInput: (event: Event) => {
                    worktreeDraft.value = (event.target as HTMLInputElement).value;
                  },
                }),
                worktreeError.value ? h('p', {class: styles.errorText, role: 'alert'}, worktreeError.value) : null,
              ]),
              h('div', {class: styles.actions}, [
                h(
                  'button',
                  {
                    type: 'button',
                    class: styles.primaryBtn,
                    disabled: worktreeBusy.value || !worktreeDirty.value,
                    onClick: () => void saveWorktree(),
                  },
                  worktreeBusy.value ? '保存中' : '保存',
                ),
              ]),
            ]),
          ]),
        ]);
      };
    },
  });
}
