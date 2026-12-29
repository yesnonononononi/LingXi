<script setup lang="ts">
/**
 * 左上角环境 / 后端与 SSH 主机切换入口。
 *
 * <p>复用了 {@code actionMenuPosition} 的视口夹取与坐标校正算法、全站浮层材质类
 * 与全局输入组件 {@code LxInput}。一级面板列出本机与已配置远程后端，
 * 点击或聚焦「SSH 主机」展开右侧二级搜索子菜单（最近使用 + ssh config + 新建连接）。</p>
 */
import {computed, nextTick, onBeforeUnmount, ref, watch} from 'vue';
import LxInput from '../common/LxInput.vue';
import {correctMenuPosition, resolveMenuPosition, resolveSubmenuPosition} from '../common/actionMenuPosition';
import {useI18n} from '../../i18n';
import {SshHostAPI, type SshConfigHost} from '../../services/sshHost';
import {isOk} from '../../utils/api';
import type {RemoteBackendEntry} from '../../utils/platform';
import {peekActiveBackendInstanceId} from '../../utils/activeBackend';
import {findCurrentBackend, isCurrentBackend, isLocalBackendOrigin, resolveBackendDisplayName} from '../../utils/remoteBackend';
import {
  filterSshConfigHosts,
  formatSshEndpoint,
  loadRecentSshHosts,
  type RecentSshHost,
} from '../../utils/sshRecentHosts';
import {resolveViewportSize} from '../../utils/viewport';

const props = defineProps<{
  readonly backends: readonly RemoteBackendEntry[];
  readonly currentBackendUrl: string;
}>();

const emit = defineEmits<{
  (e: 'open'): void;
  (e: 'switchBackend', entry: RemoteBackendEntry): void;
  (e: 'manageBackends'): void;
  (e: 'openSshModal', payload: {target?: string; autoProbe?: boolean}): void;
}>();

const {t} = useI18n();

const triggerRef = ref<HTMLButtonElement | null>(null);
const panelRef = ref<HTMLElement | null>(null);
const sshTriggerRef = ref<HTMLButtonElement | null>(null);
const submenuRef = ref<HTMLElement | null>(null);
const backendSearchInputRef = ref<{focus: () => void} | null>(null);
const searchInputRef = ref<{focus: () => void} | null>(null);

const open = ref(false);
const sshSubmenuOpen = ref(false);
const position = ref({top: 0, left: 0});
const submenuPosition = ref({top: 0, left: 0});

const backendSearchQuery = ref('');
const searchQuery = ref('');
const loadingHosts = ref(false);
const configHosts = ref<readonly SshConfigHost[]>([]);
const recentHosts = ref<RecentSshHost[]>([]);

const activeBackend = computed(() =>
  findCurrentBackend(props.backends, peekActiveBackendInstanceId(), props.currentBackendUrl),
);

/** 某条记录是否正在使用：解析出后端身份就认身份，没解析出来才退回按地址。 */
function isActiveEntry(entry: RemoteBackendEntry): boolean {
  const activeId = peekActiveBackendInstanceId();
  return activeId ? entry.instanceId === activeId : isCurrentBackend(entry, props.currentBackendUrl);
}

function backendDisplayName(entry: RemoteBackendEntry): string {
  return resolveBackendDisplayName(entry, t('settings.remote.backendLocalName'));
}

const filteredBackends = computed(() => {
  const needle = backendSearchQuery.value.trim().toLowerCase();
  if (!needle) return props.backends;
  return props.backends.filter(entry =>
    backendDisplayName(entry).toLowerCase().includes(needle) ||
    entry.baseUrl.toLowerCase().includes(needle),
  );
});

const triggerLabel = computed(() => {
  if (activeBackend.value) return backendDisplayName(activeBackend.value);
  // 台账里没认出当前后端时照实显示地址：「本机桌面端」只留给本机默认后端
  return isLocalBackendOrigin(props.currentBackendUrl)
    ? t('settings.remote.backendLocalName')
    : props.currentBackendUrl;
});

const hostByAlias = computed(() => {
  const map = new Map<string, SshConfigHost>();
  for (const host of configHosts.value) {
    map.set(host.alias.toLowerCase(), host);
  }
  return map;
});

const filteredRecentHosts = computed(() => {
  const needle = searchQuery.value.trim().toLowerCase();
  return recentHosts.value
    .map(recent => ({
      recent,
      matchedConfig: hostByAlias.value.get(recent.target.toLowerCase()) ?? null,
    }))
    .filter(({recent, matchedConfig}) => {
      if (!needle) return true;
      if (recent.target.toLowerCase().includes(needle)) return true;
      if (!matchedConfig) return false;
      return (
        matchedConfig.hostName.toLowerCase().includes(needle) ||
        (matchedConfig.user?.toLowerCase().includes(needle) ?? false)
      );
    });
});

const recentKeySet = computed(
  () => new Set(recentHosts.value.map(item => item.target.toLowerCase())),
);

const filteredConfigHosts = computed(() =>
  filterSshConfigHosts(configHosts.value, searchQuery.value)
    .filter(host => !recentKeySet.value.has(host.alias.toLowerCase())),
);

function syncPosition(): void {
  const trigger = triggerRef.value;
  const panel = panelRef.value;
  if (!trigger || !panel) return;
  const anchor = trigger.getBoundingClientRect();
  const rect = panel.getBoundingClientRect();
  position.value = resolveMenuPosition({
    anchor: {left: anchor.left, right: anchor.right, bottom: anchor.bottom},
    box: {width: rect.width, height: rect.height},
    viewport: resolveViewportSize(),
    align: 'start',
  });
}

async function settlePosition(): Promise<void> {
  syncPosition();
  await nextTick();
  const panel = panelRef.value;
  if (!panel) return;
  const painted = panel.getBoundingClientRect();
  const corrected = correctMenuPosition(position.value, {left: painted.left, top: painted.top});
  if (corrected !== position.value) position.value = corrected;
}

function syncSubmenuPosition(): void {
  const trigger = sshTriggerRef.value;
  const submenu = submenuRef.value;
  if (!trigger || !submenu) return;
  const anchor = trigger.getBoundingClientRect();
  const rect = submenu.getBoundingClientRect();
  submenuPosition.value = resolveSubmenuPosition({
    anchor: {left: anchor.left, right: anchor.right, top: anchor.top, bottom: anchor.bottom},
    box: {width: rect.width, height: rect.height},
    viewport: resolveViewportSize(),
  });
}

async function settleSubmenuPosition(): Promise<void> {
  syncSubmenuPosition();
  await nextTick();
  const submenu = submenuRef.value;
  if (!submenu) return;
  const painted = submenu.getBoundingClientRect();
  const corrected = correctMenuPosition(submenuPosition.value, {left: painted.left, top: painted.top});
  if (corrected !== submenuPosition.value) submenuPosition.value = corrected;
}

async function refreshSshHosts(): Promise<void> {
  recentHosts.value = loadRecentSshHosts();
  loadingHosts.value = true;
  try {
    const res = await SshHostAPI.list();
    if (isOk(res.code) && res.data) {
      configHosts.value = res.data.hosts ?? [];
    }
  } catch {
    // 子菜单读取失败时保留本地最近使用与新建连接入口
  } finally {
    loadingHosts.value = false;
  }
}

async function openMenu(): Promise<void> {
  emit('open');
  open.value = true;
  sshSubmenuOpen.value = false;
  backendSearchQuery.value = '';
  searchQuery.value = '';
  recentHosts.value = loadRecentSshHosts();
  await nextTick();
  await settlePosition();
  backendSearchInputRef.value?.focus();
}

function closeMenu(restoreFocus = false): void {
  open.value = false;
  sshSubmenuOpen.value = false;
  if (restoreFocus) {
    triggerRef.value?.focus();
  }
}

async function openSshSubmenu(focusSearch = false): Promise<void> {
  sshSubmenuOpen.value = true;
  void refreshSshHosts();
  await nextTick();
  await settleSubmenuPosition();
  if (focusSearch) {
    searchInputRef.value?.focus();
  }
}

function handleSelectBackend(entry: RemoteBackendEntry): void {
  const current = isActiveEntry(entry);
  closeMenu(false);
  if (!current || entry.sshTarget) {
    emit('switchBackend', entry);
  }
}

function handlePickSshTarget(target: string): void {
  closeMenu(false);
  emit('openSshModal', {target, autoProbe: true});
}

function handleOpenNewSsh(): void {
  closeMenu(false);
  emit('openSshModal', {target: '', autoProbe: false});
}

function handleManageBackends(): void {
  closeMenu(false);
  emit('manageBackends');
}

function handleBackendSearchKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault();
    event.stopPropagation();
    closeMenu(true);
    return;
  }
  if (event.key === 'Enter' && backendSearchQuery.value.trim() && filteredBackends.value.length > 0) {
    event.preventDefault();
    handleSelectBackend(filteredBackends.value[0]);
  }
}

function handleSearchKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault();
    event.stopPropagation();
    sshSubmenuOpen.value = false;
    sshTriggerRef.value?.focus();
    return;
  }
  if (event.key === 'Enter' && searchQuery.value.trim()) {
    event.preventDefault();
    handlePickSshTarget(searchQuery.value.trim());
  }
}

function handlePanelKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault();
    closeMenu(true);
  }
}

function handleSshTriggerFocus(event: FocusEvent): void {
  // 仅在键盘聚焦（:focus-visible）时自动展开，避免鼠标点击前先触发 focus 把菜单打开、紧接着 click 又把它关掉
  const el = event.currentTarget as HTMLElement | null;
  if (!sshSubmenuOpen.value && el?.matches(':focus-visible')) {
    void openSshSubmenu(false);
  }
}

function handleSshTriggerKeydown(event: KeyboardEvent): void {
  if (event.key === 'ArrowRight' || event.key === 'Enter' || event.key === ' ') {
    event.preventDefault();
    void openSshSubmenu(true);
  }
}

function onDocumentPointerDown(event: PointerEvent): void {
  const target = event.target as Node | null;
  if (!target) return;
  if (
    triggerRef.value?.contains(target) ||
    panelRef.value?.contains(target) ||
    submenuRef.value?.contains(target)
  ) {
    return;
  }
  closeMenu(false);
}

function onViewportResize(): void {
  void settlePosition();
  if (sshSubmenuOpen.value) {
    void settleSubmenuPosition();
  }
}

watch(open, (isOpen) => {
  if (isOpen) {
    document.addEventListener('pointerdown', onDocumentPointerDown, true);
    window.addEventListener('resize', onViewportResize);
    return;
  }
  document.removeEventListener('pointerdown', onDocumentPointerDown, true);
  window.removeEventListener('resize', onViewportResize);
});

watch(backendSearchQuery, async () => {
  if (!open.value) return;
  await nextTick();
  await settlePosition();
  if (sshSubmenuOpen.value) {
    await settleSubmenuPosition();
  }
});

onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocumentPointerDown, true);
  window.removeEventListener('resize', onViewportResize);
});

defineExpose({
  refreshRecent: () => {
    recentHosts.value = loadRecentSshHosts();
  },
});
</script>

<template>
  <div class="lx-host-switcher">
    <button
      ref="triggerRef"
      type="button"
      data-slot="host-switcher-trigger"
      class="flex items-center gap-1.5 px-2 py-1 rounded-md text-xs text-lx-secondary transition-colors cursor-pointer hover:bg-lx-surface-active/70 hover:text-lx-primary dark:hover:bg-lx-surface-hover dark:hover:text-lx-primary-soft max-w-[220px]"
      :aria-label="t('chat.ssh.switcherLabel')"
      :title="triggerLabel"
      aria-haspopup="menu"
      :aria-expanded="open"
      @click="open ? closeMenu() : openMenu()"
    >
      <svg class="w-3.5 h-3.5 shrink-0 text-lx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
        <rect x="3" y="4" width="18" height="12" rx="2" />
        <path d="M8 20h8M12 16v4" />
      </svg>
      <span class="truncate font-medium">{{ triggerLabel }}</span>
      <svg class="w-3 h-3 shrink-0 text-lx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
        <path d="M6 9l6 6 6-6" />
      </svg>
    </button>

    <Teleport to="body">
      <!-- 一级切换浮层 -->
      <div
        v-if="open"
        ref="panelRef"
        role="menu"
        :aria-label="t('chat.ssh.switcherLabel')"
        tabindex="-1"
        class="lx-material-popover fixed z-[90] w-[268px] rounded-xl border border-lx-border-faint dark:border-lx-border-subtle overflow-hidden flex flex-col select-none"
        :style="{top: `${position.top}px`, left: `${position.left}px`}"
        @keydown="handlePanelKeydown"
      >
        <div class="flex items-center gap-2 px-3 py-2 border-b border-lx-border-faint">
          <svg class="w-3.5 h-3.5 shrink-0 text-lx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
            <circle cx="11" cy="11" r="7" />
            <path d="M20 20l-3.5-3.5" />
          </svg>
          <LxInput
            ref="backendSearchInputRef"
            v-model="backendSearchQuery"
            variant="plain"
            size="sm"
            class="w-full min-w-0 text-lx-primary"
            :placeholder="t('chat.ssh.searchBackendsPlaceholder')"
            :label="t('chat.ssh.searchBackendsPlaceholder')"
            @keydown="handleBackendSearchKeydown"
          />
        </div>

        <div class="p-1.5 max-h-[248px] overflow-y-auto scrollbar-thin flex flex-col gap-0.5">
          <template v-if="filteredBackends.length > 0">
            <button
              v-for="entry in filteredBackends"
              :key="entry.instanceId"
              type="button"
              role="menuitemradio"
              :aria-checked="isActiveEntry(entry)"
              class="w-full flex items-center justify-between gap-2 px-2.5 py-2 rounded-lg text-left transition-colors hover:bg-lx-surface-hover cursor-pointer"
              @click="handleSelectBackend(entry)"
            >
              <div class="min-w-0">
                <div class="text-xs font-medium text-lx-primary truncate">
                  {{ backendDisplayName(entry) }}
                </div>
                <div class="font-mono text-[11px] text-lx-muted truncate mt-0.5">
                  {{ entry.baseUrl }}
                </div>
              </div>
              <span
                v-if="isActiveEntry(entry)"
                class="text-xs text-lx-primary shrink-0"
                aria-hidden="true"
              >✓</span>
            </button>
          </template>
          <div v-else class="px-2.5 py-2 text-xs text-lx-muted">
            {{ backends.length === 0 ? t('settings.remote.backendsEmpty') : t('chat.ssh.noMatchingBackends') }}
          </div>
        </div>

        <div class="border-t border-lx-border-faint p-1.5 flex flex-col gap-0.5">
          <!-- SSH 主机入口：点击或聚焦展开右侧二级子菜单 -->
          <button
            ref="sshTriggerRef"
            type="button"
            role="menuitem"
            aria-haspopup="menu"
            :aria-expanded="sshSubmenuOpen"
            class="w-full flex items-center justify-between gap-2 px-2.5 py-2 rounded-lg text-left transition-colors hover:bg-lx-surface-hover cursor-pointer"
            :class="sshSubmenuOpen ? 'bg-lx-surface-hover' : ''"
            @click="sshSubmenuOpen ? (sshSubmenuOpen = false) : openSshSubmenu(true)"
            @focus="handleSshTriggerFocus"
            @keydown="handleSshTriggerKeydown"
          >
            <div class="flex items-center gap-2 min-w-0">
              <svg class="w-3.5 h-3.5 shrink-0 text-lx-secondary" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
                <rect x="3" y="4" width="18" height="16" rx="2" />
                <path d="M7 10l3 2.5L7 15" />
                <line x1="13" y1="15" x2="17" y2="15" />
              </svg>
              <div class="min-w-0">
                <div class="text-xs font-medium text-lx-primary leading-tight">
                  {{ t('chat.ssh.sshHost') }}
                </div>
                <div class="text-[11px] text-lx-muted truncate mt-0.5 leading-tight">
                  {{ t('chat.ssh.sshHostHint') }}
                </div>
              </div>
            </div>
            <span class="text-xs text-lx-muted shrink-0" aria-hidden="true">›</span>
          </button>

          <div class="my-1 border-t border-lx-border-faint" role="separator" />

          <button
            type="button"
            role="menuitem"
            class="w-full flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-lg text-left text-xs text-lx-secondary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary cursor-pointer"
            @click="handleManageBackends"
          >
            <span>{{ t('chat.ssh.manageBackends') }}</span>
            <span class="text-[11px] text-lx-muted">{{ t('chat.ssh.manageBackendsHint') }}</span>
          </button>
        </div>
      </div>

      <!-- 二级 SSH 主机搜索子菜单 -->
      <div
        v-if="open && sshSubmenuOpen"
        ref="submenuRef"
        role="menu"
        :aria-label="t('chat.ssh.sshHost')"
        tabindex="-1"
        class="lx-material-popover fixed z-[91] w-[264px] rounded-xl border border-lx-border-faint dark:border-lx-border-subtle overflow-hidden select-none"
        :style="{top: `${submenuPosition.top}px`, left: `${submenuPosition.left}px`}"
      >
        <div class="flex items-center gap-2 px-3 py-2 border-b border-lx-border-faint">
          <svg class="w-3.5 h-3.5 shrink-0 text-lx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
            <circle cx="11" cy="11" r="7" />
            <path d="M20 20l-3.5-3.5" />
          </svg>
          <LxInput
            ref="searchInputRef"
            v-model="searchQuery"
            variant="plain"
            size="sm"
            class="w-full min-w-0 text-lx-primary"
            :placeholder="t('chat.ssh.searchPlaceholder')"
            :label="t('chat.ssh.searchPlaceholder')"
            @keydown="handleSearchKeydown"
          />
        </div>

        <div class="p-1.5 max-h-[248px] overflow-y-auto flex flex-col gap-0.5">
          <div v-if="loadingHosts && filteredRecentHosts.length === 0" class="px-2.5 py-2 text-xs text-lx-muted">
            {{ t('chat.ssh.loadingHosts') }}
          </div>

          <template v-else-if="filteredRecentHosts.length > 0 || filteredConfigHosts.length > 0">
            <template v-if="filteredRecentHosts.length > 0">
              <div class="px-2.5 pt-1 pb-0.5 text-[11px] text-lx-muted">
                {{ t('chat.ssh.recentSection') }}
              </div>
              <button
                v-for="{recent, matchedConfig} in filteredRecentHosts"
                :key="`sub-recent-${recent.target}`"
                type="button"
                role="menuitem"
                class="w-full flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-lg text-left transition-colors hover:bg-lx-surface-hover cursor-pointer"
                @click="handlePickSshTarget(recent.target)"
              >
                <div class="flex items-center gap-2 min-w-0">
                  <svg class="w-3.5 h-3.5 shrink-0 text-lx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
                    <circle cx="12" cy="12" r="9" />
                    <path d="M12 7v5l3 2" />
                  </svg>
                  <span class="text-xs text-lx-primary truncate">{{ recent.target }}</span>
                </div>
                <span v-if="matchedConfig" class="font-mono text-[11px] text-lx-muted truncate max-w-[100px]">
                  {{ matchedConfig.hostName }}
                </span>
              </button>
            </template>

            <template v-if="filteredConfigHosts.length > 0">
              <div
                class="px-2.5 pb-0.5 text-[11px] text-lx-muted"
                :class="filteredRecentHosts.length > 0 ? 'pt-2' : 'pt-1'"
              >
                {{ t('chat.ssh.configSection') }}
              </div>
              <button
                v-for="host in filteredConfigHosts"
                :key="`sub-config-${host.alias}`"
                type="button"
                role="menuitem"
                class="w-full flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-lg text-left transition-colors hover:bg-lx-surface-hover cursor-pointer"
                @click="handlePickSshTarget(host.alias)"
              >
                <div class="flex items-center gap-2 min-w-0">
                  <svg class="w-3.5 h-3.5 shrink-0 text-lx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
                    <rect x="3" y="4" width="18" height="16" rx="2" />
                    <path d="M7 10l3 2.5L7 15" />
                    <line x1="13" y1="15" x2="17" y2="15" />
                  </svg>
                  <span class="text-xs text-lx-primary truncate">{{ host.alias }}</span>
                </div>
                <span class="font-mono text-[11px] text-lx-muted truncate max-w-[100px]">
                  {{ host.proxyJump ? 'ProxyJump' : formatSshEndpoint(host) }}
                </span>
              </button>
            </template>
          </template>

          <button
            v-else-if="searchQuery.trim()"
            type="button"
            role="menuitem"
            class="w-full px-2.5 py-2 rounded-lg text-left text-xs text-lx-secondary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary cursor-pointer"
            @click="handlePickSshTarget(searchQuery.trim())"
          >
            {{ t('chat.ssh.quickProbe', {target: searchQuery.trim()}) }}
          </button>
          <div v-else class="px-2.5 py-2 text-xs text-lx-muted">
            {{ t('chat.ssh.emptyConfig') }}
          </div>
        </div>

        <div class="border-t border-lx-border-faint p-1.5">
          <button
            type="button"
            role="menuitem"
            class="w-full flex items-center gap-2 px-2.5 py-1.5 rounded-lg text-left text-xs text-lx-primary transition-colors hover:bg-lx-surface-hover cursor-pointer"
            @click="handleOpenNewSsh"
          >
            <svg class="w-3.5 h-3.5 shrink-0 text-lx-secondary" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
              <path d="M12 5v14M5 12h14" />
            </svg>
            <span>{{ t('chat.ssh.connectHost') }}</span>
          </button>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.lx-host-switcher {
  display: inline-flex;
  align-items: center;
  min-width: 0;
}
</style>
