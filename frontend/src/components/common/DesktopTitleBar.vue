<script setup lang="ts">
import {watch} from 'vue';
import {useTheme} from '../../composables/useTheme';

const { isDark } = useTheme();

watch(isDark, value => {
  void window.electronAPI?.setTitleBarTheme?.(value).catch(error => {
    console.warn('同步标题栏主题失败:', error);
  });
}, { immediate: true });
</script>

<template>
  <header data-slot="desktop-titlebar" class="desktop-titlebar" aria-hidden="true" />
</template>

<style scoped>
.desktop-titlebar {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  z-index: 20;
  height: 36px;
  background: transparent;
  user-select: none;
  -webkit-app-region: drag;
}
</style>
