<script setup lang="ts">
import {onBeforeUnmount, onMounted, ref} from 'vue';
import {getCurrentWindow} from '@tauri-apps/api/window';
import {isTauriRuntime} from '../../utils/tauriBridge';

const inTauri = isTauriRuntime();
const isMaximized = ref(false);
let unlistenResize: (() => void) | null = null;

async function syncMaximized(): Promise<void> {
  if (!inTauri) return;
  try {
    isMaximized.value = await getCurrentWindow().isMaximized();
  } catch {
    // 忽略窗口查询瞬态异常
  }
}

async function minimizeWindow(): Promise<void> {
  await getCurrentWindow().minimize();
}

async function toggleMaximizeWindow(): Promise<void> {
  await getCurrentWindow().toggleMaximize();
  await syncMaximized();
}

async function closeWindow(): Promise<void> {
  await getCurrentWindow().close();
}

onMounted(async () => {
  if (!inTauri) return;
  await syncMaximized();
  unlistenResize = await getCurrentWindow().onResized(() => {
    void syncMaximized();
  });
});

onBeforeUnmount(() => {
  unlistenResize?.();
  unlistenResize = null;
});
</script>

<template>
  <!-- 拖动靠 Tauri 的 data-tauri-drag-region（左键 start_dragging、双击切换最大化）。
       不要改回 -webkit-app-region: drag：那会把这条带子变成原生标题栏，
       右键会弹出 Win32 系统菜单（还原 / 移动 / 大小 …）。 -->
  <header
    data-slot="desktop-titlebar"
    class="desktop-titlebar"
    :class="{ 'is-tauri': inTauri }"
    :data-tauri-drag-region="inTauri ? '' : undefined"
    aria-hidden="true"
  />
  <!-- Tauri 下无原生 titleBarOverlay，右侧三键独立固定在顶层（z-50，高于 ChatTopBar 的 z-40），
       宽度 138px 正好落进 ChatTopBar 预留的 padding-right: 140px，不挡左上角菜单也不抢中段拖拽。 -->
  <div v-if="inTauri" class="tauri-window-controls">
    <button type="button" class="tauri-win-btn" title="最小化" aria-label="最小化" @click="minimizeWindow">
      <svg viewBox="0 0 10 10" width="10" height="10" aria-hidden="true">
        <path d="M1 5h8" stroke="currentColor" stroke-width="1" fill="none" />
      </svg>
    </button>
    <button
      type="button"
      class="tauri-win-btn"
      :title="isMaximized ? '还原' : '最大化'"
      :aria-label="isMaximized ? '还原' : '最大化'"
      @click="toggleMaximizeWindow"
    >
      <svg v-if="!isMaximized" viewBox="0 0 10 10" width="10" height="10" aria-hidden="true">
        <rect x="1.5" y="1.5" width="7" height="7" stroke="currentColor" stroke-width="1" fill="none" />
      </svg>
      <svg v-else viewBox="0 0 10 10" width="10" height="10" aria-hidden="true">
        <path d="M3 1.5h5.5V7M1.5 3h5.5v5.5H1.5z" stroke="currentColor" stroke-width="1" fill="none" />
      </svg>
    </button>
    <button
      type="button"
      class="tauri-win-btn tauri-win-btn-close"
      title="关闭"
      aria-label="关闭"
      @click="closeWindow"
    >
      <svg viewBox="0 0 10 10" width="10" height="10" aria-hidden="true">
        <path d="M1.5 1.5l7 7M8.5 1.5l-7 7" stroke="currentColor" stroke-width="1" fill="none" />
      </svg>
    </button>
  </div>
</template>

<style scoped>
.desktop-titlebar {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  z-index: 20;
  /* 与 Tauri 窗口标题栏高度保持一致；内容区由 .desktop-content 的
     padding-top 让开它（CSS 侧唯一定义点是 App.vue 的 --lx-titlebar-height） */
  height: var(--lx-titlebar-height, 36px);
  background: transparent;
  user-select: none;
}

.desktop-titlebar.is-tauri {
  right: 138px;
}

.tauri-window-controls {
  position: fixed;
  top: 0;
  right: 0;
  z-index: 50;
  height: var(--lx-titlebar-height, 36px);
  display: flex;
  align-items: stretch;
  user-select: none;
}

.tauri-win-btn {
  width: 46px;
  height: 100%;
  border: none;
  background: transparent;
  color: var(--color-text-secondary, #555);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background-color 0.12s ease, color 0.12s ease;
}

.tauri-win-btn:hover {
  background-color: rgba(128, 128, 128, 0.14);
  color: var(--color-text-primary, #111);
}

.tauri-win-btn-close:hover {
  background-color: #e81123;
  color: #fff;
}
</style>
