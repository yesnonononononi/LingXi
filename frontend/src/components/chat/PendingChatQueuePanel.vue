<script setup lang="ts">
import {computed, onBeforeUnmount, ref, watch} from 'vue';
import Sortable from 'sortablejs';
import type {MessageAttachment, PendingTaskEntry} from '../../types/chat';
import type {PendingChatQueueState} from '../../types/taskProgressSlots';
import {t} from '../../i18n';
import {moveInOrder} from '../../utils/pendingOrder';
import {splitMessageAttachments} from '../../utils/messageAttachment';
import {openSessionAttachment} from '../../utils/openSessionAttachment';
import CollapseTransition from '../common/CollapseTransition.vue';
import ImageLightbox from '../common/ImageLightbox.vue';

const props = defineProps<{
  pendingQueue: PendingChatQueueState;
  sessionId?: string | number;
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'edit', entry: PendingTaskEntry): void;
  (e: 'restore', entry: PendingTaskEntry): void;
}>();

/**
 * 队列快照的读口：入队占位存在时快照可能还是 `null`，模板里到处写 `snapshot.value.paused`
 * 会在那一瞬崩掉，所以统一从这里取。
 */
const entries = computed(() => props.pendingQueue.snapshot.value?.entries ?? []);
const paused = computed(() => props.pendingQueue.snapshot.value?.paused ?? false);
const failure = computed(() => props.pendingQueue.snapshot.value?.failure ?? '');
/** 正在入队的本地占位文本；`null` 表示没有在途入队。 */
const queuing = computed(() => props.pendingQueue.placeholder.value);

/**
 * 附件大图预览。
 *
 * <p>全站只走 `ImageLightbox` 这一套（原生 dialog 自带焦点陷阱与 Esc 关闭），
 * 面板里不另造遮罩。地址在点击时取一次就够：字节走按需接口，
 * 队列每秒轮询只换快照对象，不会影响这里已经取到的地址。</p>
 */
const previewOpen = ref(false);
const previewSrc = ref('');
const previewName = ref('');
/** 折叠状态：默认展开，点击右上角按钮在头部摘要与完整队列之间切换。 */
const collapsed = ref(false);

function entryImages(entry: PendingTaskEntry): MessageAttachment[] {
  return splitMessageAttachments(entry.attachments).images;
}

function entryFiles(entry: PendingTaskEntry): MessageAttachment[] {
  return splitMessageAttachments(entry.attachments).files;
}

function openAttachmentPreview(entryId: string, attachment: MessageAttachment): void {
  previewSrc.value = props.pendingQueue.attachmentUrl(entryId, attachment.id);
  previewName.value = attachment.name;
  previewOpen.value = true;
}

function openDocumentAttachment(attachment: MessageAttachment): void {
  void openSessionAttachment({
    sessionId: props.sessionId,
    attachmentId: attachment.id,
    name: attachment.name,
    extension: attachment.extension,
  });
}

/** 模板 ref 拿到的是 TransitionGroup 的组件实例，拖拽要的是它渲染出来的 <ol>。 */
const list = ref<{$el: HTMLElement} | null>(null);
let sortable: Sortable | null = null;

/** 当前快照里的 id 顺序：拖动结算与提交都以它为准，不从 DOM 上读。 */
function orderedIds(): string[] {
  return (props.pendingQueue.snapshot.value?.entries ?? []).map(entry => entry.id);
}

/**
 * 拖动结算：先把 DOM 还原，再把新顺序交给队列。
 *
 * <p>还原 DOM 不是洁癖：列表由 Vue 按 :key 渲染，Sortable 事后挪过的节点会让 Vue 的
 * patch 位置算错，表现成「拖着拖着整行内容串位」。所以顺序的唯一出口是快照数据，
 * DOM 只负责在拖的过程中给用户看。</p>
 *
 * <p>这里也不做乐观重排：顺序的权威在库里，队列写完会回查一次，
 * 另造一份本地顺序等于给自己留一份注定过期的真相。</p>
 */
function settle(event: Sortable.SortableEvent) {
  const {item, from, oldIndex, newIndex} = event;
  if (oldIndex === undefined || newIndex === undefined || oldIndex === newIndex) return;
  from.removeChild(item);
  from.insertBefore(item, from.children[oldIndex] ?? null);

  void props.pendingQueue.reorder(moveInOrder(orderedIds(), oldIndex, newIndex));
}

// 折叠卸载后再展开会挂载新的 <ol> 节点，必须随 DOM 引用重建 Sortable 实例。
watch(
  () => list.value?.$el,
  element => {
    sortable?.destroy();
    sortable = null;
    if (!element) return;
    sortable = Sortable.create(element, {
      // 只有把手能起拖：整行可拖会让「点编辑 / 撤销」变成一次误拖。
      handle: '[data-testid="pending-drag-handle"]',
      animation: 0,
      ghostClass: 'pending-item-ghost',
      disabled: props.pendingQueue.changing.value,
      onEnd: settle,
    });
  },
  {flush: 'post', immediate: true},
);

// 请求在途时禁拖：连发两次全量顺序只会互相覆盖，用户看不出哪次生效。
watch(() => props.pendingQueue.changing.value, changing => sortable?.option('disabled', changing));

onBeforeUnmount(() => {
  sortable?.destroy();
  sortable = null;
});
</script>

<template>
  <section
    v-if="entries.length || queuing"
    class="w-full rounded-2xl border px-3.5 py-2.5 text-sm backdrop-blur-md transition-colors duration-200"
    :class="isDark
      ? 'border-lx-border-subtle bg-lx-canvas/90 text-lx-primary-soft shadow-lx-2'
      : 'border-lx-border/85 bg-lx-canvas-subtle/95 text-lx-primary-soft shadow-lx-2'"
    :aria-label="t('chat.pending.title')"
  >
    <div class="flex items-center justify-between gap-2">
      <div class="flex items-center gap-2 min-w-0">
        <span
          class="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-lg"
          :class="paused
            ? (isDark ? 'bg-lx-warning/15 text-lx-warning' : 'bg-lx-warning/10 text-lx-warning')
            : (isDark ? 'bg-lx-surface-hover text-lx-tertiary' : 'bg-lx-surface-sunken text-lx-tertiary')"
          aria-hidden="true"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <path d="M2.5 4.5h11M2.5 8h7.5M2.5 11.5h5" />
            <circle cx="12.5" cy="10.5" r="2.2" />
          </svg>
        </span>
        <h3
          class="text-xs font-medium tracking-tight"
          :class="isDark ? 'text-lx-tertiary' : 'text-lx-tertiary'"
        >{{ t('chat.pending.count', {count: entries.length + (queuing ? 1 : 0)}) }}</h3>
      </div>
      <div class="flex shrink-0 items-center gap-1.5">
        <button
          v-if="paused"
          type="button"
          class="shrink-0 inline-flex items-center gap-1 rounded-lg px-2.5 py-1 text-xs font-medium transition-all duration-150 cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
          :class="isDark
            ? 'bg-lx-surface-sunken text-lx-primary hover:bg-lx-surface'
            : 'bg-lx-surface text-lx-primary hover:bg-lx-surface-elevated'"
          :disabled="pendingQueue.changing.value"
          @click="pendingQueue.resume()"
        >{{ t('chat.pending.resume') }}</button>
        <button
          type="button"
          data-testid="pending-collapse-btn"
          class="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-lg transition-colors duration-150 cursor-pointer"
          :class="isDark
            ? 'text-lx-muted hover:bg-lx-surface-hover hover:text-lx-primary-soft'
            : 'text-lx-muted hover:bg-lx-surface-active/75 hover:text-lx-primary-soft'"
          :aria-expanded="!collapsed"
          :aria-label="collapsed ? t('common.expand') : t('common.collapse')"
          :title="collapsed ? t('common.expand') : t('common.collapse')"
          @click="collapsed = !collapsed"
        >
          <svg
            class="h-3.5 w-3.5 transition-transform duration-200"
            :class="collapsed ? 'rotate-180' : ''"
            viewBox="0 0 16 16"
            fill="none"
            stroke="currentColor"
            stroke-width="1.6"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M4 6l4 4 4-4" />
          </svg>
        </button>
      </div>
    </div>
    <p
      v-if="failure || pendingQueue.error.value"
      class="mt-1.5 rounded-lg bg-lx-danger/10 px-2.5 py-1.5 text-xs text-lx-danger dark:text-lx-danger"
      role="alert"
    >
      {{ pendingQueue.error.value || failure }}
    </p>
    <CollapseTransition>
      <div v-if="!collapsed">
        <div class="h-2" aria-hidden="true" />
        <TransitionGroup
          ref="list"
          tag="ol"
          name="pending-item"
          class="max-h-32 space-y-1 overflow-y-auto pr-0.5 scrollbar-thin"
        >
          <li
            v-for="(entry, index) in entries"
            :key="entry.id"
            class="group/item flex items-center gap-2.5 rounded-xl px-2.5 py-1.5 text-xs transition-colors duration-150"
            :class="isDark
              ? 'bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary'
              : 'bg-lx-surface-sunken/45 hover:bg-lx-surface-sunken/80 text-lx-secondary'"
          >
        <button
          type="button"
          data-testid="pending-drag-handle"
          class="inline-flex h-5 w-3 shrink-0 cursor-grab items-center justify-center rounded-md opacity-0 transition-opacity duration-150 group-hover/item:opacity-100 focus-visible:opacity-100 active:cursor-grabbing"
          :class="isDark ? 'text-lx-muted hover:text-lx-primary-soft' : 'text-lx-faint hover:text-lx-primary-soft'"
          :title="t('chat.pending.dragHandle')"
          :aria-label="t('chat.pending.dragHandleNamed', {input: entry.input})"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">
            <circle cx="6" cy="4" r="1.15" /><circle cx="10" cy="4" r="1.15" />
            <circle cx="6" cy="8" r="1.15" /><circle cx="10" cy="8" r="1.15" />
            <circle cx="6" cy="12" r="1.15" /><circle cx="10" cy="12" r="1.15" />
          </svg>
        </button>
        <span
          class="inline-flex h-4 min-w-4 shrink-0 items-center justify-center rounded-md px-1 text-lx-fs-2xs font-semibold tabular-nums select-none"
          :class="isDark ? 'bg-lx-surface-hover text-lx-tertiary' : 'bg-lx-surface-active/85 text-lx-tertiary'"
        >{{ index + 1 }}</span>
        <span v-if="entryImages(entry).length" class="flex shrink-0 items-center gap-1">
          <button
            v-for="attachment in entryImages(entry).slice(0, 2)"
            :key="attachment.id"
            type="button"
            data-testid="pending-attachment-preview"
            class="h-6 w-6 shrink-0 cursor-zoom-in rounded-md"
            :title="attachment.name"
            :aria-label="t('chat.message.previewImage', {path: attachment.name})"
            @click="openAttachmentPreview(entry.id, attachment)"
          >
            <img
              :src="pendingQueue.attachmentUrl(entry.id, attachment.id)"
              :alt="attachment.name"
              loading="lazy"
              decoding="async"
              draggable="false"
              data-testid="pending-attachment-thumb"
              class="h-6 w-6 shrink-0 rounded-md object-cover ring-1"
              :class="isDark ? 'ring-lx-border-subtle' : 'ring-lx-border'"
            />
          </button>
          <span
            v-if="entryImages(entry).length > 2"
            class="text-lx-fs-2xs font-semibold tabular-nums"
            :class="isDark ? 'text-lx-muted' : 'text-lx-faint'"
          >+{{ entryImages(entry).length - 2 }}</span>
        </span>
        <span v-if="entryFiles(entry).length" class="flex shrink-0 items-center gap-1" data-testid="pending-document-attachments">
          <button
            v-for="doc in entryFiles(entry).slice(0, 2)"
            :key="doc.id"
            type="button"
            data-testid="pending-document-chip"
            class="inline-flex max-w-[110px] items-center gap-1 rounded-md border px-1.5 py-0.5 text-[11px] leading-4 cursor-pointer transition-colors"
            :class="isDark
              ? 'border-lx-border-strong/60 bg-lx-surface-elevated text-lx-secondary hover:bg-lx-surface-hover'
              : 'border-lx-border bg-lx-surface text-lx-primary-soft hover:bg-lx-surface-active/70'"
            :title="`${doc.name} · ${t('chat.message.openAttachment')}`"
            @click="openDocumentAttachment(doc)"
          >
            <span class="truncate">{{ doc.name }}</span>
          </button>
          <span
            v-if="entryFiles(entry).length > 2"
            class="text-lx-fs-2xs font-semibold tabular-nums"
            :class="isDark ? 'text-lx-muted' : 'text-lx-faint'"
          >+{{ entryFiles(entry).length - 2 }}</span>
        </span>
        <span class="min-w-0 flex-1 truncate leading-5" :title="entry.input">{{ entry.input }}</span>
        <span
          v-if="entry.status === 'AWAITING_CONFIRM'"
          class="inline-flex shrink-0 items-center rounded-md px-2 py-0.5 text-lx-fs-sm font-medium"
          :class="isDark ? 'bg-lx-warning/15 text-lx-warning' : 'bg-lx-warning/10 text-lx-warning'"
        >{{ t('chat.pending.awaitingConfirm') }}</span>
        <span
          v-if="entry.dispatching"
          class="inline-flex shrink-0 items-center gap-1.5 rounded-md px-2 py-0.5 text-lx-fs-sm font-medium"
          :class="isDark ? 'bg-lx-success/15 text-lx-success' : 'bg-lx-success/10 text-lx-success'"
        >
          <span class="h-1.5 w-1.5 rounded-full bg-current lx-live-dot" aria-hidden="true" />
          {{ t('chat.pending.sending') }}
        </span>
        <div v-else class="flex shrink-0 items-center gap-1">
          <!--
            「立即发送」只给队头一条：派发本来就只认队头，给后面的行开按钮等于暗示可以插队。
            本轮还在跑时点它 = 取消当前执行 + 接着发这一条，由后端同一条取消链路完成。
          -->
          <button
            v-if="index === 0 && entry.status === 'PENDING'"
            type="button"
            data-testid="pending-send-now-btn"
            class="inline-flex h-6 w-6 items-center justify-center rounded-lg transition-all duration-150 cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
            :class="isDark
              ? 'text-lx-muted hover:bg-lx-surface-hover hover:text-lx-primary-soft'
              : 'text-lx-muted hover:bg-lx-surface-active/75 hover:text-lx-primary-soft'"
            :title="t('chat.pending.sendNow')"
            :aria-label="t('chat.pending.sendNowNamed', {input: entry.input})"
            :disabled="pendingQueue.changing.value"
            @click="pendingQueue.sendNow()"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M2.5 8h10.5M9.5 4l4 4-4 4" />
            </svg>
          </button>
          <button
            v-if="entry.status !== 'PENDING'"
            type="button"
            data-testid="pending-confirm-btn"
            class="inline-flex items-center rounded-lg px-2 py-1 text-xs font-medium transition-all duration-150 cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
            :class="isDark
              ? 'bg-lx-success/15 text-lx-success hover:bg-lx-success/25'
              : 'bg-lx-success/10 text-lx-success hover:bg-lx-success/20'"
            :disabled="pendingQueue.changing.value"
            :aria-label="t('chat.pending.confirmNamed', {input: entry.input})"
            @click="pendingQueue.confirm(entry.id)"
          >{{ t('chat.pending.confirm') }}</button>
          <button
            type="button"
            data-testid="pending-edit-btn"
            class="inline-flex h-6 w-6 items-center justify-center rounded-lg transition-all duration-150 cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
            :class="isDark
              ? 'text-lx-muted hover:bg-lx-surface-hover hover:text-lx-primary-soft'
              : 'text-lx-muted hover:bg-lx-surface-active/75 hover:text-lx-primary-soft'"
            :title="t('chat.pending.edit')"
            :aria-label="t('chat.pending.editNamed', {input: entry.input})"
            :disabled="pendingQueue.changing.value"
            @click="emit('edit', entry)"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M11.333 2.667a1.414 1.414 0 0 1 2 2L5.5 12.5l-2.833.833.833-2.833 7.833-7.833Z" />
            </svg>
          </button>
          <button
            type="button"
            data-testid="pending-cancel-btn"
            class="inline-flex items-center rounded-lg px-2 py-1 text-xs font-medium transition-all duration-150 cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
            :class="isDark
              ? 'text-lx-muted hover:bg-lx-danger/15 hover:text-lx-danger-hover'
              : 'text-lx-faint hover:bg-lx-danger/10 hover:text-lx-danger-hover'"
            :aria-label="t('chat.pending.cancelNamed', {input: entry.input})"
            :disabled="pendingQueue.changing.value"
            @click="emit('restore', entry)"
          >{{ t('chat.pending.cancel') }}</button>
        </div>
      </li>
      <!--
        入队占位：点击即出现，快照到达后由 usePendingChatQueue 撤掉。
        刻意不可拖、不可编辑、不可撤销 —— 它还没有后端身份（没有 pendingId），
        给它任何操作入口都等于让用户对一个可能失败的动作下指令。
      -->
      <li
        v-if="queuing"
        key="__local_enqueue__"
        data-testid="pending-placeholder"
        class="flex items-center gap-2.5 rounded-xl px-2.5 py-1.5 text-xs"
        :class="isDark ? 'bg-lx-surface text-lx-tertiary' : 'bg-lx-surface-sunken/45 text-lx-tertiary'"
        aria-live="polite"
      >
        <span class="inline-flex h-5 w-3 shrink-0 items-center justify-center" aria-hidden="true">
          <span
            class="h-1.5 w-1.5 rounded-full bg-current lx-live-dot"
            :class="isDark ? 'text-lx-tertiary' : 'text-lx-muted'"
          />
        </span>
        <span class="min-w-0 flex-1 truncate leading-5" :title="queuing">{{ queuing }}</span>
        <span class="shrink-0 text-lx-fs-sm">{{ t('chat.pending.queuing') }}</span>
      </li>
        </TransitionGroup>
      </div>
    </CollapseTransition>
    <ImageLightbox
      :open="previewOpen"
      :src="previewSrc"
      :name="previewName"
      test-id="pending-attachment-lightbox"
      @close="previewOpen = false"
    />
  </section>
</template>

<style scoped>
.pending-item-enter-active,
.pending-item-leave-active {
  transition: opacity 180ms ease, transform 180ms cubic-bezier(0.22, 1, 0.36, 1);
}
.pending-item-move {
  transition: transform 200ms cubic-bezier(0.22, 1, 0.36, 1);
}
.pending-item-ghost {
  opacity: 0.4;
}
.pending-item-enter-from,
.pending-item-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}
@media (prefers-reduced-motion: reduce) {
  .pending-item-enter-active,
  .pending-item-leave-active,
  .pending-item-move {
    transition: none;
  }
}
</style>
