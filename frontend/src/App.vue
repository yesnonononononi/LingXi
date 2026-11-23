<script setup lang="ts">
import {onBeforeUnmount, onMounted, provide} from 'vue'
import {useApplicationSessionStore} from './stores/applicationSessionStore'
import ConfirmModal from './components/common/ConfirmModal.vue'
import ContextMenu from './components/common/ContextMenu.vue'
import DesktopTitleBar from './components/common/DesktopTitleBar.vue'
import SlotOutlet from './extensions/slots/SlotOutlet.vue'
import {isElectron} from './utils/platform'
import {useSettingsSync} from './composables/useSettingsSync'
import {useProjectPagePreview} from './composables/useProjectPagePreview'
import {syncBrowserMcpOnStartup} from './composables/useBrowserMcp'
import {PROJECT_PAGE_PREVIEW_KEY} from './types/projectPagePreview'
import {runGlobalShortcutHooks} from './plugins/pluginHost'

const hasDesktopTitleBar = isElectron() && window.electronAPI?.customTitleBar === true
const applicationSessions = useApplicationSessionStore()
// 设置真源在服务端，多窗口各持一份镜像：挂载时接上「焦点回读 + 广播回读」。
useSettingsSync()
// 浏览器面板具有独立于会话与 ChatView 的应用级生命周期，避免切会话或切路由时销毁已打开的网页。
const pagePreview = useProjectPagePreview()
provide(PROJECT_PAGE_PREVIEW_KEY, pagePreview)

const handleGlobalPluginKeydown = (event: KeyboardEvent) => {
  if (runGlobalShortcutHooks(event)) {
    event.preventDefault()
  }
}

onMounted(() => {
  applicationSessions.start()
  void syncBrowserMcpOnStartup()
  window.addEventListener('keydown', handleGlobalPluginKeydown)
})
onBeforeUnmount(() => {
  applicationSessions.close()
  window.removeEventListener('keydown', handleGlobalPluginKeydown)
})
</script>

<template>
  <div :class="{ 'desktop-shell': hasDesktopTitleBar }">
    <SlotOutlet v-if="hasDesktopTitleBar" name="shell.titlebar" kind="single">
      <DesktopTitleBar />
    </SlotOutlet>
    <main :class="{ 'desktop-content': hasDesktopTitleBar }">
      <router-view />
    </main>
    <div class="pointer-events-none fixed inset-0 z-40">
      <SlotOutlet name="shell.overlay" kind="list" />
    </div>
    <ConfirmModal />
    <ContextMenu />
  </div>
</template>

<style>
/* 桌面壳与聊天页是整屏固定视口应用，禁止 html/body 出现根级滚动条（/models 在桌面壳内由 .desktop-content 滚动，Web 端无 .lx-chat-shell 时仍可正常滚动） */
html:has(.desktop-shell),
html:has(.desktop-shell) body,
html:has(.lx-chat-shell),
html:has(.lx-chat-shell) body {
  overflow: hidden;
}

.desktop-shell {
  height: 100dvh;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  /* 顶部标题栏条带高度：唯一定义点（CSS 侧）。DesktopTitleBar 的高度和内容区的让位都读它。
     必须与 electron/main.cjs 里 `titleBarOverlay.height` 一致 —— 那条是系统画窗口按钮的
     可点击区域，对不上就等于留了一块别人看不见、用户点不动的死区。 */
  --lx-titlebar-height: 36px;
}

/* 桌面壳的内容高度由 `.desktop-content`（flex: 1; min-height: 0）决定，粒度挂在根容器的尺寸类上：
   `h-dvh` / `min-h-dvh` 就是这条约定的锚点 —— 页面根容器把尺寸类改成别的名字，
   这里会静默失效（内容被标题栏压住），改动时两边一起改。
   用 height: 100% 而不是 calc(100dvh - 36px)，避免高 DPI 缩放下亚像素舍入差 1px 触发 .desktop-content 纵向滚动条。 */
.desktop-shell .h-dvh {
  height: 100%;
}

.desktop-content {
  flex: 1;
  min-height: 0;
  overflow-x: hidden;
  overflow-y: auto;
  /* 顶部让位：标题栏是透明覆盖层（内容与壁纸从 y=0 起铺，玻璃才有连续感），但它和
     系统窗口按钮一起压在窗口最上面那条 36px 上 —— 应用自己的顶部 chrome（会话标题栏、
     侧栏 Logo 行、用量审计入口）必须整体挪到这条带下面，否则入口会被压在窗口按钮底下、
     点击还会落到拖动区。背景层是 `fixed`，不受这条内边距影响，条带照样有壁纸。 */
  padding-top: var(--lx-titlebar-height, 0px);
}

.desktop-content:has(> .h-dvh) {
  overflow-y: hidden;
}

/* 聊天页自己让位，容器别再替它让一次：聊天页各列各自决定条带怎么处理（侧栏让开整列，
   右侧面板表面铺到窗口顶），只有内容退开 36px。其它页面（/models 等）没有这种整列表面，
   继续由 .desktop-content 统一让位。 */
.desktop-content:has(> .lx-chat-shell) {
  padding-top: 0;
}

/* 顶部标题栏条带让位：在「有表面」的列上用它，表面（背景/边框/虚化）照旧铺满整列到窗口顶，
   内容整体退到条带下方。没有表面的列同样用它让内容退开，条带里露出画布/壁纸。
   列内绝对定位元素不会跟着退，必须自己用 calc(var(--lx-titlebar-height, 0px) + 原偏移) 抬高。 */
.lx-titlebar-inset {
  padding-top: var(--lx-titlebar-height, 0px);
}

/* 标题栏条带「净空」：与 .lx-titlebar-inset 相对 —— 那条是「表面铺到窗口顶、只有内容退开」，
   这条是「表面本身也让开」，条带里一格底色都不画，直接露出画布/壁纸。
   侧栏用它：顶部那条带必须纯透明，玻璃表面（带 alpha + 虚化）压进去就会把壁纸闷成一块暗色，
   看上去像「侧栏盖住了顶栏」。高度必须写成 calc 而不是 h-full + margin，否则多出 36px 撑出底边。
   显式 height 也顺带让 flex 的 stretch 不再参与，元素底部才有确定落点。 */
.lx-titlebar-clear {
  margin-top: var(--lx-titlebar-height, 0px);
  height: calc(100% - var(--lx-titlebar-height, 0px));
}

/* 条带本身的高度：有东西要浮回条带里（如侧栏的 Logo 行）就用它，别在组件里再写一遍 36px。
   fixed 定位的浮层靠它对齐 --lx-titlebar-height，条带高度一改两边同时跟着走。 */
.lx-titlebar-band {
  height: var(--lx-titlebar-height, 0px);
}

.desktop-shell .min-h-dvh {
  min-height: 100%;
}

/* 全局样式覆盖 */
body {
  margin: 0;
  transition: background-color 420ms ease, color 420ms ease;
}

/* 画布底与正文色只走令牌：主题包换 --lx-canvas / --lx-text-primary 时，
   body 首屏这一层也是同样的色，不会再出现「令牌改了、体底还是黑的」 */
html.dark body,
body.dark,
html.light body,
body.light {
  background-color: var(--lx-canvas);
  color: var(--lx-text-primary);
}
</style>
