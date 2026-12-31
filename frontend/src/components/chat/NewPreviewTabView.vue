<script setup lang="ts">
import type {PlanPreviewTab} from '../../types/previewPanel';
import {useI18n} from '../../i18n';

/**
 * 「文件预览」标签页的空白态。
 *
 * <p>空白页只保留「文件」卡片这一个入口 —— 打开文件的动作已经全落在左侧工作区目录树上，
 * 其余入口（地址栏、审查、插件卡片、已打开文件清单）都不再占这块地方；剩下的空间给
 * 「暂无内容」空态占位。</p>
 */
defineProps<{
  planTabs: PlanPreviewTab[];
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'openFiles'): void;
  (e: 'activatePlan', id: string): void;
}>();

const { t } = useI18n();
</script>

<template>
  <div class="new-tab-view" :class="{ 'is-dark': isDark }">
    <div class="new-tab-content">
      <section class="new-tab-section">
        <h3 class="section-label">{{ t('filePreview.toolsTitle') }}</h3>
        <div class="tools-grid">
          <button type="button" class="tool-card" data-testid="new-tab-open-files" @click="emit('openFiles')">
            <span class="tool-icon">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" d="M3.5 7.5A1.5 1.5 0 0 1 5 6h4l1.5 2h8A1.5 1.5 0 0 1 20 9.5v8A1.5 1.5 0 0 1 18.5 19H5a1.5 1.5 0 0 1-1.5-1.5z" />
              </svg>
            </span>
            <span class="tool-meta">
              <span class="tool-title">{{ t('filePreview.openFilesTool') }}</span>
              <span class="tool-desc">{{ t('filePreview.openFilesDesc') }}</span>
            </span>
          </button>
        </div>
      </section>

      <section v-if="planTabs.length" class="new-tab-section">
        <h3 class="section-label">{{ t('filePreview.openPlanTool') }}</h3>
        <div class="tools-grid">
          <button
            v-for="plan in planTabs"
            :key="plan.id"
            type="button"
            class="tool-card"
            @click="emit('activatePlan', plan.id)"
          >
            <span class="tool-icon">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" d="M9 12h6m-6 4h6m2 5H7a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5.586a1 1 0 0 1 .707.293l5.414 5.414a1 1 0 0 1 .293.707V19a2 2 0 0 1-2 2Z" />
              </svg>
            </span>
            <span class="tool-meta">
              <span class="tool-title">{{ plan.title }}</span>
              <span class="tool-desc">{{ t('filePreview.openPlanDesc') }}</span>
            </span>
          </button>
        </div>
      </section>

      <div class="empty-state" data-testid="file-preview-empty">
        <svg class="empty-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" d="M13.5 2.75H7A2.25 2.25 0 0 0 4.75 5v14A2.25 2.25 0 0 0 7 21.25h10A2.25 2.25 0 0 0 19.25 19V8.5z" />
          <path stroke-linecap="round" stroke-linejoin="round" d="M13.5 2.75V8.5h5.75M8.5 13h7M8.5 16.5h4.5" />
        </svg>
        <p class="empty-text">{{ t('filePreview.emptyContent') }}</p>
      </div>
    </div>
  </div>
</template>

<style scoped>
.new-tab-view {
  display: flex;
  flex-direction: column;
  flex: 1 1 0%;
  min-height: 0;
  min-width: 0;
  background: var(--file-bg, #fff);
  color: inherit;
}
.new-tab-content {
  flex: 1 1 0%;
  min-height: 0;
  overflow-y: auto;
  padding: 24px 22px;
  display: flex;
  flex-direction: column;
  gap: 24px;
}
.new-tab-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.section-label {
  margin: 0;
  font-size: var(--lx-font-size-sm, 12px);
  font-weight: 600;
  color: var(--file-muted, #71717a);
}
.tools-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
  gap: 10px;
}
.tool-card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: transparent;
  color: inherit;
  text-align: left;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease;
  min-width: 0;
}
.tool-card:hover {
  background: var(--file-tab, #f4f4f5);
}
.tool-icon {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: var(--file-tab, #f4f4f5);
  color: var(--file-muted, #71717a);
  flex-shrink: 0;
}
.tool-icon svg {
  width: 15px;
  height: 15px;
}
.tool-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}
.tool-title {
  font-size: var(--lx-font-size-md, 13px);
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tool-desc {
  font-size: var(--lx-font-size-xs, 11px);
  color: var(--file-muted, #71717a);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.empty-state {
  flex: 1 1 auto;
  min-height: 160px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--file-muted, #71717a);
}
.empty-icon {
  width: 44px;
  height: 44px;
}
.empty-text {
  margin: 0;
  font-size: var(--lx-font-size-md, 13px);
}
</style>
