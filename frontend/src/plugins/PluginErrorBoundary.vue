<script setup lang="ts">
/**
 * 插件独立页面错误边界：隔离非 `<SlotOutlet>` 渲染的插件组件（如设置页签）。
 *
 * <p>捕获子组件 `setup` / `render` / 生命周期异常并展示可恢复提示，避免单个插件崩溃
 * 拖垮整个宿主弹窗，使用户仍可切回「插件」页签停用或卸载异常插件。</p>
 */
import {onErrorCaptured, ref, watch} from 'vue';

const props = defineProps<{
  pluginId?: string;
  resetKey?: string | number;
  label?: string;
}>();

const errorMessage = ref<string | null>(null);

watch(
  () => props.resetKey,
  () => {
    errorMessage.value = null;
  },
);

onErrorCaptured((err) => {
  errorMessage.value = err instanceof Error ? err.message : String(err);
  console.error(`[PluginErrorBoundary] 插件页面渲染异常: plugin=${props.pluginId ?? 'unknown'}`, err);
  return false;
});
</script>

<template>
  <div
    v-if="errorMessage !== null"
    role="alert"
    class="rounded-xl border border-lx-border bg-lx-surface-subtle p-4 text-sm text-lx-primary"
  >
    <div class="font-medium">{{ label ? `${label} 渲染失败` : '插件页面渲染失败' }}</div>
    <p class="mt-1 text-xs text-lx-secondary break-all">{{ errorMessage }}</p>
    <p class="mt-2 text-xs text-lx-muted">可前往「插件」页签停用或卸载该插件。</p>
  </div>
  <slot v-else />
</template>
