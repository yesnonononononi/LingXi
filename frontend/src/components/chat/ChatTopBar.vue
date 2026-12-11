<script setup lang="ts">
/**
 * 聊天页顶栏：横跨整个窗口的窗口 chrome 条（高度 = 标题栏条带）。
 *
 * <p>折叠按钮与应用菜单原本挤在侧栏顶部的条带行里：侧栏一收起（64px）菜单就没地方放，
 * 位置也跟着侧栏宽度走。归位到横跨全屏的顶栏后，两者的位置不再受侧栏开合影响。</p>
 *
 * <p><b>本组件不自铺表面：</b>条带那 36px 的玻璃由占用该区域的列自己铺（侧栏铺满整列、主对话列铺自己的
 * 带上沿），顶栏只把控件浮在上面。顶栏一旦自己刷一整条底色，就会盖掉侧栏在那儿的面板边界，
 * 侧栏看起来像被顶栏截断了一段。</p>
 *
 * <p>整条是窗口拖动区（与桌面端标题栏同一层语义），控件自己退出拖动区；右侧留出系统
 * 窗口按钮的宽度 —— `titleBarOverlay` 画在窗口最上层，DOM 压不上去。</p>
 */
import {computed} from 'vue';
import {t} from '../../i18n';
import AppMenuBar from '../common/AppMenuBar.vue';
import {buildMenuBarGroups} from '../common/appMenuBar';
import {quitApp, relaunchApp, reloadPage} from '../../utils/platform';
import {useTheme} from '../../composables/useTheme';

const props = defineProps<{ isCollapsed: boolean }>();

const emit = defineEmits<{
  (e: 'toggleCollapse'): void;
  (e: 'openSettings'): void;
  (e: 'openSettingsTab', tab: string): void;
  (e: 'toggleTheme'): void;
}>();

const {isDark} = useTheme();

/**
 * 菜单条的动作来源：应用级动作与会话列表无关，回调照样往上交给宿主（ChatView）。
 *
 * <p>重启/退出走后端与主进程，这里只发意图：Web 端没有这两个通道，
 * `relaunchApp` / `quitApp` 会返回 false，不做任何假动作。</p>
 */
const menuBarGroups = computed(() => buildMenuBarGroups({
  sidebarCollapsed: props.isCollapsed,
  isDark: isDark.value,
  openSettings: () => emit('openSettings'),
  openAbout: () => emit('openSettingsTab', 'about'),
  toggleSidebar: () => emit('toggleCollapse'),
  toggleTheme: () => emit('toggleTheme'),
  reloadPage: () => void reloadPage(),
  relaunch: () => void relaunchApp(),
  quit: () => void quitApp()
}));
</script>

<template>
  <div
    data-slot="chat-top-bar"
    class="lx-chat-top-bar lx-titlebar-band absolute inset-x-0 top-0 z-40 flex items-center gap-1 pl-3"
  >
    <!-- 折叠 / 展开侧栏：固定在顶栏最左，侧栏宽度变化时不会跟着挪 -->
    <button
      type="button"
      class="lx-top-bar-control shrink-0 p-1.5 rounded-lg text-lx-muted transition-colors cursor-pointer
             hover:bg-lx-surface-active/70 hover:text-lx-primary
             dark:hover:bg-lx-surface-hover dark:hover:text-lx-primary-soft"
      :title="t('chat.sidebar.toggleSidebar')"
      @click="emit('toggleCollapse')"
    >
      <svg class="w-4 h-4" viewBox="0 0 24 24" fill="none" stroke="currentColor">
        <rect x="3" y="3" width="18" height="18" rx="2.5" stroke-width="1.8"/>
        <line x1="9" y1="3" x2="9" y2="21" stroke-width="1.8"/>
      </svg>
    </button>

    <!-- 应用菜单条：紧跟折叠按钮右侧，与参考资料同样的「左上角菜单」位置 -->
    <AppMenuBar :groups="menuBarGroups" />
  </div>
</template>

<style scoped>
.lx-chat-top-bar {
  /* 条带整体是窗口拖动区，控件必须自己退出拖动区，否则点不动 */
  -webkit-app-region: drag;
}

/* 系统窗口按钮画在窗口最上层（titleBarOverlay），DOM 压不上去，只能留出这段宽度 */
.desktop-shell .lx-chat-top-bar {
  padding-right: 140px;
}

.lx-top-bar-control {
  -webkit-app-region: no-drag;
}
</style>
