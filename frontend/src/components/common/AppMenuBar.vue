<script setup lang="ts">
/**
 * 左上角标题栏菜单条：一排文字页签，点开是下拉动作（参考资料那套「应用菜单挂左上角」布局的仿制品）。
 *
 * <p>只负责渲染 {@link ./appMenuBar.ts} 交过来的分组；动作从哪来、文案怎么写都在那边。
 * 浮层复用 `ActionMenu`（role=menu、键盘、视口夹取、模态框内挂载都已经在里面），这里不重复造一套。</p>
 */
import ActionMenu from './ActionMenu.vue';
import type {MenuBarGroup} from './appMenuBar';

defineProps<{
  readonly groups: readonly MenuBarGroup[];
}>();
</script>

<template>
  <div class="app-menu-bar" data-slot="app-menu-bar">
    <ActionMenu
      v-for="group in groups"
      :key="group.key"
      :items="group.items"
      :label="group.label"
      trigger-variant="text"
      align="start"
      @open="group.onOpen?.()"
    >
      <template #trigger>{{ group.label }}</template>
    </ActionMenu>
  </div>
</template>

<style scoped>
.app-menu-bar {
  display: flex;
  align-items: center;
  gap: 2px;
  min-width: 0;
  /* 标题栏条带整体是窗口拖动区，菜单按钮必须自己退出拖动区，否则点不动 */
  -webkit-app-region: no-drag;
}
</style>
