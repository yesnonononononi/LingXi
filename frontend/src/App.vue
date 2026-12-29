<script setup lang="ts">
import {onBeforeUnmount, onMounted, provide, watch} from 'vue'
import {useApplicationSessionStore} from './stores/applicationSessionStore'
import {useUserConfigStore} from './stores/userConfigStore'
import ConfirmModal from './components/common/ConfirmModal.vue'
import DirectoryPickerModal from './components/common/DirectoryPickerModal.vue'
import RemotePairingModal from './components/common/RemotePairingModal.vue'
import ContextMenu from './components/common/ContextMenu.vue'
import LxToast from './components/common/LxToast.vue'
import UpdateNoticeCard from './components/common/UpdateNoticeCard.vue'
import AskAiPopover from './components/chat/AskAiPopover.vue'
import DesktopTitleBar from './components/common/DesktopTitleBar.vue'
import SlotOutlet from './extensions/slots/SlotOutlet.vue'
import {isDesktop, openBackendLogDir} from './utils/platform'
import {useSettingsSync} from './composables/useSettingsSync'
import {useProjectPagePreview} from './composables/useProjectPagePreview'
import {syncBrowserMcpOnStartup} from './composables/useBrowserMcp'
import {useBackendBootGate} from './composables/useBackendBootGate'
import BackendBootScreen from './components/common/BackendBootScreen.vue'
import {PROJECT_PAGE_PREVIEW_KEY} from './types/projectPagePreview'
import {runGlobalShortcutHooks} from './plugins/pluginHost'
import {
  installShortcutDispatcher,
  setShortcutFallbackHandler,
  uninstallShortcutDispatcher
} from './composables/useShortcuts'

const hasDesktopTitleBar = isDesktop() && window.desktopAPI?.customTitleBar === true
const applicationSessions = useApplicationSessionStore()
// 首屏门控：后端能接请求之前不挂载业务页面，否则会话/工作区/模型的首批请求全打进一个还没起来的端口。
const {phase: bootPhase, failure: bootFailure, retry: retryBackend, enterAnyway} = useBackendBootGate()
// 设置真源在服务端，多窗口各持一份镜像：挂载时接上「焦点回读 + 广播回读」。
useSettingsSync()
// 浏览器面板具有独立于会话与 ChatView 的应用级生命周期，避免切会话或切路由时销毁已打开的网页。
const pagePreview = useProjectPagePreview()
provide(PROJECT_PAGE_PREVIEW_KEY, pagePreview)

/** 后端就绪后的应用级消费：会话状态流与内置浏览器 MCP 都要打在已经可以服务的端口上。 */
let backendConsumersStarted = false
function startBackendConsumers(): void {
  if (backendConsumersStarted) return
  backendConsumersStarted = true
  applicationSessions.start()
  void useUserConfigStore().load()
  void syncBrowserMcpOnStartup()
}

watch(bootPhase, phase => {
  if (phase === 'ready') startBackendConsumers()
})

// 快捷键分发器只有一个：注册表里的动作（内置 + 插件）先分发，没命中才降级给插件的原始按键钩子。
// 之前在 App 里另挂一条 window 监听，preventDefault 拦不住同元素上的后一个监听，同键会双触发。
onMounted(() => {
  setShortcutFallbackHandler(event => runGlobalShortcutHooks(event))
  installShortcutDispatcher()
  if (bootPhase.value === 'ready') startBackendConsumers()
})
onBeforeUnmount(() => {
  applicationSessions.close()
  setShortcutFallbackHandler(null)
  uninstallShortcutDispatcher()
})
</script>

<template>
  <div :class="{ 'desktop-shell': hasDesktopTitleBar }">
    <SlotOutlet v-if="hasDesktopTitleBar" name="shell.titlebar" kind="single">
      <DesktopTitleBar />
    </SlotOutlet>
    <main :class="{ 'desktop-content': hasDesktopTitleBar }">
      <router-view v-if="bootPhase === 'ready'" />
      <BackendBootScreen
        v-else
        :phase="bootPhase === 'failed' ? 'failed' : 'starting'"
        :failure="bootFailure"
        @retry="retryBackend"
        @open-log="openBackendLogDir"
        @enter="enterAnyway"
      />
    </main>
    <div class="pointer-events-none fixed inset-0 z-40">
      <SlotOutlet name="shell.overlay" kind="list" />
    </div>
    <ConfirmModal />
    <!-- 宿主统一目录选择弹窗的全站唯一一份：本机走系统目录框，只有远端后端才弹它 -->
    <DirectoryPickerModal />
    <!-- 401 自愈失败后的重新接入弹窗：全站只这一份 -->
    <RemotePairingModal />
    <ContextMenu />
    <!-- 轻提示层全局唯一：任何组件 toast() 都渲染到这一处 -->
    <LxToast />
    <!-- 更新通知全站唯一一份：进入应用后的检查结果、后台下载进度与远端版本升级都在这里提醒 -->
    <UpdateNoticeCard :backend-ready="bootPhase === 'ready'" />
    <!-- 问 AI 浮层是全站唯一的一份：聊天正文、文件预览行菜单都打同一个状态 -->
    <AskAiPopover />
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
}

/* 顶部标题栏条带高度：唯一定义点（CSS 侧）。
   必须与 Tauri 窗口自定义标题栏高度一致 —— 那条是系统画窗口按钮的
   可点击区域，对不上就等于留了一块别人看不见、用户点不动的死区。
   挂到根元素而不是各列身上：Teleport 到 body 的全屏层（设置面板）也要读它，
   否则面板的关闭按钮会落在系统窗口按钮那一小块上。 */
html:has(.desktop-shell),
html:has(.lx-chat-shell) {
  --lx-titlebar-height: 36px;
}

/* 桌面壳的内容高度由 `.desktop-content`（flex: 1; min-height: 0）决定，粒度挂在根容器的尺寸类上：
   `h-dvh` / `min-h-dvh` 就是这条约定的锚点 —— 页面根容器把尺寸类改成别的名字，
   这里会静默失效（内容被标题栏压住），改动时两边一起改。
   用 height: 100% 而不是 calc(100dvh - 36px)，避免高 DPI 缩放下亚像素舍入差 1px 触发 .desktop-content 纵向滚动条。 */
.desktop-shell .h-dvh {
  height: 100%;
}

/* 聊天页自带一条横跨全屏的顶栏（ChatTopBar），Web 端没有桌面壳也要按同一高度让位：
   顶栏高度、侧栏与主区的让位都读这个变量，缺了它只有 Web 端会「顶栏压住第一行」。
   变量本身定义在上面的 `html:has(...)` 里（桌面壳与聊天壳同值，不冲突）。 */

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

/* 顶部标题栏条带让位：在「有表面」的列上用它，表面（背景/边框/虚化）照旧铺满整列，
   内容整体退到条带下方。没有表面的列同样用它让内容退开，条带里露出聊天页那层条带表面。
   列内绝对定位元素不会跟着退，必须自己用 calc(var(--lx-titlebar-height, 0px) + 原偏移) 抬高。 */
.lx-titlebar-inset {
  padding-top: var(--lx-titlebar-height, 0px);
}

/* 整列表面的上沿：从条带底部开始铺。absolute 定位的表面层用它 + inset-x-0/bottom-0 定尺寸。
   条带那 36px 全宽只能有一层玻璃（聊天页的 `.lx-titlebar-band` 层），所以列的表面不许盖进条带：
   一盖就是两层叠加，侧栏的右缘会在条带里变成一条横穿顶栏的线，且与顶栏控件行对不上。 */
.lx-titlebar-offset-top {
  top: var(--lx-titlebar-height, 0px);
}

/* 标题栏条带本身的高度：条带表面与顶栏控件条都用它，别在组件里再写一遍 36px。
   浮层与流内行都靠它对齐 --lx-titlebar-height，条带高度一改，两边同时跟着走。
   Web 端没有桌面壳、变量不存在，回落 auto —— 那儿根本没有条带，行高交给内容自然撑开。 */
.lx-titlebar-band {
  height: var(--lx-titlebar-height, auto);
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
