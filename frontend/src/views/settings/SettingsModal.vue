<script setup lang="ts">
import {computed, nextTick, provide, ref, watch} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import LxModal from '../../components/common/LxModal.vue';
import LxInput from '../../components/common/LxInput.vue';
import {normalizeSettingsTab} from '../../utils/enum';
import {resolveSettingsTabTitle, usePluginHost} from '../../plugins/pluginHost';
import PluginErrorBoundary from '../../plugins/PluginErrorBoundary.vue';
import GeneralTab from './tabs/GeneralTab.vue';
import PersonalizationTab from './tabs/PersonalizationTab.vue';
import {usePersonalizationCopy} from './tabs/personalizationCopy';
import PluginsTab from './tabs/PluginsTab.vue';
import ModelsTab from './tabs/ModelsTab.vue';
import CompactionTab from './tabs/CompactionTab.vue';
import AgentsTab from './tabs/AgentsTab.vue';
import TeamsTab from './tabs/TeamsTab.vue';
import McpTab from './tabs/McpTab.vue';
import SkillsTab from './tabs/SkillsTab.vue';
import BrowserTab from './tabs/BrowserTab.vue';
import DataTab from './tabs/DataTab.vue';
import SecurityTab from './tabs/SecurityTab.vue';
import {useSecurityCopy} from './tabs/securityCopy';
import RemoteAccessTab from './tabs/RemoteAccessTab.vue';
import VersionControlTab from './tabs/VersionControlTab.vue';
import {useTheme} from '../../composables/useTheme';
import {useI18n} from '../../i18n';
import {
  buildSettingsNavGroups,
  DEFAULT_SECTION_BY_TAB,
  filterSettingsNavGroups,
  SETTINGS_SUBVIEW_ACTIVE_KEY,
  type SettingsNavItem,
} from './settingsNav';

const props = withDefaults(defineProps<{
  isDark?: boolean;
  initialTab?: string;
  /** 是否可见（默认 true：宿主目前用 v-if 控制挂载） */
  open?: boolean;
  /** 是否挂到 body（默认 true）；塞进受限容器的渲染场景（视觉基线）需要置 false */
  teleport?: boolean;
}>(), {
  open: true,
  teleport: true,
});

const {t} = useI18n();
const personalizationCopy = usePersonalizationCopy();
const securityCopy = useSecurityCopy();

const {isDark: themeIsDark} = useTheme();
const isDark = computed(() => themeIsDark.value);

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'toggleTheme'): void;
  (e: 'clearSessions'): void;
  (e: 'modelUpdated'): void;
}>();

const {settingsTabs: pluginSettingsTabs} = usePluginHost();

function resolveSettingsTab(raw?: string): string {
  if (typeof raw === 'string' && pluginSettingsTabs.some(tab => tab.key === raw)) {
    return raw;
  }
  const normalized = normalizeSettingsTab(raw, 'general');
  return normalized === 'about' ? 'general' : normalized;
}

const activeTab = ref<string>(resolveSettingsTab(props.initialTab));
const activeSection = ref<string>(DEFAULT_SECTION_BY_TAB[activeTab.value] ?? '');
const searchQuery = ref('');
const activePluginTab = computed(() => pluginSettingsTabs.find(tab => tab.key === activeTab.value));
const content = ref<HTMLElement>();

const navGroups = computed(() =>
  buildSettingsNavGroups({
    t,
    personalizationCopy: personalizationCopy.value,
    securityCopy: securityCopy.value,
    pluginSettingsTabs,
  }),
);

const filteredNavGroups = computed(() => filterSettingsNavGroups(navGroups.value, searchQuery.value));

const allNavItems = computed(() => navGroups.value.flatMap(group => group.items));

const activeNavItem = computed<SettingsNavItem | undefined>(() => {
  const exact = allNavItems.value.find(
    item => item.tab === activeTab.value && (item.section ?? '') === activeSection.value,
  );
  if (exact) return exact;
  return allNavItems.value.find(item => item.tab === activeTab.value);
});

const activePageTitle = computed(() => activeNavItem.value?.label ?? t('settings.title'));
const activeContentKey = computed(() => (activeSection.value ? `${activeTab.value}:${activeSection.value}` : activeTab.value));
const inSubView = ref(false);
provide(SETTINGS_SUBVIEW_ACTIVE_KEY, (active: boolean) => { inSubView.value = active; });
const isFixedViewportTab = computed(
  () =>
    activeTab.value === 'mcp'
    || activeTab.value === 'skills'
    || activeTab.value === 'security'
    || activeTab.value === 'plugins'
    || activeTab.value === 'teams'
    || activeTab.value === 'models'
    || activeTab.value === 'remote',
);

function isItemActive(item: SettingsNavItem): boolean {
  if (item.tab !== activeTab.value) return false;
  if (!item.section) return true;
  return item.section === (activeSection.value || DEFAULT_SECTION_BY_TAB[item.tab]);
}

function selectNavItem(item: SettingsNavItem): void {
  activeTab.value = item.tab;
  activeSection.value = item.section ?? DEFAULT_SECTION_BY_TAB[item.tab] ?? '';
}

function openTab(tabKey: string): void {
  openSection(tabKey);
}

/**
 * 跳到某个页签的指定二级分栏（省略分栏则落该页签的默认分栏）。
 *
 * <p>左侧导航高亮与右侧内容都只认 {@code activeTab}/{@code activeSection} 两个值，
 * 所以跨页跳转就是同时改这两个 —— 不另开路由或事件总线。</p>
 */
function openSection(tabKey: string, section?: string): void {
  const resolved = resolveSettingsTab(tabKey);
  activeTab.value = resolved;
  activeSection.value = section || DEFAULT_SECTION_BY_TAB[resolved] || '';
}

watch(activeContentKey, () => { inSubView.value = false; });
watch([activeTab, activeSection, () => props.open], async () => {
  await nextTick();
  content.value?.scrollTo({top: 0});
});

watch(
  () => pluginSettingsTabs.map(tab => tab.key).join('|'),
  () => {
    if (activeTab.value.startsWith('plugin:') && !activePluginTab.value) {
      openTab('plugins');
    }
  },
);

watch(() => props.initialTab, (newTab) => {
  if (newTab) {
    openTab(newTab);
  }
});

/** 全屏铺满外壳：左侧固定宽度分组导航，右侧自适应内容区。 */
const panelClass = computed(() =>
  [
    'w-full h-full flex flex-col sm:flex-row overflow-hidden',
    'bg-lx-canvas text-lx-primary-soft',
  ].join(' '),
);
</script>

<template>
  <LxModal
    :open="props.open"
    :teleport="props.teleport"
    overlay-class="settings-fullscreen-overlay z-50 !p-0 bg-lx-canvas animate-fade-in"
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
          <!-- 左侧全高导航栏：返回应用 + 搜索 + 按级数平铺分组 -->
          <aside class="w-full sm:w-60 shrink-0 flex flex-col bg-lx-surface-sidebar border-b sm:border-b-0 sm:border-r border-lx-border-faint min-h-0">
            <!-- 返回应用 -->
            <div class="px-3 pt-3 pb-2 shrink-0">
              <button
                type="button"
                @click="emit('close')"
                class="inline-flex items-center gap-2 px-2 py-1.5 rounded-lg text-xs font-medium text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover transition-colors cursor-pointer"
              >
                <svg class="w-3.5 h-3.5 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M10 19l-7-7m0 0l7-7m-7 7h18" />
                </svg>
                <span>{{ t('settings.backToApp') }}</span>
              </button>
            </div>

            <!-- 搜索设置 -->
            <div class="px-3 pb-2.5 shrink-0">
              <div class="relative">
                <svg
                  class="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 w-3.5 h-3.5 text-lx-faint"
                  fill="none"
                  stroke="currentColor"
                  viewBox="0 0 24 24"
                  aria-hidden="true"
                >
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M21 21l-4.35-4.35M17 11a6 6 0 11-12 0 6 6 0 0112 0z" />
                </svg>
                <LxInput
                  v-model="searchQuery"
                  type="text"
                  :placeholder="t('settings.searchPlaceholder')"
                  :label="t('settings.searchPlaceholder')"
                  size="sm"
                  class="w-full h-8 pl-8 pr-7"
                />
                <button
                  v-if="searchQuery"
                  type="button"
                  :aria-label="t('common.close')"
                  @click="searchQuery = ''"
                  class="absolute right-1.5 top-1/2 -translate-y-1/2 p-1 rounded text-lx-faint hover:text-lx-primary transition-colors cursor-pointer"
                >
                  <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
                  </svg>
                </button>
              </div>
            </div>

            <!-- 平铺导航列表 -->
            <SlotOutlet name="settings.modal.nav" kind="single" :owner="{ activeTab, isDark }">
              <div
                data-slot="settings-nav"
                class="settings-navigation flex sm:flex-col flex-1 min-h-0 overflow-x-auto sm:overflow-x-hidden sm:overflow-y-auto px-2.5 pb-4 gap-1 sm:gap-0"
              >
                <template v-if="filteredNavGroups.length > 0">
                  <div
                    v-for="group in filteredNavGroups"
                    :key="group.id"
                    class="flex sm:flex-col gap-1 sm:gap-0.5 shrink-0"
                  >
                    <div
                      v-if="group.label"
                      class="hidden sm:block px-2.5 pt-4 pb-1 text-[11px] font-medium text-lx-faint select-none"
                    >
                      {{ group.label }}
                    </div>
                    <button
                      v-for="item in group.items"
                      :key="item.id"
                      type="button"
                      :data-settings-tab="item.isPrimaryTabEntry ? item.tab : undefined"
                      :data-settings-section="item.section || undefined"
                      :data-plugin-settings-tab="item.pluginId || undefined"
                      @click="selectNavItem(item)"
                      :class="[
                        'settings-nav-item shrink-0 w-auto sm:w-full whitespace-nowrap flex items-center gap-2.5 px-2.5 py-1.5 rounded-lg text-[13px] transition-colors cursor-pointer text-left',
                        isItemActive(item)
                          ? 'is-active text-lx-primary font-medium'
                          : 'text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover',
                      ]"
                    >
                      <svg class="w-4 h-4 shrink-0 opacity-80" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                        <path
                          v-for="(d, idx) in item.iconPaths"
                          :key="idx"
                          stroke-linecap="round"
                          stroke-linejoin="round"
                          stroke-width="1.75"
                          :d="d"
                        />
                      </svg>
                      <span class="truncate">{{ item.label }}</span>
                      <svg
                        v-if="item.experimental"
                        class="w-3.5 h-3.5 shrink-0 text-lx-faint ml-auto"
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
                  </div>
                </template>
                <div v-else class="px-3 py-6 text-center text-xs text-lx-faint">
                  {{ t('settings.searchEmpty') }}
                </div>
              </div>
            </SlotOutlet>
          </aside>

          <!-- 右侧主内容区：顶栏面包屑 + 居中滚动正文 -->
          <div class="flex-1 min-w-0 min-h-0 flex flex-col bg-lx-canvas">
            <!-- Header / 面包屑顶栏 -->
            <SlotOutlet name="settings.modal.header" kind="single" :owner="{ activeTab, isDark }">
              <div
                data-slot="settings-modal-header"
                class="h-12 px-6 flex items-center justify-between border-b border-lx-border-faint shrink-0"
              >
                <nav class="flex items-center gap-1.5 text-xs min-w-0" :aria-label="t('settings.title')">
                  <span class="text-lx-faint shrink-0">{{ t('settings.title') }}</span>
                  <template v-if="activeNavItem?.groupLabel">
                    <span class="text-lx-faint/70 shrink-0" aria-hidden="true">&gt;</span>
                    <span class="text-lx-muted truncate">{{ activeNavItem.groupLabel }}</span>
                  </template>
                  <span class="text-lx-faint/70 shrink-0" aria-hidden="true">&gt;</span>
                  <span class="text-lx-primary font-medium truncate">{{ activePageTitle }}</span>
                </nav>
              </div>
            </SlotOutlet>

            <!-- 正文滚动区 -->
            <div
              ref="content"
              data-slot="settings-content"
              class="flex-1 min-w-0 min-h-0 [scrollbar-gutter:stable]"
              :class="isFixedViewportTab ? 'overflow-hidden flex flex-col' : 'overflow-y-auto'"
            >
              <div
                class="max-w-4xl mx-auto w-full px-6 sm:px-10 py-7 text-sm"
                :class="isFixedViewportTab ? 'flex-1 min-h-0 flex flex-col overflow-hidden' : ''"
              >
                <h2
                  v-if="!inSubView"
                  class="text-2xl font-bold tracking-tight text-lx-primary shrink-0"
                  :class="isFixedViewportTab ? 'mb-2' : 'mb-6'"
                >
                  {{ activePageTitle }}
                </h2>

                <!-- 每个页签一个独立锚点：`settings-tab-<key>`。插件按页签做样式时用它。 -->
                <div
                  :key="activeContentKey"
                  class="settings-tab-content"
                  :class="isFixedViewportTab ? 'flex-1 min-h-0 flex flex-col overflow-hidden' : ''"
                  :data-slot="`settings-tab-${activeTab}`"
                  :data-settings-content="activeTab"
                >
                    <SlotOutlet v-if="activeTab === 'general'" name="settings.tab.general" kind="single" :owner="{ isDark }">
                      <GeneralTab :is-dark="isDark" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'personalization'" name="settings.tab.personalization" kind="single" :owner="{ isDark }">
                      <PersonalizationTab :section="(activeSection as any) || undefined" :hide-section-tabs="true" @open-transfer="openSection('data', 'transfer')" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'plugins'" name="settings.tab.plugins" kind="single" :owner="{ isDark }">
                      <PluginsTab @open-tab="openTab" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'models'" name="settings.tab.models" kind="single" :owner="{ isDark }">
                      <ModelsTab :is-dark="isDark" @model-updated="emit('modelUpdated')" @open-compaction="openTab('compaction')" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'compaction'" name="settings.tab.compaction" kind="single" :owner="{ isDark }">
                      <CompactionTab :is-dark="isDark" @back="openTab('models')" @open-models="openTab('models')" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'agents'" name="settings.tab.agents" kind="single" :owner="{ isDark }">
                      <AgentsTab :is-dark="isDark" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'teams'" name="settings.tab.teams" kind="single" :owner="{ isDark }">
                      <TeamsTab :is-dark="isDark" :section="(activeSection as any) || undefined" :hide-section-tabs="true" @model-updated="emit('modelUpdated')" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'mcp'" name="settings.tab.mcp" kind="single" :owner="{ isDark }">
                      <McpTab />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'skills'" name="settings.tab.skills" kind="single" :owner="{ isDark }">
                      <SkillsTab />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'browser'" name="settings.tab.browser" kind="single" :owner="{ isDark }">
                      <BrowserTab :is-dark="isDark" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'git'" name="settings.tab.git" kind="single" :owner="{ isDark }">
                      <VersionControlTab :is-dark="isDark" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'data'" name="settings.tab.data" kind="single" :owner="{ isDark }">
                      <DataTab :is-dark="isDark" :section="(activeSection as any) || undefined" :hide-section-tabs="true" @clear-sessions="emit('clearSessions')" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'security'" name="settings.tab.security" kind="single" :owner="{ isDark }">
                      <SecurityTab @model-updated="emit('modelUpdated')" />
                    </SlotOutlet>
                    <SlotOutlet v-else-if="activeTab === 'remote'" name="settings.tab.remote" kind="single" :owner="{ isDark }">
                      <RemoteAccessTab :is-dark="isDark" :section="(activeSection as any) || undefined" :hide-section-tabs="true" />
                    </SlotOutlet>
                    <PluginErrorBoundary
                      v-else-if="activePluginTab"
                      :reset-key="activePluginTab.key"
                      :plugin-id="activePluginTab.pluginId"
                      :label="resolveSettingsTabTitle(activePluginTab.title)"
                    >
                      <component
                        :is="activePluginTab.component"
                        :is-dark="isDark"
                        :plugin-id="activePluginTab.pluginId"
                      />
                    </PluginErrorBoundary>
                </div>
              </div>
            </div>
          </div>
        </div>
      </SlotOutlet>
    </template>
  </LxModal>
</template>

<style>
/* 桌面壳模式：全屏设置页从标题栏条带下方开始铺满，避免遮挡窗口拖动区与右上角三键 */
html:has(.desktop-shell) .settings-fullscreen-overlay {
  top: var(--lx-titlebar-height, 36px);
}
</style>

<style scoped>
.settings-nav-item.is-active {
  background: var(--lx-surface-active);
}
html.light .settings-nav-item.is-active,
html[data-theme="light"] .settings-nav-item.is-active {
  background: var(--lx-surface-selected);
}
.settings-tab-content {
  min-width: 0;
}
</style>
