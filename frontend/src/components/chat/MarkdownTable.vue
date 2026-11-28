<script setup lang="ts">
/**
 * Markdown 表格容器：提供右上角悬停收展按钮与可键盘聚焦的横向滚动区。
 *
 * <p>展开状态收敛在组件内部，由 {@link MarkdownContent} 以稳定的顶层块 key 挂载，
 * 从而在流式追加行、主题切换或 {@code staticBlockCache} 复用时保留用户已切换的展开态。
 * 按钮可见性与突破列宽后的对称尺寸由外层 {@code .lx-chat-canvas} 容器查询驱动。</p>
 */
import {computed, ref} from 'vue';
import {t} from '../../i18n';

const expanded = ref(false);
const toggleLabel = computed(() => expanded.value ? t('markdown.collapseTable') : t('markdown.expandTable'));
</script>

<template>
  <div class="lx-md-table" :class="{ 'is-expanded': expanded }">
    <button
      type="button"
      class="lx-md-table__toggle"
      data-testid="markdown-table-expand-toggle"
      :aria-expanded="expanded"
      :aria-label="toggleLabel"
      :title="toggleLabel"
      @click.stop="expanded = !expanded"
    >
      <svg v-if="!expanded" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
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
