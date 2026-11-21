<script setup lang="ts">
import {watch} from 'vue';
import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';
import logoUrl from '../../assets/lingxi-agent-logo.png';

const { isDark } = useTheme();
const isMac = window.electronAPI?.platform === 'darwin';

watch(isDark, value => {
  void window.electronAPI?.setTitleBarTheme?.(value).catch(error => {
    console.warn('同步标题栏主题失败:', error);
  });
}, { immediate: true });
</script>

<template>
  <header data-slot="desktop-titlebar" class="desktop-titlebar" :class="{ 'is-light': !isDark, 'is-mac': isMac }">
    <div class="titlebar-content">
      <img :src="logoUrl" alt="" class="titlebar-logo" draggable="false" />
      <span class="titlebar-name">LX</span>
      <span class="titlebar-divider" aria-hidden="true"></span>
      <span class="titlebar-caption">{{ t('app.titlebar') }}</span>
    </div>
  </header>
</template>

<style scoped>
.desktop-titlebar {
  height: 36px;
  flex-shrink: 0;
  color: var(--lx-text-muted);
  background: var(--lx-canvas-subtle);
  border-bottom: 1px solid var(--lx-border-subtle);
  user-select: none;
  -webkit-app-region: drag;
  transition: background-color 180ms ease, border-color 180ms ease;
}

.titlebar-content {
  display: flex;
  align-items: center;
  gap: 9px;
  height: 100%;
  margin-left: env(titlebar-area-x, 0px);
  width: env(titlebar-area-width, calc(100% - 150px));
  padding: 0 14px;
  overflow: hidden;
  white-space: nowrap;
}

.titlebar-logo {
  width: 18px;
  height: 18px;
  object-fit: contain;
}

.titlebar-name {
  color: var(--lx-text-primary-soft);
  font-size: var(--lx-font-size-md);
  font-weight: 600;
  letter-spacing: 0.04em;
}

.titlebar-divider {
  width: 1px;
  height: 11px;
  margin: 0 2px;
  background: var(--lx-border-default);
}

.titlebar-caption {
  overflow: hidden;
  text-overflow: ellipsis;
  color: var(--lx-text-muted);
  font-size: var(--lx-font-size-sm);
  letter-spacing: 0.03em;
}

.is-mac .titlebar-content {
  padding-left: 80px;
}
</style>
