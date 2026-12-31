<script setup lang="ts">
/**
 * 会话内用户提问历史右侧极简刻度轨道 + 悬浮滚动分页目录（方案 B）。
 *
 * <p>设计口径：
 * <ul>
 *   <li>贴消息区右侧边缘竖向呈现极细刻度，不占用顶栏与输入区；</li>
 *   <li>展开后默认停在最底部（最新提问），向上滚动自动按游标分页加载更早提问（无翻页按钮）；</li>
 *   <li>条目不加序号，补充/图片/附件/评论等状态以极轻静态小字呈现，文案极致克制。</li>
 * </ul></p>
 */
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {useSessionUserHistory} from '../../composables/chat/useSessionUserHistory';
import type {SessionUserMessageItemVO} from '../../types/chat';
import {isPersistedSessionId} from '../../utils/ids';
import {t} from '../../i18n';

/** 右侧刻度条最多渲染的竖向刻度数，长会话均匀采样避免溢出视口高度。 */
const MAX_RAIL_TICKS = 24;
/** 距列表顶部小于该阈值时自动触发上一页游标加载。 */
const LOAD_MORE_TOP_THRESHOLD_PX = 48;

const props = defineProps<{
  sessionId?: string | number | null;
  /** 当前会话是否存在已落库消息（空/草稿会话不展示、不请求）。 */
  hasMessages?: boolean;
  /** 会话内用户消息数量变化信号：发新提问或重发回滚后静默刷新刻度与首屏。 */
  userMessageRevision?: number;
  /** 当前定位高亮的用户消息 ID（供刻度与当前行同步强调）。 */
  activeMessageId?: string | null;
}>();

const emit = defineEmits<{
  (e: 'selectMessage', messageId: string): void;
  (e: 'closeHighlight'): void;
}>();

const rootRef = ref<HTMLElement | null>(null);
const listRef = ref<HTMLElement | null>(null);
const isOpen = ref(false);

const {
  items,
  total,
  hasMore,
  loading,
  loadingMore,
  error,
  loadInitial,
  loadOlder,
  reset,
  dispose,
} = useSessionUserHistory(30);

const sessionIdStr = computed(() => {
  if (!isPersistedSessionId(props.sessionId)) return '';
  return String(props.sessionId);
});

const visible = computed(() => Boolean(sessionIdStr.value && props.hasMessages && total.value > 0));

const currentId = computed(() => {
  if (props.activeMessageId) return String(props.activeMessageId);
  const last = items.value[items.value.length - 1];
  return last ? String(last.messageId) : null;
});

interface RailTick {
  key: string;
  active: boolean;
  hasMedia: boolean;
}

/** 将已加载的用户消息均匀映射为最多 24 条极细刻度（旧在上、新在下）。 */
const railTicks = computed<RailTick[]>(() => {
  const list = items.value;
  if (list.length === 0) return [];
  const activeId = currentId.value;
  if (list.length <= MAX_RAIL_TICKS) {
    return list.map(item => ({
      key: String(item.messageId),
      active: String(item.messageId) === activeId,
      hasMedia: item.imageCount > 0 || item.attachmentCount > 0,
    }));
  }
  const activeIdx = list.findIndex(item => String(item.messageId) === activeId);
  const activeBucket = activeIdx >= 0
    ? Math.min(MAX_RAIL_TICKS - 1, Math.floor((activeIdx / list.length) * MAX_RAIL_TICKS))
    : MAX_RAIL_TICKS - 1;
  const ticks: RailTick[] = [];
  for (let i = 0; i < MAX_RAIL_TICKS; i++) {
    const start = Math.floor((i / MAX_RAIL_TICKS) * list.length);
    const end = Math.max(start + 1, Math.floor(((i + 1) / MAX_RAIL_TICKS) * list.length));
    let hasMedia = false;
    for (let j = start; j < end; j++) {
      const m = list[j];
      if (m && (m.imageCount > 0 || m.attachmentCount > 0)) {
        hasMedia = true;
        break;
      }
    }
    ticks.push({
      key: `bucket-${i}`,
      active: i === activeBucket,
      hasMedia,
    });
  }
  return ticks;
});

const formatTime = (raw: string | number | null | undefined): string => {
  if (raw === null || raw === undefined || raw === '') return '';
  const ts = typeof raw === 'number' ? raw : Date.parse(String(raw));
  if (!Number.isFinite(ts)) return '';
  const d = new Date(ts);
  const hh = String(d.getHours()).padStart(2, '0');
  const mm = String(d.getMinutes()).padStart(2, '0');
  return `${hh}:${mm}`;
};

/** 静态小字元信息（无圆角胶囊边框）：时间 + 补充/图片/附件/结构化输入简标。 */
const metaPartsOf = (item: SessionUserMessageItemVO): string[] => {
  const parts: string[] = [];
  const time = formatTime(item.createTime);
  if (time) parts.push(time);
  if (item.isSupplement) parts.push(t('chat.userHistory.supplement'));
  if (item.imageCount > 0) parts.push(t('chat.userHistory.imageCount', { count: item.imageCount }));
  if (item.attachmentCount > 0) {
    const first = item.attachmentNames?.[0];
    parts.push(first
      ? (item.attachmentCount > 1 ? `${first} +${item.attachmentCount - 1}` : first)
      : t('chat.userHistory.attachmentCount', { count: item.attachmentCount }));
  }
  if (item.schemaKinds?.includes('code_review')) parts.push(t('chat.userHistory.codeReview'));
  if (item.schemaKinds?.includes('image_review')) parts.push(t('chat.userHistory.imageReview'));
  if (item.schemaKinds?.includes('skill')) parts.push(t('chat.userHistory.skill'));
  return parts;
};

/** 无文字消息的极简占位文案。 */
const fallbackTextOf = (item: SessionUserMessageItemVO): string => {
  if (item.imageCount > 0) return t('chat.userHistory.imageCount', { count: item.imageCount });
  if (item.attachmentNames?.length) return item.attachmentNames[0];
  if (item.schemaKinds?.includes('image_review')) return t('chat.userHistory.imageReview');
  if (item.schemaKinds?.includes('code_review')) return t('chat.userHistory.codeReview');
  return t('chat.userHistory.emptyText');
};

const scrollListToBottom = async (): Promise<void> => {
  await nextTick();
  const el = listRef.value;
  if (!el) return;
  el.scrollTop = el.scrollHeight;
};

const toggleOpen = async (): Promise<void> => {
  isOpen.value = !isOpen.value;
  if (isOpen.value) {
    if (items.value.length === 0 && sessionIdStr.value) {
      await loadInitial(sessionIdStr.value);
    }
    await scrollListToBottom();
  }
};

const closePanel = (): void => {
  isOpen.value = false;
};

/** 向上滚近顶部时自动拉取更早一页，并按高度差补偿 scrollTop 保持视口不动。 */
const handleListScroll = async (): Promise<void> => {
  const el = listRef.value;
  if (!el || !hasMore.value || loadingMore.value || loading.value) return;
  if (el.scrollTop > LOAD_MORE_TOP_THRESHOLD_PX) return;

  const prevScrollHeight = el.scrollHeight;
  const prevScrollTop = el.scrollTop;
  const added = await loadOlder();
  if (added <= 0) return;

  await nextTick();
  const target = listRef.value;
  if (!target) return;
  target.scrollTop = prevScrollTop + (target.scrollHeight - prevScrollHeight);
};

const handleSelectItem = (item: SessionUserMessageItemVO): void => {
  emit('selectMessage', String(item.messageId));
};

const handleDocumentPointerDown = (event: MouseEvent): void => {
  if (!isOpen.value) return;
  const root = rootRef.value;
  if (root && event.target instanceof Node && !root.contains(event.target)) {
    closePanel();
  }
};

const handleDocumentKeydown = (event: KeyboardEvent): void => {
  if (isOpen.value && event.key === 'Escape') {
    closePanel();
  }
};

watch(
  [sessionIdStr, () => Boolean(props.hasMessages)],
  ([sid, hasMsgs], [prevSid]) => {
    if (sid !== prevSid) {
      isOpen.value = false;
      emit('closeHighlight');
    }
    if (!sid || !hasMsgs) {
      reset();
      return;
    }
    void loadInitial(sid).then(() => {
      if (isOpen.value) void scrollListToBottom();
    });
  },
  {immediate: true},
);

watch(
  () => props.userMessageRevision,
  (next, prev) => {
    if (next === prev || !sessionIdStr.value || !props.hasMessages) return;
    void loadInitial(sessionIdStr.value).then(() => {
      if (isOpen.value) void scrollListToBottom();
    });
  },
);

onMounted(() => {
  document.addEventListener('mousedown', handleDocumentPointerDown);
  document.addEventListener('keydown', handleDocumentKeydown);
});

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', handleDocumentPointerDown);
  document.removeEventListener('keydown', handleDocumentKeydown);
  dispose();
});
</script>

<template>
  <div
    v-if="visible"
    ref="rootRef"
    data-testid="user-history-rail-wrap"
    class="pointer-events-none absolute inset-x-2.5 inset-y-3 z-20 flex items-center justify-end gap-2.5"
  >
    <!-- 向左浮出的提问历史卡片：默认停在最底部，向上滚动自动分页 -->
    <transition
      enter-active-class="transition duration-150 ease-[cubic-bezier(0.16,1,0.3,1)]"
      enter-from-class="opacity-0 translate-x-1.5 scale-[0.985]"
      enter-to-class="opacity-100 translate-x-0 scale-100"
      leave-active-class="transition duration-120 ease-in"
      leave-from-class="opacity-100 translate-x-0 scale-100"
      leave-to-class="opacity-0 translate-x-1.5 scale-[0.985]"
    >
      <div
        v-if="isOpen"
        data-testid="user-history-panel"
        class="pointer-events-auto flex max-h-[min(420px,100%)] w-[308px] max-w-[calc(100%-2.25rem)] min-w-0 flex-col overflow-hidden rounded-xl border border-lx-panel-border bg-lx-panel-surface shadow-lx-3"
      >
        <div class="flex shrink-0 items-center justify-between border-b border-lx-border-subtle px-3 py-2">
          <div class="flex items-baseline gap-1.5">
            <span class="text-xs font-medium text-lx-primary">{{ t('chat.userHistory.title') }}</span>
            <span data-testid="user-history-total" class="font-mono text-[11px] tabular-nums text-lx-faint">
              {{ total }}
            </span>
          </div>
          <button
            type="button"
            data-testid="user-history-close"
            :aria-label="t('common.close')"
            class="inline-flex h-5 w-5 items-center justify-center rounded-md text-lx-faint transition-colors cursor-pointer hover:bg-lx-surface-hover hover:text-lx-primary"
            @click="closePanel"
          >
            <svg class="h-3 w-3" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
            </svg>
          </button>
        </div>

        <div
          ref="listRef"
          data-testid="user-history-list"
          class="flex-1 overflow-y-auto p-1.5 space-y-0.5 scrollbar-thin"
          @scroll.passive="handleListScroll"
        >
          <div
            v-if="loadingMore"
            data-testid="user-history-loading-more"
            class="py-1.5 text-center text-[10px] text-lx-faint select-none"
          >
            ···
          </div>
          <div
            v-if="loading && items.length === 0"
            class="py-6 text-center text-[11px] text-lx-faint select-none"
          >
            ···
          </div>
          <div
            v-else-if="error && items.length === 0"
            class="py-4 text-center text-[11px] text-lx-danger select-none"
          >
            {{ error }}
          </div>
          <template v-else>
            <button
              v-for="item in items"
              :key="item.messageId"
              type="button"
              data-testid="user-history-item"
              :data-message-id="item.messageId"
              :class="[
                'w-full rounded-lg px-2.5 py-2 text-left transition-colors cursor-pointer',
                String(item.messageId) === currentId
                  ? 'bg-lx-surface-active text-lx-primary'
                  : 'text-lx-primary-soft hover:bg-lx-panel-hover'
              ]"
              @click="handleSelectItem(item)"
            >
              <div
                :class="[
                  'line-clamp-2 break-words text-xs leading-[1.45]',
                  item.text ? '' : 'text-lx-muted'
                ]"
              >
                {{ item.text || fallbackTextOf(item) }}
              </div>
              <div
                v-if="metaPartsOf(item).length > 0"
                data-testid="user-history-meta"
                class="mt-1 truncate text-[10px] leading-none text-lx-faint select-none"
              >
                {{ metaPartsOf(item).join(' · ') }}
              </div>
            </button>
          </template>
        </div>
      </div>
    </transition>

    <!-- 右侧极简竖向刻度轨道：固定宽度匹配最长刻度，避免刻度宽度过渡期间挤压左侧浮层菜单左右抖动 -->
    <button
      type="button"
      data-testid="user-history-rail"
      :aria-expanded="isOpen"
      :aria-label="t('chat.userHistory.title')"
      :title="`${t('chat.userHistory.title')} (${total})`"
      :class="[
        'pointer-events-auto shrink-0 group flex w-7 flex-col items-end gap-[5px] rounded-full border px-1.5 py-2.5 transition-[background-color,border-color,box-shadow] cursor-pointer',
        isOpen
          ? 'border-lx-border-subtle bg-lx-panel-surface shadow-lx-2'
          : 'border-transparent bg-transparent hover:border-lx-border-subtle hover:bg-lx-panel-surface/90 hover:shadow-lx-1'
      ]"
      @click="toggleOpen"
    >
      <span
        v-for="tick in railTicks"
        :key="tick.key"
        :class="[
          'block h-[2.5px] rounded-full transition-[width,background-color,opacity] motion-reduce:transition-[background-color,opacity]',
          tick.active
            ? 'w-3.5 bg-lx-accent opacity-100'
            : tick.hasMedia
              ? 'w-2.5 bg-lx-faint opacity-60 group-hover:opacity-90'
              : 'w-2 bg-lx-faint opacity-45 group-hover:opacity-85'
        ]"
      />
    </button>
  </div>
</template>
