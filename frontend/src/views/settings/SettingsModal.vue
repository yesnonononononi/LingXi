<script setup lang="ts">
import {computed, type CSSProperties, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import LxModal from '../../components/common/LxModal.vue';
import {normalizeSettingsTab} from '../../utils/enum';
import {usePluginHost} from '../../plugins/pluginHost';
import PluginErrorBoundary from '../../plugins/PluginErrorBoundary.vue';
import GeneralTab from './tabs/GeneralTab.vue';
import ProfileTab from './tabs/ProfileTab.vue';
import PersonalizationTab from './tabs/PersonalizationTab.vue';
import {usePersonalizationCopy} from './tabs/personalizationCopy';
import PluginsTab from './tabs/PluginsTab.vue';
import ModelsTab from './tabs/ModelsTab.vue';
import CompactionTab from './tabs/CompactionTab.vue';
import AgentsTab from './tabs/AgentsTab.vue';
import TeamsTab from './tabs/TeamsTab.vue';
import McpTab from './tabs/McpTab.vue';
import DataTab from './tabs/DataTab.vue';
import SecurityTab from './tabs/SecurityTab.vue';
import {useSecurityCopy} from './tabs/securityCopy';
import AboutTab from './tabs/AboutTab.vue';
import RemoteAccessTab from './tabs/RemoteAccessTab.vue';
import {useTheme} from '../../composables/useTheme';
import {useI18n} from '../../i18n';

const props = withDefaults(defineProps<{
  isDark?: boolean;
  initialTab?: string;
  /** 是否可见（默认 true：宿主目前用 v-if 控制挂载） */
  open?: boolean;
  /** 窄窗口（见 useSidebarAutoCollapse）：面板改成铺满视口的整页布局，不再留两侧空白。 */
  isNarrowViewport?: boolean;
  /** 是否挂到 body（默认 true）；塞进受限容器的渲染场景（视觉基线）需要置 false */
  teleport?: boolean;
}>(), {
  open: true,
  teleport: true,
  isNarrowViewport: false,
});

const { t } = useI18n();
const personalizationCopy = usePersonalizationCopy();
const securityCopy = useSecurityCopy();

const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => themeIsDark.value);

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'toggleTheme'): void;
  (e: 'clearSessions'): void;
  (e: 'modelUpdated'): void;
}>();

const DEFAULT_PLUGIN_TAB_ICON =
  'M12 3l1.912 5.813a2 2 0 001.275 1.275L21 12l-5.813 1.912a2 2 0 00-1.275 1.275L12 21l-1.912-5.813a2 2 0 00-1.275-1.275L3 12l5.813-1.912a2 2 0 001.275-1.275L12 3z';

const { settingsTabs: pluginSettingsTabs } = usePluginHost();

function resolveSettingsTab(raw?: string): string {
  if (typeof raw === 'string' && pluginSettingsTabs.some(tab => tab.key === raw)) {
    return raw;
  }
  return normalizeSettingsTab(raw, 'general');
}

const activeTab = ref<string>(resolveSettingsTab(props.initialTab));
const activePluginTab = computed(() => pluginSettingsTabs.find(tab => tab.key === activeTab.value));
const navigation = ref<HTMLElement>();
const content = ref<HTMLElement>();
const indicatorStyle = ref<CSSProperties>({ opacity: 0 });
let navigationObserver: ResizeObserver | undefined;

function updateIndicator() {
  const tab = activeTab.value === 'compaction' ? 'models' : activeTab.value;
  const buttons = Array.from(navigation.value?.querySelectorAll<HTMLElement>('[data-settings-tab]') ?? []);
  const button = buttons.find(el => el.dataset.settingsTab === tab);
  if (!button || !button.offsetWidth) { indicatorStyle.value = { opacity: 0 }; return; }
  indicatorStyle.value = {
    width: `${button.offsetWidth}px`, height: `${button.offsetHeight}px`,
    transform: `translate(${button.offsetLeft}px, ${button.offsetTop}px)`, opacity: 1,
  };
}

watch([activeTab, () => props.open], async () => {
  await nextTick();
  updateIndicator();
  content.value?.scrollTo({ top: 0 });
});
watch(
  () => pluginSettingsTabs.map(tab => tab.key).join('|'),
  async () => {
    if (activeTab.value.startsWith('plugin:') && !activePluginTab.value) {
      activeTab.value = 'plugins';
    }
    await nextTick();
    updateIndicator();
  },
);
onMounted(() => {
  updateIndicator();
  navigationObserver = new ResizeObserver(updateIndicator);
  if (navigation.value) navigationObserver.observe(navigation.value);
});
onBeforeUnmount(() => navigationObserver?.disconnect());

watch(() => props.initialTab, (newTab) => {
  if (newTab) {
    activeTab.value = resolveSettingsTab(newTab);
  }
});

/** 面板尺寸/配色（关闭策略由 LxModal 承担，不在这里拼） */
const panelClass = computed(() =>
  [
    // 窄窗口不再用 960×700 的悬浮卡：视口本来就只有 800~1100，两侧加边距后
    // 每个页签的表单只剩半截宽度。铺满后导航与内容区按视口分配，与宽窗口的视觉层级不变。
    // `-m-4` 抵消 LxModal 遮罩的 `p-4`：遮罩内边距不能改（通用表单弹窗都靠它留边），
    // 所以用负外边距把面板顶到视口边沿，不能靠再给遮罩加 p-0（同类工具类冲突后顺序不可控）。
    props.isNarrowViewport
      ? 'w-screen h-screen max-w-none max-h-none -m-4 rounded-none p-4'
      : 'w-[960px] max-w-[calc(100vw-2rem)] h-[700px] max-h-[calc(100vh-2rem)] rounded-3xl p-6',
    'shadow-2xl border flex flex-col',
    isDark.value
      ? 'bg-lx-canvas border-lx-border-subtle text-lx-primary-soft shadow-lx-3 backdrop-blur-2xl'
      : 'bg-lx-surface border-lx-border-faint text-lx-primary-soft',
  ].join(' ')
);

/** 遮罩配色与层级（窄窗口铺满靠面板的负外边距抵消遮罩内边距，这里不参与尺寸）。 */
const SURFACE_OVERLAY_CLASS = 'z-50 bg-lx-surface-hover backdrop-blur-md animate-fade-in';
</script>

<template>
  <LxModal
    :open="props.open"
    :teleport="props.teleport"
    :overlay-class="SURFACE_OVERLAY_CLASS"
    :panel-class="panelClass"
    :aria-label="t('settings.title')"
    :close-on-backdrop="false"
    :close-on-esc="false"
    @close="emit('close')"
  >
    <template #panel>
      <SlotOutlet name="settings.modal.shell" kind="single" :owner="{ isDark, activeTab, panelClass }">
        <div
          role="dialog"
          aria-modal="true"
          :aria-label="t('settings.title')"
          data-slot="settings-modal-shell"
          :class="panelClass"
        >
    <!-- Header -->
    <SlotOutlet name="settings.modal.header" kind="single" :owner="{ activeTab, isDark }">
      <div :class="['flex items-center justify-between pb-4 border-b shrink-0', 'border-lx-border-faint']" data-slot="settings-modal-header">
        <h3 class="text-base font-bold tracking-tight text-lx-primary">{{ t('settings.title') }}</h3>
        <!--
          唯一关闭入口。遮罩点击与 Esc 键**刻意不**关闭面板：设置项跨多个 Tab、易误触，
          误关会打断正在填写的表单；关闭必须是一次显式点击。改动请先看 tests/settingsModalClose.test.cjs。
        -->
        <button
          type="button"
          @click="emit('close')"
          :aria-label="t('common.close')"
          :title="t('common.close')"
          class="p-1 rounded-full text-lx-faint hover:text-lx-tertiary hover:bg-lx-surface-hover dark:hover:bg-lx-surface-hover transition cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-lx-accent"
        >
          <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
          </svg>
        </button>
      </div>
    </SlotOutlet>

    <!-- Main Layout: Left Sidebar + Right Content -->
    <div class="flex flex-col sm:flex-row gap-4 sm:gap-6 pt-4 flex-1 min-h-0">
      <!-- Left Sidebar Navigation -->
      <SlotOutlet name="settings.modal.nav" kind="single" :owner="{ activeTab, isDark }">
        <div ref="navigation" data-slot="settings-nav" class="settings-navigation flex sm:block w-full sm:w-36 shrink-0 gap-1 sm:space-y-1 overflow-x-auto sm:overflow-y-auto">
        <span class="settings-navigation-indicator" :style="indicatorStyle" data-testid="settings-nav-indicator" aria-hidden="true" />
        <!-- 0. 用户资料：热力图是「常规入口」，放在第一位比藏在数据管理里更容易被找到 -->
        <button
          data-settings-tab="profile"
          @click="activeTab = 'profile'"
          type="button"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'profile'
              ? (isDark ? 'text-lx-primary font-medium' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M12 11a4 4 0 100-8 4 4 0 000 8zm-8 9a8 8 0 1116 0" />
          </svg>
          <span>{{ t('settings.nav.profile') }}</span>
        </button>

        <!-- 1. 通用设置 -->
        <button
          data-settings-tab="general"
          @click="activeTab = 'general'"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'general'
              ? (isDark ? 'text-lx-primary font-medium' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M10.325 4.317c.426-1.756 2.924-1.756 3.35 0a1.724 1.724 0 002.573 1.066c1.543-.94 3.31.826 2.37 2.37a1.724 1.724 0 001.065 2.572c1.756.426 1.756 2.924 0 3.35a1.724 1.724 0 00-1.066 2.573c.94 1.543-.826 3.31-2.37 2.37a1.724 1.724 0 00-2.572 1.065c-.426 1.756-2.924 1.756-3.35 0a1.724 1.724 0 00-2.573-1.066c-1.543.94-3.31-.826-2.37-2.37a1.724 1.724 0 00-1.065-2.572c-1.756-.426-1.756-2.924 0-3.35a1.724 1.724 0 001.066-2.573c-.94-1.543.826-3.31 2.37-2.37.996.608 2.296.07 2.572-1.065z" />
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M15 12a3 3 0 11-6 0 3 3 0 016 0z" />
          </svg>
          <span>{{ t('settings.nav.general') }}</span>
        </button>

        <button
          data-settings-tab="personalization"
          @click="activeTab = 'personalization'"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'personalization'
              ? (isDark ? 'text-lx-primary' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M12 8a3 3 0 110-6 3 3 0 010 6zM5 20v-2a7 7 0 0114 0v2M18 7l1 1 3-3" />
          </svg>
          <span>{{ personalizationCopy.page }}</span>
        </button>

        <!-- 插件管理 -->
        <button
          data-settings-tab="plugins"
          @click="activeTab = 'plugins'"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'plugins'
              ? (isDark ? 'text-lx-primary font-medium' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M14 6V4a2 2 0 10-4 0v2H6a2 2 0 00-2 2v4h2a2 2 0 110 4H4v4a2 2 0 002 2h4v-2a2 2 0 114 0v2h4a2 2 0 002-2v-4h-2a2 2 0 110-4h2V8a2 2 0 00-2-2h-4z" />
          </svg>
          <span>{{ t('settings.nav.plugins') }}</span>
        </button>

        <!-- 2. 模型 -->
        <button
          data-settings-tab="models"
          @click="activeTab = 'models'"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'models' || activeTab === 'compaction'
              ? (isDark ? 'text-lx-primary font-medium' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <ellipse cx="12" cy="7" rx="8" ry="3" stroke-width="1.8" />
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M4 7v10c0 1.657 3.582 3 8 3s8-1.343 8-3V7" />
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M4 12c0 1.657 3.582 3 8 3s8-1.343 8-3" />
          </svg>
          <span>{{ t('settings.nav.models') }}</span>
        </button>

        <!-- 3. 智能体 -->
        <button
          data-settings-tab="agents"
          @click="activeTab = 'agents'"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'agents'
              ? (isDark ? 'text-lx-primary font-medium' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M9.75 17L9 20l-1 1h8l-1-1-.75-3M3 13h18M5 17h14a2 2 0 002-2V5a2 2 0 00-2-2H5a2 2 0 00-2 2v10a2 2 0 002 2z" />
          </svg>
          <span>{{ t('settings.nav.agents') }}</span>
        </button>

        <!-- 4. 团队协同 -->
        <button
          data-settings-tab="teams"
          @click="activeTab = 'teams'"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'teams'
              ? (isDark ? 'text-lx-primary font-medium' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M17 20h5v-2a3 3 0 00-5.356-1.857M17 20H7m10 0v-2c0-.656-.126-1.283-.356-1.857M7 20H2v-2a3 3 0 015.356-1.857M7 20v-2c0-.656.126-1.283.356-1.857m0 0a5.002 5.002 0 019.288 0M15 7a3 3 0 11-6 0 3 3 0 016 0zm6 3a2 2 0 11-4 0 2 2 0 014 0zM7 10a2 2 0 11-4 0 2 2 0 014 0z" />
          </svg>
          <span>{{ t('settings.nav.teams') }}</span>
        </button>

        <!-- 5. MCP 服务 -->
        <button
          data-settings-tab="mcp"
          @click="activeTab = 'mcp'"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'mcp'
              ? (isDark ? 'text-lx-primary font-medium' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M5 12h14M5 12a7 7 0 0114 0M5 12a7 7 0 0014 0M12 5V3m0 18v-2m7-7h2M3 12h2" />
          </svg>
          <span>{{ t('settings.nav.mcp') }}</span>
                  </button>

        <button data-settings-tab="security"
          @click="activeTab = 'security'" type="button"
          :class="['shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'security' ? (isDark ? 'text-lx-primary' : 'text-lx-primary font-semibold')
            : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover') ]">
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M12 3l8 4v5c0 5-8 9-8 9s-8-4-8-9V7l8-4zM8 12l3 3 5-6" /></svg>
          <span>{{ securityCopy.page }}</span>
        </button>

        <!-- 6. 数据管理 -->
        <button
          data-settings-tab="data"
          @click="activeTab = 'data'"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'data'
              ? (isDark ? 'text-lx-primary font-medium' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M4 7v10c0 2.21 3.582 4 8 4s8-1.79 8-4V7M4 7c0 2.21 3.582 4 8 4s8-1.79 8-4M4 7c0-2.21 3.582-4 8-4s8 1.79 8 4m0 5c0 2.21-3.582 4-8 4s-8-1.79-8-4" />
          </svg>
          <span>{{ t('settings.nav.data') }}</span>
        </button>

        <!-- 6.5 远程接入：手机端配对与设备台账 -->
        <button
          data-settings-tab="remote"
          @click="activeTab = 'remote'"
          type="button"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'remote'
              ? (isDark ? 'text-lx-primary font-medium' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M8 3h8a2 2 0 012 2v14a2 2 0 01-2 2H8a2 2 0 01-2-2V5a2 2 0 012-2zM11 18h2" />
          </svg>
          <span>{{ t('settings.nav.remote') }}</span>
          <!-- 实验功能标记：该接入能力仍在验证阶段，尚未纳入稳定承诺 -->
          <svg
            class="w-3.5 h-3.5 shrink-0 text-lx-muted"
            fill="none"
            stroke="currentColor"
            viewBox="0 0 24 24"
            role="img"
            :aria-label="t('settings.remote.experimental')"
          >
            <title>{{ t('settings.remote.experimental') }}</title>
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M9.5 3h5M10.5 3v5.6L6 17.2A2 2 0 007.8 20h8.4a2 2 0 001.8-2.8L13.5 8.6V3M7.6 14.5h8.8" />
          </svg>
        </button>

        <!-- 7. 关于更新 -->
        <button
          data-settings-tab="about"
          @click="activeTab = 'about'"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === 'about'
              ? (isDark ? 'text-lx-primary font-medium' : 'text-lx-primary font-semibold')
              : (isDark ? 'text-lx-muted hover:text-lx-secondary hover:bg-lx-surface-hover' : 'text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover')
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M4 4v5h.582m15.356 2A8.001 8.001 0 004.582 9m0 0H9m11 11v-5h-.581m0 0a8.003 8.003 0 01-15.357-2m15.357 2H15" />
          </svg>
          <span>{{ t('settings.nav.about') }}</span>
        </button>

        <div v-if="pluginSettingsTabs.length > 0" class="hidden sm:block my-2 border-t border-lx-border-faint" aria-hidden="true" />
        <button
          v-for="tab in pluginSettingsTabs"
          :key="tab.key"
          type="button"
          :data-settings-tab="tab.key"
          :data-plugin-settings-tab="tab.pluginId"
          @click="activeTab = tab.key"
          :class="[
            'shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-3 py-2 rounded-xl text-xs font-medium transition cursor-pointer text-left',
            activeTab === tab.key
              ? 'text-lx-primary font-semibold'
              : 'text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover'
          ]"
        >
          <svg class="w-4 h-4 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" :d="tab.iconPath || DEFAULT_PLUGIN_TAB_ICON" />
          </svg>
          <span class="truncate">{{ tab.title }}</span>
        </button>
        </div>
      </SlotOutlet>

      <!-- Right Content Area -->
      <!-- scrollbar-gutter: 恒定预留滚动条槽位，使各 tab 的盒子宽度一致（不因是否出现滚动条而变窄） -->
      <!-- 为按钮外发光预留空间，避免装饰画布撑出横向滚动条。 -->
      <!-- 底部**不留** padding：滚动容器的 padding-bottom 会成为 sticky 底栏（安全中心保存条）的
           包含块边界，底栏只能粘在它上方，滚动内容从下面 24px 的缝隙里穿过去；留白由面板 p-6 提供。 -->
      <div
        ref="content"
        data-slot="settings-content"
        class="flex-1 min-w-0 pr-6 text-sm h-full overflow-y-auto [scrollbar-gutter:stable]"
      >
        <Transition name="settings-tab" mode="out-in">
        <!-- 每个页签一个独立锚点：`settings-tab-<key>`。插件按页签做样式时用它，
             别去猜 `.text-sm.font-semibold` 这类宿主字面 class 组合（宿主一调就静默失效）。 -->
        <div :key="activeTab" class="settings-tab-content" :data-slot="`settings-tab-${activeTab}`" :data-settings-content="activeTab">
        <SlotOutlet v-if="activeTab === 'profile'" name="settings.tab.profile" kind="single" :owner="{ isDark }">
          <ProfileTab />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'general'" name="settings.tab.general" kind="single" :owner="{ isDark }">
          <GeneralTab :is-dark="isDark" />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'personalization'" name="settings.tab.personalization" kind="single" :owner="{ isDark }">
          <PersonalizationTab />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'plugins'" name="settings.tab.plugins" kind="single" :owner="{ isDark }">
          <PluginsTab @open-tab="activeTab = $event" />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'models'" name="settings.tab.models" kind="single" :owner="{ isDark }">
          <ModelsTab :is-dark="isDark" @model-updated="emit('modelUpdated')" @open-compaction="activeTab = 'compaction'" />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'compaction'" name="settings.tab.compaction" kind="single" :owner="{ isDark }">
          <CompactionTab :is-dark="isDark" @back="activeTab = 'models'" @open-models="activeTab = 'models'" />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'agents'" name="settings.tab.agents" kind="single" :owner="{ isDark }">
          <AgentsTab :is-dark="isDark" />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'teams'" name="settings.tab.teams" kind="single" :owner="{ isDark }">
          <TeamsTab :is-dark="isDark" @model-updated="emit('modelUpdated')" />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'mcp'" name="settings.tab.mcp" kind="single" :owner="{ isDark }">
          <McpTab />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'data'" name="settings.tab.data" kind="single" :owner="{ isDark }">
          <DataTab :is-dark="isDark" @clear-sessions="emit('clearSessions')" />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'security'" name="settings.tab.security" kind="single" :owner="{ isDark }">
          <SecurityTab @model-updated="emit('modelUpdated')" />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'remote'" name="settings.tab.remote" kind="single" :owner="{ isDark }">
          <RemoteAccessTab />
        </SlotOutlet>
        <SlotOutlet v-else-if="activeTab === 'about'" name="settings.tab.about" kind="single" :owner="{ isDark }">
          <AboutTab :is-dark="isDark" />
        </SlotOutlet>
        <PluginErrorBoundary
          v-else-if="activePluginTab"
          :reset-key="activePluginTab.key"
          :plugin-id="activePluginTab.pluginId"
          :label="activePluginTab.title"
        >
          <component
            :is="activePluginTab.component"
            :is-dark="isDark"
            :plugin-id="activePluginTab.pluginId"
          />
        </PluginErrorBoundary>
        </div>
        </Transition>
      </div>
    </div>
        </div>
      </SlotOutlet>
    </template>
  </LxModal>
</template>

<style scoped>
.settings-navigation { position: relative; isolation: isolate; }
.settings-navigation > button { position: relative; z-index: 1; border: 1px solid transparent; }
.settings-navigation-indicator {
  position: absolute;
  top: 0;
  left: 0;
  pointer-events: none;
  border: 1px solid var(--lx-border-subtle);
  border-radius: var(--lx-radius-md);
  background: var(--lx-surface-active);
  box-shadow: var(--lx-shadow-1);
  transition: transform 220ms cubic-bezier(0.22, 1, 0.36, 1), width 220ms ease, height 220ms ease, opacity 120ms ease;
}
.settings-tab-content { min-width: 0; }
/* 亮色下设置页静态面块统一到输入框口径（--lx-field-bg 亮色 = #fafafa）；暗色保留 active 叠加底 */
html.light .settings-navigation-indicator,
html[data-theme="light"] .settings-navigation-indicator {
  background: var(--lx-field-bg);
}
.settings-tab-enter-active { transition: opacity 180ms ease, transform 180ms cubic-bezier(0.22, 1, 0.36, 1); }
.settings-tab-leave-active { transition: opacity 90ms ease, transform 90ms ease; pointer-events: none; }
.settings-tab-enter-from { opacity: 0; transform: translateY(6px); }
.settings-tab-leave-to { opacity: 0; transform: translateY(-3px); }
@media (prefers-reduced-motion: reduce) {
  .settings-navigation-indicator, .settings-tab-enter-active, .settings-tab-leave-active { transition: none; }
  .settings-tab-enter-from, .settings-tab-leave-to { transform: none; }
}
</style>
