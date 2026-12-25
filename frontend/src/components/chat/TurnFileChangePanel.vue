<script setup lang="ts">
/**
 * 改动清单浮动面板：执行途中也能看本轮文件的净改动。
 *
 * <p><b>口径与对话末尾的「本轮改动」卡片完全一致</b>：数字全部来自后端汇总
 * （{@code TurnFileEditSummaryService#summarize}，逐条差异重放回基线再整体比一次），
 * 前端不累加、不重算；差异正文不进清单，点行时由预览面板现取。</p>
 *
 * <p><b>为什么面板自己取数</b>：运行中的轮次视图不带 {@code fileChanges}
 * （文件重放不进「每个工具块收尾」的热路径），卡片的数据要等轮次终态才有。
 * 面板只在展开时按需查一次，用户不看就没有这笔开销。</p>
 *
 * <p><b>回查时机</b>：展开、轮次切换、执行中每完成一次文件编辑（{@code editRevision} 变化）、
 * 执行收尾。没有「终态轮次才给数据」的预筛 —— 有没有改动由数据本身回答。</p>
 */
import {computed, inject, ref, watch} from 'vue';
import {t} from '../../i18n';
import {isOk} from '../../utils/api';
import {ApiError, describeKind} from '../../services/interceptor';
import {TurnFileChangeAPI} from '../../services/turnFileChanges';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import type {TurnFileChangeVO} from '../../types/block';
import {
  buildTurnFileChangeRows,
  toReviewFiles,
  turnFileChangeTotals,
  type TurnFileChangeRow,
} from '../../utils/turnFileChanges';

const props = withDefaults(defineProps<{
  /** 是否展开（`v-model:open`）。 */
  open: boolean;
  /** 要看的轮次（末轮）；缺失时面板只给一行提示，不发请求。 */
  turnId?: string | null;
  /** 所属会话：点行打开差异视图时带上。 */
  sessionId?: string | number | null;
  /** 该轮已落盘的文件编辑次数：执行中每多一次编辑就变，用来触发回查。 */
  editRevision?: number;
  /** 该轮是否仍在执行：只作回查信号（收尾时再查一次），不渲染。 */
  executing?: boolean;
  /** 宿主列是否留出了顶部标题栏条带高度（下方分屏行没有顶栏，置 false 避免浮层多下移 36px）。 */
  titlebarInset?: boolean;
}>(), {
  titlebarInset: true,
});

const emit = defineEmits<{
  (e: 'update:open', value: boolean): void;
}>();

/** 清单原始数据（后端汇总）；空数组即本轮尚无文件改动。 */
const items = ref<TurnFileChangeVO[]>([]);
/** 是否正在请求。 */
const loading = ref(false);
/** 请求失败的用户可见文案；空串表示无错误。 */
const errorMessage = ref('');
/** 竞态令牌：只有最后一次请求的响应会被采用。 */
let requestSeq = 0;

/** 轮次 ID 是否可用。 */
const canLoad = computed<boolean>(() => {
  const id = props.turnId;
  return id !== null && id !== undefined && String(id).trim() !== '';
});

const rows = computed<TurnFileChangeRow[]>(() => buildTurnFileChangeRows(items.value));
const totals = computed(() => turnFileChangeTotals(rows.value));
/** 同轮可切换的文件清单：点开任意一行后，预览面板右侧据此列出本轮其余改动。 */
const reviewFiles = computed(() => toReviewFiles(rows.value));

const openFilePreview = inject(FILE_PREVIEW_KEY, null);

/** 读取本轮净改动；失败只挂提示，已展示的上一份数据不抹掉。 */
const load = async (): Promise<void> => {
  const turnId = props.turnId;
  if (!turnId) return;
  const seq = ++requestSeq;
  loading.value = true;
  errorMessage.value = '';
  try {
    const res = await TurnFileChangeAPI.summary(turnId);
    if (seq !== requestSeq) return;
    if (!isOk(res?.code)) {
      errorMessage.value = describeKind('business');
      return;
    }
    items.value = res.data ?? [];
  } catch (error) {
    if (seq !== requestSeq) return;
    errorMessage.value = error instanceof ApiError
      ? describeKind(error.kind)
      : t('chat.changeList.loadFailed');
  } finally {
    if (seq === requestSeq) loading.value = false;
  }
};

/** 收起面板：唯一出口是 `v-model:open`，重新打开靠顶栏入口按钮。 */
const close = (): void => {
  emit('update:open', false);
};

/** 点行打开差异；没有可重放记录的行只展示、不可点。 */
const openDiff = (row: TurnFileChangeRow): void => {
  if (!row.edit) return;
  // 连同本轮清单一起带过去：预览面板右侧据此列出其余改动文件，点行即可在本轮内左右切换。
  openFilePreview?.({
    sessionId: props.sessionId ?? undefined,
    path: row.filePath,
    edit: row.edit,
    review: {files: reviewFiles.value},
  });
};

/** 行内小标签配色：只区分子态（新建 / 已删除 / 已回滚 / 多次修改），不承载交互。 */
const chipClass = (tone: 'ok' | 'muted'): string => {
  const base = 'shrink-0 rounded px-1 py-0.5 text-lx-fs-xs leading-none';
  return tone === 'ok'
    ? `${base} bg-lx-success-soft text-lx-success`
    : `${base} bg-lx-surface-hover text-lx-muted`;
};

// 展开着才查数据；轮次切换先清空再按需重拉，避免上一条轮的清单留在新轮头上。
watch(
  () => [props.open, props.turnId, props.editRevision, props.executing] as const,
  ([open, turnId], previous) => {
    if (previous !== undefined && previous[1] !== turnId) {
      requestSeq++;
      loading.value = false;
      items.value = [];
      errorMessage.value = '';
    }
    if (!open) return;
    if (!turnId) {
      items.value = [];
      errorMessage.value = '';
      return;
    }
    void load();
  },
  {immediate: true},
);
</script>

<template>
  <Transition name="change-list-slide">
    <!-- 高度上限：视口高度的 1/4 与容器剩余高度取小 —— 文件再多也只是内部滚动，
         不会把浮层拉成几乎贴底的整屏抽屉。 -->
    <aside
      v-if="open"
      data-testid="file-change-panel"
      data-slot="file-change-panel"
      role="region"
      :aria-label="t('chat.changeList.title')"
      :class="[
        'absolute right-4 z-30 flex w-[320px] max-w-[calc(100%-2rem)] flex-col overflow-hidden rounded-lx-lg border border-lx-border bg-lx-surface-elevated shadow-lx-3 backdrop-blur-lx-panel',
        titlebarInset
          ? 'top-[calc(var(--lx-titlebar-height,0px)+3rem)] max-h-[min(25vh,calc(100%-4rem-var(--lx-titlebar-height,0px)))]'
          : 'top-12 max-h-[min(25vh,calc(100%-4rem))]',
      ]"
    >
      <!-- 头部：标题 + 总量 + 收起。与用量审计面板同一个锚点，两者互斥（由顶栏入口统一控制）。 -->
      <header class="flex shrink-0 items-center justify-between gap-2 border-b border-lx-border-subtle px-3 py-2">
        <h3 class="flex min-w-0 items-center gap-1.5 text-lx-fs-md font-semibold text-lx-primary">
          <svg class="h-3.5 w-3.5 shrink-0 text-lx-muted" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 3h8l4 4v14H6z" />
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M14 3v4h4M9.5 12h5M9.5 16h3" />
          </svg>
          <span class="shrink-0">{{ t('chat.changeList.title') }}</span>
          <!-- 全轮合计增删行数：与每行同一口径的总量，未改动时不画「+0 -0」。 -->
          <span
            v-if="rows.length"
            data-testid="file-change-panel-totals"
            class="inline-flex items-center gap-1 font-mono text-lx-fs-sm font-medium leading-none select-none"
          >
            <span class="text-lx-diff-add-ink">+{{ totals.plusLines }}</span>
            <span class="text-lx-diff-del-ink">-{{ totals.minusLines }}</span>
          </span>
        </h3>
        <button
          type="button"
          data-testid="file-change-panel-collapse"
          :title="t('chat.changeList.collapse')"
          :aria-label="t('chat.changeList.collapse')"
          class="rounded-lx-sm p-1 text-lx-muted transition hover:bg-lx-surface-hover hover:text-lx-primary focus-visible:outline focus-visible:outline-1 focus-visible:outline-lx-border-focus"
          @click="close"
        >
          <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
          </svg>
        </button>
      </header>

      <!-- 内容区：浮层内部独立滚动，恒定预留滚动条槽位避免结构横向抖动。 -->
      <div
        data-testid="file-change-panel-body"
        class="min-h-0 flex-1 space-y-2 overflow-y-auto px-2 py-2 [scrollbar-gutter:stable]"
      >
        <!-- 刷新失败时保留上一份已展示的清单。 -->
        <div
          v-if="errorMessage"
          data-testid="file-change-panel-error"
          class="space-y-2 rounded-lx-md border border-lx-danger-border bg-lx-danger-soft px-2.5 py-2 text-lx-fs-sm text-lx-danger"
        >
          <p class="leading-relaxed">{{ errorMessage }}</p>
          <button
            type="button"
            :disabled="loading || !canLoad"
            class="rounded-lx-sm border border-lx-danger-border px-2 py-0.5 text-lx-fs-xs font-medium transition hover:bg-lx-surface-hover disabled:cursor-not-allowed disabled:opacity-40"
            @click="load()"
          >{{ t('chat.changeList.retry') }}</button>
        </div>

        <!-- 没有可查看的轮次：一行提示，不发请求 -->
        <p v-if="!canLoad" data-testid="file-change-panel-no-turn" class="px-1 text-lx-fs-sm text-lx-muted">
          {{ t('chat.changeList.noTurn') }}
        </p>

        <template v-else>
          <p
            v-if="loading && !rows.length"
            role="status"
            aria-busy="true"
            data-testid="file-change-panel-loading"
            class="px-1 text-lx-fs-sm text-lx-muted"
          >{{ t('chat.changeList.loading') }}</p>
          <p
            v-else-if="!rows.length"
            data-testid="file-change-panel-empty"
            class="px-1 text-lx-fs-sm text-lx-muted"
          >{{ t('chat.changeList.empty') }}</p>

          <template v-else>
            <div class="flex flex-col gap-0.5">
              <component
                :is="row.edit ? 'button' : 'div'"
                v-for="row in rows"
                :key="row.filePath"
                :type="row.edit ? 'button' : undefined"
                :title="row.filePath"
                :class="[
                  'group flex w-full items-center gap-2 rounded-lg px-2 py-1.5 text-left transition-colors',
                  row.edit
                    ? 'cursor-pointer hover:bg-lx-surface-hover focus-visible:outline focus-visible:outline-1 focus-visible:outline-lx-border-focus'
                    : '',
                ]"
                data-testid="file-change-panel-row"
                @click="openDiff(row)"
              >
                <span class="min-w-0 flex-1 truncate text-lx-fs-sm text-lx-secondary transition-colors group-hover:text-lx-primary">
                  {{ row.name }}
                </span>
                <span class="inline-flex shrink-0 items-center gap-1.5">
                  <span v-if="row.created" :class="chipClass('ok')">{{ t('turnFileChanges.created') }}</span>
                  <span v-if="row.deleted" data-testid="file-change-panel-row-deleted" :class="chipClass('muted')">
                    {{ t('turnFileChanges.deleted') }}
                  </span>
                  <span v-if="row.rolledBack" data-testid="file-change-panel-row-rolled-back" :class="chipClass('muted')">
                    {{ t('turnFileChanges.rolledBack') }}
                  </span>
                  <span v-if="row.edits > 1" :class="chipClass('muted')">
                    {{ t('turnFileChanges.edits', {count: String(row.edits)}) }}
                  </span>
                  <span class="inline-flex shrink-0 items-center gap-1 font-mono text-lx-fs-sm tabular-nums leading-none select-none">
                    <span class="text-lx-diff-add-ink">+{{ row.plusLines }}</span>
                    <span class="text-lx-diff-del-ink">-{{ row.minusLines }}</span>
                  </span>
                </span>
              </component>
            </div>
          </template>
        </template>
      </div>
    </aside>
  </Transition>
</template>

<style scoped>
/* 滑入/滑出：与用量审计面板同一套「右侧推入 + 淡入」，收起后完全不可点 */
.change-list-slide-enter-active,
.change-list-slide-leave-active {
  transition: transform 300ms cubic-bezier(0.16, 1, 0.3, 1), opacity 250ms ease;
}

.change-list-slide-leave-active {
  pointer-events: none;
}

.change-list-slide-enter-from,
.change-list-slide-leave-to {
  transform: translateX(110%);
  opacity: 0;
}

@media (prefers-reduced-motion: reduce) {
  .change-list-slide-enter-active,
  .change-list-slide-leave-active {
    transition: none;
  }
}
</style>
