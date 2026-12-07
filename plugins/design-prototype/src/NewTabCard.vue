<script setup lang="ts">
import {hostContext} from './host';
import {ICON_PATH, type OpenCanvasOptions, openDesignCanvas} from './designTabs';
import type {PreviewNewTabCardOwner} from './contract';

/**
 * 新标签页上的「设计原型」入口卡片。
 *
 * <p>卡片由插件贡献而不是宿主写死：插件停用后卡片跟着消失，不会留下点了没反应的死入口。
 * 点击时用 `replaceKey` 顶掉当前这张空白页，用户看到的是「原地变身」而不是又多开一页。</p>
 */
const props = defineProps<PreviewNewTabCardOwner>();

function open(): void {
  const options: OpenCanvasOptions = {replaceKey: props.tabId ? `new:${props.tabId}` : undefined};
  openDesignCanvas(hostContext(), options);
}
</script>

<template>
  <button
    type="button"
    :class="$style.card"
    data-testid="new-tab-open-design"
    title="设计原型：打开画布编辑 HTML 并落盘到工作区"
    @click="open"
  >
    <span :class="$style.icon">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
        <path stroke-linecap="round" stroke-linejoin="round" :d="ICON_PATH" />
      </svg>
    </span>
    <span :class="$style.meta">
      <span :class="$style.title">设计原型</span>
      <span :class="$style.desc">在画布上选中组件、改样式，保存到工作区后交给 AI 继续迭代</span>
    </span>
  </button>
</template>

<style module>
.card { display: flex; align-items: center; gap: 10px; padding: 10px 12px; border: 1px solid var(--file-line, #e4e4e7); border-radius: 10px; background: transparent; color: inherit; text-align: left; cursor: pointer; min-width: 0; transition: background-color 150ms ease; }
.card:hover { background: var(--file-tab, #f4f4f5); }
.icon { display: grid; place-items: center; width: 28px; height: 28px; border-radius: 8px; background: var(--file-tab, #f4f4f5); color: var(--file-muted, #71717a); flex-shrink: 0; }
.icon svg { width: 15px; height: 15px; }
.meta { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.title { font-size: var(--lx-font-size-md, 13px); font-weight: 500; }
.desc { font-size: var(--lx-font-size-xs, 11px); color: var(--file-muted, #71717a); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
