<script setup lang="ts">
/**
 * 按文件名后缀渲染的 16×16 符号极简 SVG 图标（Scheme A）。
 *
 * <p>图标匹配与矢量定义来自 `utils/fileExtensionIcons.ts`，本组件只负责声明式绘制与明暗色切换，
 * 无需外部传入 `isDark`：跟随根节点 `:root`（暗色默认）与 `html.light / html[data-theme="light"]`
 * 自动切换对比度校准后的语义色。</p>
 */
import {computed} from 'vue';
import {resolveFileExtensionIcon} from '../../utils/fileExtensionIcons';

const props = withDefaults(defineProps<{
  /** 文件名或路径（支持相对/绝对路径）。 */
  name?: string | null;
  /** 是否为目录项。 */
  dir?: boolean;
  /** 目录是否处于展开态。 */
  open?: boolean;
}>(), {
  name: '',
  dir: false,
  open: false,
});

const spec = computed(() =>
  resolveFileExtensionIcon(props.name, { dir: props.dir, open: props.open }),
);

const colorVars = computed(() => ({
  '--lx-fi-dark': spec.value.colorDark,
  '--lx-fi-light': spec.value.colorLight,
}));
</script>

<template>
  <svg
    class="lx-file-ext-icon"
    viewBox="0 0 16 16"
    :style="colorVars"
    :data-file-icon="spec.id"
    aria-hidden="true"
  >
    <component
      :is="shape.tag"
      v-for="(shape, idx) in spec.shapes"
      :key="idx"
      v-bind="shape.attrs"
    />
  </svg>
</template>

<style scoped>
.lx-file-ext-icon {
  display: inline-block;
  width: 15px;
  height: 15px;
  flex-shrink: 0;
  vertical-align: middle;
  color: var(--lx-fi-dark);
}
:global(html.light) .lx-file-ext-icon,
:global(html[data-theme="light"]) .lx-file-ext-icon {
  color: var(--lx-fi-light);
}
@media (forced-colors: active) {
  .lx-file-ext-icon {
    color: CanvasText;
  }
}
</style>
