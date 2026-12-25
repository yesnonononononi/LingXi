<script setup lang="ts">
import {computed, ref} from 'vue';
import {
  resolveSchemaImageUrl,
  type ImageReviewSchema,
} from '../../types/chatInputSchema';

const props = defineProps<{
  schema: ImageReviewSchema;
  sessionId?: string | number | null;
}>();

const emit = defineEmits<{
  (e: 'preview', src: string, name: string): void;
}>();

const showOverlay = ref(true);
const hoveredIndex = ref<number | null>(null);
/** 评论列表默认收起：多评论时只留底栏一个胶囊，条数再多也不占高度。 */
const listOpen = ref(false);
/** 单行截断后点击某条才铺开全文，一次只铺一条。 */
const expandedIndex = ref<number | null>(null);

const primaryUrl = computed(() => resolveSchemaImageUrl(props.schema.primaryImage, props.sessionId));
const primaryName = computed(() => props.schema.primaryImage?.name || '主图片');

const itemsWithUrl = computed(() =>
  (props.schema.items ?? []).map((item, idx) => ({
    ...item,
    displayIndex: item.index ?? idx + 1,
    cropUrl: resolveSchemaImageUrl(item.cropImage, props.sessionId),
  })),
);

const pad2 = (n: number): string => String(n).padStart(2, '0');

const openPrimaryPreview = () => {
  if (!primaryUrl.value) return;
  emit('preview', primaryUrl.value, primaryName.value);
};

const openCropPreview = (url: string, idx: number) => {
  if (!url) return;
  emit('preview', url, `${primaryName.value} · ${pad2(idx)}`);
};

const toggleList = () => {
  listOpen.value = !listOpen.value;
  if (!listOpen.value) expandedIndex.value = null;
};

const toggleExpand = (index: number) => {
  expandedIndex.value = expandedIndex.value === index ? null : index;
};
</script>

<template>
  <div
    class="flex flex-col gap-2 min-w-0 max-w-full"
    data-testid="user-image-review-set"
  >
    <!-- 主图片 + 可切换选区叠加 -->
    <div class="rounded-xl border border-lx-border-subtle bg-lx-surface overflow-hidden">
      <div
        v-if="primaryUrl"
        class="relative flex items-center justify-center bg-lx-surface-sunken p-1.5 cursor-zoom-in"
        @click="openPrimaryPreview"
      >
        <div class="relative inline-block max-w-full leading-none">
          <img
            :src="primaryUrl"
            :alt="primaryName"
            class="block max-h-60 max-w-full w-auto h-auto rounded-lg object-contain select-none"
            draggable="false"
          />
          <template v-if="showOverlay && itemsWithUrl.length">
            <div
              v-for="item in itemsWithUrl"
              :key="item.displayIndex"
              class="absolute pointer-events-none transition-colors"
              :class="
                hoveredIndex === item.displayIndex
                  ? 'border-2 border-lx-accent bg-lx-accent/15 z-10'
                  : 'border border-lx-accent/80 bg-lx-accent/8 z-0'
              "
              :style="{
                left: `${Math.max(0, Math.min(1, item.rect.x)) * 100}%`,
                top: `${Math.max(0, Math.min(1, item.rect.y)) * 100}%`,
                width: `${Math.max(0.02, Math.min(1, item.rect.w)) * 100}%`,
                height: `${Math.max(0.02, Math.min(1, item.rect.h)) * 100}%`,
              }"
            >
              <span
                class="absolute left-0 px-1 py-0.5 text-[10px] leading-none font-semibold tabular-nums rounded-sm bg-lx-accent text-lx-on-accent"
                :class="item.rect.y < 0.08 ? 'top-0' : '-top-4'"
              >
                {{ pad2(item.displayIndex) }}
              </span>
            </div>
          </template>
        </div>
      </div>

      <!-- 主图底栏：文件名 + 显隐标记 + 评论折叠胶囊 -->
      <div class="flex items-center justify-between gap-2 px-2.5 py-1.5 border-t border-lx-border-subtle text-xs text-lx-secondary">
        <span class="truncate font-medium text-lx-primary">{{ primaryName }}</span>
        <div class="flex items-center gap-2.5 flex-none">
          <button
            v-if="itemsWithUrl.length"
            type="button"
            class="text-xs text-lx-secondary hover:text-lx-primary transition cursor-pointer bg-transparent border-0 p-0"
            @click.stop="showOverlay = !showOverlay"
          >
            {{ showOverlay ? '隐藏标记' : '显示标记' }}
          </button>
          <button
            v-if="itemsWithUrl.length"
            type="button"
            class="inline-flex items-center gap-1 h-[22px] px-2 rounded-full border border-lx-border-subtle bg-transparent text-[11.5px] tabular-nums text-lx-secondary hover:bg-lx-surface-hover hover:border-lx-border-strong transition cursor-pointer"
            :aria-expanded="listOpen"
            :title="listOpen ? '收起评论列表' : '展开评论列表'"
            data-testid="user-image-review-toggle"
            @click.stop="toggleList"
          >
            <span>{{ itemsWithUrl.length }} 条评论</span>
            <svg
              class="h-3 w-3 transition-transform"
              :class="listOpen ? 'rotate-180' : ''"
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
    </div>

    <!-- 紧凑评论列表：单行「序号 + 正文 + 裁剪图」，hover 联动主图选区，点行铺开全文 -->
    <div
      v-if="listOpen && itemsWithUrl.length"
      class="flex flex-col rounded-xl border border-lx-border-subtle bg-lx-surface overflow-hidden divide-y divide-lx-border-subtle"
      data-testid="user-image-review-items"
    >
      <div
        v-for="item in itemsWithUrl"
        :key="item.displayIndex"
        class="flex gap-2 px-2.5 py-1.5 transition-colors cursor-pointer"
        :class="[
          expandedIndex === item.displayIndex ? 'items-start' : 'items-center',
          hoveredIndex === item.displayIndex || expandedIndex === item.displayIndex ? 'bg-lx-primary/6' : '',
        ]"
        @mouseenter="hoveredIndex = item.displayIndex"
        @mouseleave="hoveredIndex = null"
        @click="toggleExpand(item.displayIndex)"
      >
        <span
          class="inline-flex items-center justify-center h-[17px] min-w-[22px] px-1 rounded text-[10.5px] font-semibold tabular-nums flex-none"
          :class="
            hoveredIndex === item.displayIndex || expandedIndex === item.displayIndex
              ? 'bg-lx-accent text-lx-on-accent'
              : 'bg-lx-primary/10 text-lx-primary'
          "
        >
          {{ pad2(item.displayIndex) }}
        </span>
        <p
          class="m-0 min-w-0 flex-1 text-xs leading-snug text-lx-primary"
          :class="expandedIndex === item.displayIndex ? 'whitespace-pre-wrap break-words' : 'truncate'"
        >
          {{ item.comment }}
        </p>

        <button
          v-if="item.cropUrl"
          type="button"
          class="rounded-md overflow-hidden border border-lx-border-subtle bg-lx-surface-sunken flex-none p-0 cursor-zoom-in hover:opacity-90 transition"
          :class="expandedIndex === item.displayIndex ? 'w-14 h-[38px]' : 'w-7 h-5'"
          :title="`查看 ${pad2(item.displayIndex)} 局部裁剪图`"
          @click.stop="openCropPreview(item.cropUrl, item.displayIndex)"
        >
          <img
            :src="item.cropUrl"
            :alt="`批注 ${pad2(item.displayIndex)} 局部裁剪`"
            class="block w-full h-full object-cover"
          />
        </button>
      </div>
    </div>
  </div>
</template>
