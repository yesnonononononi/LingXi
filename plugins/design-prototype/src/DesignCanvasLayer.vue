<script setup lang="ts">
import {computed} from 'vue';
import DesignCanvasPreview from './canvas/DesignCanvasPreview.vue';
import {PLUGIN_ID, type DesignCanvasData} from './designTabs';
import type {PreviewPanelOverlayOwner, PluginTabView} from './contract';

/**
 * 画布常驻层：一页画布对应一个 `DesignCanvasPreview`，全部常驻、只显激活那张。
 *
 * <p>挂内容区就会被「切走即卸载」清掉未保存画稿与撤销栈，所以必须挂在
 * `preview.panel.overlay` 上自己按 `activeTabKey` 做 `v-show`。层本身不吃指针事件，
 * 每个画布根元素自己开回 `auto`。</p>
 */
const props = defineProps<PreviewPanelOverlayOwner>();

const canvasTabs = computed(() =>
  props.tabs.filter((tab: PluginTabView) => tab.pluginId === PLUGIN_ID)
);

function tabData(tab: PluginTabView): DesignCanvasData {
  return (tab.data ?? {}) as DesignCanvasData;
}

function handleSendToChat(payload: {prompt: string; files?: File[]; autoSend?: boolean}): void {
  props.actions.sendToChat(payload);
}
</script>

<template>
  <div :class="$style.layer">
    <DesignCanvasPreview
      v-for="tab in canvasTabs"
      v-show="tab.key === props.activeTabKey"
      :key="tab.key"
      :active="tab.key === props.activeTabKey"
      :initialContent="tabData(tab).initialContent"
      :initialFileName="tabData(tab).fileName"
      :sessionId="props.sessionId"
      :ensureSession="props.ensureSession"
      @sendToChat="handleSendToChat"
    />
  </div>
</template>

<style module>
.layer { position: absolute; inset: 0; pointer-events: none; }
/* 宿主面板把内容列铺满：每张画布都绝对定位占满常驻层，由 v-show 决定谁可见 */
.layer > * { position: absolute; inset: 0; pointer-events: auto; }
</style>
