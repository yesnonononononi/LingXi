<script setup lang="ts">
/**
 * Markdown 表格容器：提供右上角悬停收展按钮与可键盘聚焦的横向滚动区。
 *
 * <p>展开态是外部输入，由 {@link MarkdownContent} 按「正文里第几个表格」持有 —— 流式收尾时
 * 正文重排会换掉表格所在顶层块的 key，组件实例被重建，状态留在组件里就会跟着丢。
 * 按钮可见性与突破列宽后的对称尺寸由外层 {@code .lx-chat-canvas} 容器查询驱动。</p>
 */
import {computed} from 'vue';
import {t} from '../../i18n';

const props = defineProps<{ expanded: boolean }>();
const emit = defineEmits<{ toggle: [value: boolean] }>();

const toggleLabel = computed(() => props.expanded ? t('markdown.collapseTable') : t('markdown.expandTable'));
</script>

<template>
  <div class="lx-md-table" :class="{ 'is-expanded': props.expanded }">
    <button
      type="button"
      class="lx-md-table__toggle"
      data-testid="markdown-table-expand-toggle"
      :aria-expanded="props.expanded"
      :aria-label="toggleLabel"
      :title="toggleLabel"
      @click.stop="emit('toggle', !props.expanded)"
    >
      <svg v-if="!props.expanded" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <path d="M18 8l4 4-4 4M6 8l-4 4 4 4M2 12h20" />
      </svg>
      <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <path d="M4 12h6m0 0-3-3m3 3-3 3M20 12h-6m0 0 3-3m-3 3 3 3" />
      </svg>
    </button>
    <div class="lx-md-table__scroll" tabindex="0" role="region" :aria-label="t('markdown.tableRegion')">
      <slot />
    </div>
  </div>
</template>
