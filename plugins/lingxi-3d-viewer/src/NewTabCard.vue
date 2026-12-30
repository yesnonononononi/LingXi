<script setup lang="ts">
import type {PreviewNewTabCardOwner} from './contract';
import {createModelTab, MODEL_3D_ICON, useHostContext} from './host';
import {t} from './i18n';

/** 新标签页上的「3D 模型」入口卡片。 */
const props = defineProps<PreviewNewTabCardOwner>();
const ctx = useHostContext();

function open(): void {
  createModelTab(ctx, {replaceKey: props.tabId ? `new:${props.tabId}` : undefined});
}
</script>

<template>
  <button
    type="button"
    :class="$style.card"
    data-testid="new-tab-open-3d-viewer"
    :title="t('model3dPlugin.newTabCardTooltip')"
    @click="open"
  >
    <span :class="$style.icon">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
        <path stroke-linecap="round" stroke-linejoin="round" :d="MODEL_3D_ICON" />
      </svg>
    </span>
    <span :class="$style.meta">
      <span :class="$style.title">{{ t('model3dPlugin.newTabCardTitle') }}</span>
      <span :class="$style.desc">{{ t('model3dPlugin.newTabCardDesc') }}</span>
    </span>
  </button>
</template>

<style module>
.card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--file-line, #e4e4e7);
  border-radius: 10px;
  background: transparent;
  color: inherit;
  text-align: left;
  cursor: pointer;
  min-width: 0;
  transition: background-color 150ms ease;
}

.card:hover {
  background: var(--file-tab, #f4f4f5);
}

.icon {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: var(--file-tab, #f4f4f5);
  color: var(--file-muted, #71717a);
  flex-shrink: 0;
}

.icon svg {
  width: 15px;
  height: 15px;
}

.meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}

.title {
  font-size: var(--lx-font-size-md, 13px);
  font-weight: 500;
}

.desc {
  font-size: var(--lx-font-size-xs, 11px);
  color: var(--file-muted, #71717a);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
