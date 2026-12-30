<script setup lang="ts">
import {computed} from 'vue';
import type {PreviewPanelOverlayOwner} from './contract';
import {is3DModelPath, PLUGIN_ID} from './host';
import ModelViewport from './ModelViewport.vue';

/**
 * 3D 模型常驻层。
 *
 * <p>同时承接两类标签：插件主动打开的 3D 标签，以及在对话/目录树里点开的本地 3D 文件标签
 * （`.glb` / `.gltf` / `.fbx` / `.obj` / `.stl`）。挂在 `preview.panel.overlay` 下用 `v-show`
 * 保持常驻，切走标签时不会销毁 WebGL 上下文、编辑结果与撤销栈。</p>
 */
const props = defineProps<PreviewPanelOverlayOwner>();

interface ModelPaneSpec {
  readonly key: string;
  readonly pluginTabId?: string;
  readonly filePath?: string;
}

const panes = computed<ModelPaneSpec[]>(() => {
  const result: ModelPaneSpec[] = [];
  for (const tab of props.tabs) {
    if (tab.kind === 'plugin' && tab.pluginId === PLUGIN_ID) {
      const data = tab.data as {filePath?: unknown} | undefined;
      result.push({
        key: tab.key,
        pluginTabId: tab.targetId,
        filePath: typeof data?.filePath === 'string' ? data.filePath : undefined,
      });
    } else if (tab.kind === 'file' && is3DModelPath(tab.address || tab.title)) {
      result.push({
        key: tab.key,
        filePath: tab.address || tab.title,
      });
    }
  }
  return result;
});

const activeKey = computed(() => props.activeTabKey);
</script>

<template>
  <div :class="$style.layer">
    <ModelViewport
      v-for="pane in panes"
      v-show="pane.key === activeKey"
      :key="pane.key"
      :tab-key="pane.key"
      :plugin-tab-id="pane.pluginTabId"
      :file-path="pane.filePath"
      :session-id="props.sessionId ?? null"
      :actions="props.actions"
      :active="pane.key === activeKey"
      :is-dark="props.isDark"
    />
  </div>
</template>

<style module>
/* 常驻层自身不拦事件，仅对激活的 3D 视口开启指针交互 */
.layer {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.layer > * {
  pointer-events: auto;
}
</style>
