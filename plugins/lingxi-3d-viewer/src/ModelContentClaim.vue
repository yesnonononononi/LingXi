<script setup lang="ts">
import type {PreviewPanelContentOwner} from './contract';

/**
 * 占位认领组件：挂在 `preview.panel.content` 链上。
 *
 * <p>实际 3D 视口由 `preview.panel.overlay` 常驻层渲染，避免切走标签时销毁 WebGL 上下文与编辑栈；
 * 这里返回空占位仅用于压制宿主默认的文本/二进制兜底视图。</p>
 */
defineProps<PreviewPanelContentOwner>();
</script>

<template>
  <div :class="$style.claim" aria-hidden="true" />
</template>

<style module>
.claim {
  width: 100%;
  height: 100%;
}
</style>
