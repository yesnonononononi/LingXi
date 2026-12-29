<script setup lang="ts">
/**
 * 聊天页顶栏：横跨整个窗口的窗口 chrome 条（高度 = 标题栏条带）。
 *
 * <p>折叠按钮与应用菜单原本挤在侧栏顶部的条带行里：侧栏一收起（整列隐藏）菜单就没地方放，
 * 位置也跟着侧栏宽度走。归位到横跨全屏的顶栏后，两者的位置不再受侧栏开合影响。
 * 收起态的新建会话入口也在这里：侧栏整列隐藏后，那颗整宽按钮跟着消失，
 * 这个一级动作只临时搬到顶栏（展开态不在同一屏放两个同名入口）。</p>
 *
 * <p><b>本组件不自铺表面：</b>条带那 36px 的玻璃由占用该区域的列自己铺（侧栏铺满整列、主对话列铺自己的
 * 带上沿），顶栏只把控件浮在上面。顶栏一旦自己刷一整条底色，就会盖掉侧栏在那儿的面板边界，
 * 侧栏看起来像被顶栏截断了一段。</p>
 *
 * <p>整条是窗口拖动区（与桌面端标题栏同一层语义，走 Tauri 的 data-tauri-drag-region：
 * 只有点在条带本身才算拖动，控件天然而不参与）；右侧留出窗口按钮条的宽度。</p>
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
  backends: backends.value,
  currentBackendUrl: currentBackendUrl.value,
  openSettings: () => emit('openSettings'),
  openAbout: () => emit('openSettingsTab', 'about'),
  switchBackend: entry => void switchBackendWithFeedback(entry),
  openRemoteAccess: () => emit('openSettingsTab', 'remote'),
  refreshBackends: () => void refreshBackends(),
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
    data-tauri-drag-region
  >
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
  </div>
</template>

<style scoped>
/* 拖动靠 data-tauri-drag-region，不要改回 -webkit-app-region: drag：
   后者会把整条变成原生标题栏，右键在顶部会弹出 Win32 系统菜单。
   顶栏右边界让到窗口按钮之外，两者不重叠。 */
.desktop-shell .lx-chat-top-bar {
  right: 140px;
  padding-right: 0;
}
</style>
