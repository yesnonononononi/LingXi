<script setup lang="ts">
/**
 * 用户气泡里的图片区：60px 方形格，一行最多 4 格，图片等比裁切填满。
 *
 * <p>普通上传图与带标注的图片评论排在同一排格子里 —— 原来两条渲染路径各写一份尺寸，
 * 改一次要改两处。带标注的格子右下角挂评论条数角标，点角标在格下展开评论列表；
 * 点格子本身只发 `preview`，放大预览由宿主接全站唯一的 {@link ImageLightbox}。</p>
 */
import {computed, ref} from 'vue';
import {t} from '../../i18n';
import type {NormalizedRect} from '../../types/chatInputSchema';
import type {UserMediaItem} from '../../utils/userMedia';

const props = defineProps<{items: UserMediaItem[]}>();

const emit = defineEmits<{(e: 'preview', src: string, name: string): void}>();

/** 展开评论列表的那一格；同一条消息里一次只开一个。 */
const openKey = ref<string | null>(null);
/** 单行截断的评论点开看全文，一次只铺一条。 */
const expandedComment = ref<string | null>(null);
/** 已加载图片的宽高比：格子按比例裁切，换算选区位置要用。 */
const ratios = ref<Record<string, number>>({});

const openItem = computed(() => props.items.find(item => item.key === openKey.value) ?? null);

const displayName = (item: UserMediaItem): string => item.name || t('chat.message.imageLabel');

const pad2 = (n: number): string => String(n).padStart(2, '0');

const commentKey = (itemKey: string, index: number): string => `${itemKey}:${index}`;

const toggleList = (item: UserMediaItem): void => {
  openKey.value = openKey.value === item.key ? null : item.key;
  expandedComment.value = null;
};

const toggleComment = (key: string): void => {
  expandedComment.value = expandedComment.value === key ? null : key;
};

const rememberRatio = (item: UserMediaItem, event: Event): void => {
  const image = event.target as HTMLImageElement;
  if (!image.naturalWidth || !image.naturalHeight) return;
  ratios.value = {...ratios.value, [item.key]: image.naturalWidth / image.naturalHeight};
};

/**
 * 选区在格子里的位置。
 *
 * <p>格子用 `object-cover` 裁切：宽图削两侧、高图削上下，直接拿 0..1 的比例画框会整体错位，
 * 所以先按图片宽高比折掉被裁掉的部分。图片还没量到尺寸（或选区整块落在裁掉的一侧）时不出框 ——
 * 错位的框比没有框更误导人。</p>
 */
const markStyle = (item: UserMediaItem, rect: NormalizedRect): Record<string, string> | null => {
  const ratio = ratios.value[item.key];
  if (!ratio) return null;
  const visibleX = ratio >= 1 ? 1 / ratio : 1;
  const visibleY = ratio >= 1 ? 1 : ratio;
  const left = (rect.x - (1 - visibleX) / 2) / visibleX;
  const top = (rect.y - (1 - visibleY) / 2) / visibleY;
  const width = rect.w / visibleX;
  const height = rect.h / visibleY;
  if (left >= 1 || top >= 1 || left + width <= 0 || top + height <= 0) return null;
  const clamp = (value: number): number => Math.max(0, Math.min(1, value));
  const x0 = clamp(left);
  const y0 = clamp(top);
  return {
    left: `${x0 * 100}%`,
    top: `${y0 * 100}%`,
    width: `${(clamp(left + width) - x0) * 100}%`,
    height: `${(clamp(top + height) - y0) * 100}%`,
  };
};

/** 这一格能画出来的选区框（含样式）；画不出来的直接不进渲染列表。 */
const marksOf = (item: UserMediaItem): Array<{key: string; style: Record<string, string>}> =>
  item.comments.flatMap((comment, order) => {
    const style = markStyle(item, comment.rect);
    return style ? [{key: `${item.key}:${order}`, style}] : [];
  });
</script>

<template>
  <div class="flex min-w-0 flex-col items-start gap-1.5" data-testid="user-media-grid">
    <!-- 60px 方格（原主图上限 240px 的 1/4），4 格一行 = 4×60 + 3×6 = 258px -->
    <ul class="flex max-w-[258px] flex-wrap gap-1.5">
      <li
        v-for="item in items"
        :key="item.key"
        class="relative h-[60px] w-[60px] flex-none overflow-hidden rounded-[10px] border border-lx-border-subtle bg-lx-surface-sunken transition-colors hover:border-lx-border-strong"
        data-testid="user-media-tile"
      >
        <button
          type="button"
          class="group block h-full w-full cursor-zoom-in"
          :title="displayName(item)"
          :aria-label="t('chat.message.previewImage', {path: displayName(item)})"
          @click="emit('preview', item.src, displayName(item))"
        >
          <img
            :src="item.src"
            :alt="displayName(item)"
            class="block h-full w-full object-cover"
            draggable="false"
            @load="rememberRatio(item, $event)"
          />
          <span
            class="pointer-events-none absolute right-1 top-1 grid h-[15px] w-[15px] place-items-center rounded-[5px] bg-lx-user-bubble-bg/90 text-lx-user-bubble-ink opacity-0 transition-opacity group-hover:opacity-100"
            aria-hidden="true"
          >
            <svg class="h-2.5 w-2.5" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" aria-hidden="true">
              <path d="M9.5 2.5h4v4M13.5 2.5 9 7M6.5 13.5h-4v-4M2.5 13.5 7 9" />
            </svg>
          </span>
        </button>

        <!-- 标注选区：按裁切后的坐标画框，不挂编号牌（60px 格里牌子比框还大） -->
        <span
          v-for="mark in marksOf(item)"
          :key="mark.key"
          class="pointer-events-none absolute border border-lx-accent bg-lx-accent/10"
          :style="mark.style"
        />

        <!-- 评论条数角标：该图有评论才出，点开在格下展开评论列表 -->
        <button
          v-if="item.comments.length"
          type="button"
          class="absolute bottom-1 right-1 inline-flex h-[15px] min-w-[15px] cursor-pointer items-center justify-center rounded-[5px] bg-lx-user-bubble-bg/90 px-1 text-lx-fs-2xs font-semibold leading-none tabular-nums text-lx-user-bubble-ink transition-colors hover:bg-lx-user-bubble-bg"
          :aria-expanded="openKey === item.key"
          :title="t('chat.message.imageReviewCount', {count: item.comments.length})"
          data-testid="user-media-comment-badge"
          @click.stop="toggleList(item)"
        >
          {{ item.comments.length }}
        </button>
      </li>
    </ul>

    <div
      v-if="openItem"
      class="w-[258px] max-w-full divide-y divide-lx-border-subtle overflow-hidden rounded-[10px] border border-lx-border-subtle bg-lx-surface"
      data-testid="user-media-review-list"
    >
      <div class="flex items-center justify-between gap-2.5 px-2.5 py-1.5 text-lx-fs-sm text-lx-muted">
        <span class="truncate">{{ displayName(openItem) }} · {{ t('chat.message.imageReviewCount', {count: openItem.comments.length}) }}</span>
        <button
          type="button"
          class="flex-none cursor-pointer bg-transparent p-0 text-lx-fs-sm text-lx-muted transition-colors hover:text-lx-primary"
          @click="openKey = null"
        >
          {{ t('chat.message.imageReviewCollapse') }}
        </button>
      </div>

      <div
        v-for="comment in openItem.comments"
        :key="commentKey(openItem.key, comment.index)"
        class="flex cursor-pointer gap-2 px-2.5 py-1.5 transition-colors hover:bg-lx-primary/6"
        :class="expandedComment === commentKey(openItem.key, comment.index) ? 'items-start' : 'items-center'"
        @click="toggleComment(commentKey(openItem.key, comment.index))"
      >
        <span
          class="inline-flex h-[17px] min-w-[22px] flex-none items-center justify-center rounded px-1 text-lx-fs-xs font-semibold tabular-nums"
          :class="expandedComment === commentKey(openItem.key, comment.index)
            ? 'bg-lx-accent text-lx-on-accent'
            : 'bg-lx-primary/10 text-lx-primary'"
        >
          {{ pad2(comment.index) }}
        </span>
        <p
          class="m-0 min-w-0 flex-1 text-lx-fs-md leading-snug text-lx-primary"
          :class="expandedComment === commentKey(openItem.key, comment.index) ? 'whitespace-pre-wrap break-words' : 'truncate'"
        >
          {{ comment.comment }}
        </p>
        <button
          v-if="comment.cropUrl"
          type="button"
          class="flex-none cursor-zoom-in overflow-hidden rounded-md border border-lx-border-subtle bg-lx-surface-sunken p-0 transition hover:opacity-90"
          :class="expandedComment === commentKey(openItem.key, comment.index) ? 'h-[38px] w-14' : 'h-5 w-7'"
          :title="t('chat.message.imageReviewCropTitle', {index: pad2(comment.index)})"
          @click.stop="emit('preview', comment.cropUrl, `${displayName(openItem)} · ${pad2(comment.index)}`)"
        >
          <img
            :src="comment.cropUrl"
            :alt="t('chat.message.imageReviewCropAlt', {index: pad2(comment.index)})"
            class="block h-full w-full object-cover"
            draggable="false"
          />
        </button>
      </div>
    </div>
  </div>
</template>
