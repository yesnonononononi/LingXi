<script setup lang="ts">
/**
 * 聊天页顶栏：横跨整个窗口的独立顶栏盒子（高度 = 标题栏条带，作为聊天壳第一行流内占位）。
 *
 * <p>折叠按钮、应用菜单与主机切换器都在这个盒子内；左侧会话栏与右侧消息展示区严格从它的下沿开始，
 * 不再各自侵入顶栏区域并靠 padding-top / top-offset 补位。收起态的新建会话入口也在这里：
 * 侧栏整列隐藏后，那颗整宽按钮跟着消失，由顶栏临时接住。</p>
 *
 * <p><b>唯一一层条带表面：</b>顶栏背景与虚化挂在内部 `pointer-events-none` 层上，铺满全宽
 * （含右侧窗口三键下方），不把 `backdrop-filter` 挂在根节点上以免影响后代 fixed 定位；
 * 整条空白处都是 Tauri 拖动区（`data-tauri-drag-region`），桌面端右侧留出窗口按钮内边距。</p>
 */
import {computed, onMounted, ref} from 'vue';
import {t} from '../../i18n';
import AppMenuBar from '../common/AppMenuBar.vue';
import {buildMenuBarGroups} from '../common/appMenuBar';
import HostSwitcher from './HostSwitcher.vue';
import SshHostModal from './SshHostModal.vue';
import {isLocalBackend, resolveBackendOrigin} from '../../utils/apiConfig';
import {refreshActiveBackendInstanceId} from '../../utils/activeBackend';
import {quitApp, relaunchApp, reloadPage, type RemoteBackendEntry} from '../../utils/platform';
import {listRemoteBackends, switchBackendWithFeedback} from '../../utils/remoteBackend';
import {consumePendingSshUpgradeTarget} from '../../utils/remoteBackendUpdate';
import {useTheme} from '../../composables/useTheme';

const props = defineProps<{ isCollapsed: boolean }>();

const emit = defineEmits<{
  (e: 'toggleCollapse'): void;
  (e: 'newSession'): void;
  (e: 'openSettings'): void;
  (e: 'openSettingsTab', tab: string): void;
  (e: 'toggleTheme'): void;
}>();

const {isDark} = useTheme();
const backends = ref<RemoteBackendEntry[]>([]);
const currentBackendUrl = computed(() => resolveBackendOrigin());
const hostSwitcherRef = ref<{refreshRecent: () => void} | null>(null);
const sshModalOpen = ref(false);
const sshModalTarget = ref('');
const sshModalAutoProbe = ref(false);

async function refreshBackends(): Promise<void> {
  backends.value = await listRemoteBackends();
  // 身份解析走一次轻量核对（地址没命中才问到后端），不阻塞列表先渲染
  void refreshActiveBackendInstanceId(backends.value, currentBackendUrl.value);
}

function handleOpenSshModal(payload: {target?: string; autoProbe?: boolean}): void {
  sshModalTarget.value = payload.target ?? '';
  sshModalAutoProbe.value = Boolean(payload.autoProbe);
  sshModalOpen.value = true;
}

onMounted(() => {
  void refreshBackends();
  const pendingTarget = consumePendingSshUpgradeTarget();
  if (pendingTarget) {
    void isLocalBackend().then(local => {
      if (local) {
        handleOpenSshModal({target: pendingTarget, autoProbe: true});
      }
    });
  }
});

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
  <header
    data-slot="chat-top-bar"
    class="lx-chat-top-bar lx-titlebar-band relative isolate z-40 flex w-full shrink-0 items-center gap-1 px-3"
    data-tauri-drag-region
  >
    <!-- 条带表面：顶栏那 36px 全宽只有这一层玻璃，挂在内部独立层不阻断点击/拖动，也不截断后代 fixed 定位 -->
    <div
      data-slot="titlebar-band"
      class="pointer-events-none absolute inset-0 -z-10 bg-lx-surface-sidebar"
      :style="{
        backdropFilter: 'var(--lx-material-chrome-backdrop, blur(4px))',
        WebkitBackdropFilter: 'var(--lx-material-chrome-backdrop, blur(4px))',
      }"
      aria-hidden="true"
    />

    <!-- 折叠 / 展开侧栏：固定在顶栏最左，侧栏宽度变化时不会跟着挪 -->
    <button
      type="button"
      class="shrink-0 p-1.5 rounded-lg text-lx-muted transition-colors cursor-pointer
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

    <!-- 新建会话：**只在侧栏收起时出现**。侧栏一收起就整列隐藏，它的「新建对话」整宽按钮也跟着没了，
         这个一级动作由顶栏接住；展开态不在同一屏放第二个同名入口（并排两个入口会让人猜该点哪个）。 -->
    <button
      v-if="isCollapsed"
      type="button"
      data-slot="top-bar-new-session"
      class="shrink-0 p-1.5 rounded-lg text-lx-muted transition-colors cursor-pointer
             hover:bg-lx-surface-active/70 hover:text-lx-primary
             dark:hover:bg-lx-surface-hover dark:hover:text-lx-primary-soft"
      :title="t('chat.sidebar.newChat')"
      @click="emit('newSession')"
    >
      <svg class="w-4 h-4" viewBox="0 0 1024 1024" fill="currentColor" aria-hidden="true">
        <path d="M831.488 102.4a107.7248 107.7248 0 0 1 107.6736 107.4176V374.784a40.2432 40.2432 0 0 1-40.3456 40.2944 40.448 40.448 0 0 1-40.3968-40.2944V209.8176a26.8288 26.8288 0 0 0-26.88-26.8288H158.8224a26.9312 26.9312 0 0 0-26.88 26.8288v498.8416c0 14.7456 12.0832 26.8288 26.88 26.8288h107.6224a74.0864 74.0864 0 0 1 74.0352 73.8816l-0.1024 5.6832 145.408-75.0592a40.448 40.448 0 0 1 12.1344-3.9936l6.5024-0.512h90.7776a40.448 40.448 0 0 1 40.3968 40.2944 40.2432 40.2432 0 0 1-40.3968 40.2944l-81.0496-0.0512-195.4816 101.0176a40.448 40.448 0 0 1-58.5216-29.8496l-0.4096-5.9392-0.0512-65.2288h-100.864A107.7248 107.7248 0 0 1 51.712 718.336L51.2 708.7104V209.8176A107.3152 107.3152 0 0 1 158.8224 102.4h672.7168z m-33.5872 369.3056a40.448 40.448 0 0 1 40.3456 40.2944v93.9008l94.208 0.1024a40.3968 40.3968 0 0 1 40.3456 40.2944 40.2432 40.2432 0 0 1-40.3456 40.2432h-94.208v94.0032a40.2432 40.2432 0 0 1-40.3456 40.2944 40.448 40.448 0 0 1-40.3456-40.2944v-94.0544l-94.208 0.0512a40.3968 40.3968 0 0 1-40.3456-40.2944 40.2432 40.2432 0 0 1 40.3456-40.2432l94.208-0.1024V512a40.2432 40.2432 0 0 1 40.3456-40.2944z"/>
      </svg>
    </button>

    <!-- 应用菜单条：紧跟折叠按钮右侧，与参考资料同样的「左上角菜单」位置 -->
    <AppMenuBar :groups="menuBarGroups" />

    <span class="h-3.5 w-px mx-0.5 bg-lx-border-subtle shrink-0" aria-hidden="true" />

    <!-- 环境 / 远程主机切换入口：已知后端 + SSH 主机二级子菜单 -->
    <HostSwitcher
      ref="hostSwitcherRef"
      :backends="backends"
      :current-backend-url="currentBackendUrl"
      @open="refreshBackends"
      @switch-backend="entry => void switchBackendWithFeedback(entry)"
      @manage-backends="emit('openSettingsTab', 'remote')"
      @open-ssh-modal="handleOpenSshModal"
    />

    <SshHostModal
      :open="sshModalOpen"
      :initial-target="sshModalTarget"
      :auto-probe="sshModalAutoProbe"
      @close="sshModalOpen = false"
      @open-remote-access="emit('openSettingsTab', 'remote')"
      @recent-updated="hostSwitcherRef?.refreshRecent()"
    />
  </header>
</template>

<style scoped>
/* 拖动靠 data-tauri-drag-region，不要改回 -webkit-app-region: drag：
   后者会把整条变成原生标题栏，右键在顶部会弹出 Win32 系统菜单。
   盒子本身保持全宽铺满（表面延伸至窗口三键下方），右侧内边距让开固定在顶层的窗口按钮。 */
.desktop-shell .lx-chat-top-bar {
  padding-right: 140px;
}
</style>
