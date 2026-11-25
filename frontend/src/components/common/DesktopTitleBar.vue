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
  /* 与 electron/main.cjs 的 titleBarOverlay.height 是同一条带；内容区由 .desktop-content 的
     padding-top 让开它（CSS 侧唯一定义点是 App.vue 的 --lx-titlebar-height） */
  height: var(--lx-titlebar-height, 36px);
  background: transparent;
  user-select: none;
  -webkit-app-region: drag;
}
</style>
