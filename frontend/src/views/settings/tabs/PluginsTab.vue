<script setup lang="ts">
import {computed, ref} from 'vue';
import {useConfirm} from '../../../composables/useConfirm';
import {setSingleSlotSelection, togglePlugin, usePluginHost} from '../../../plugins/pluginHost';
import {globalCommandRegistry, globalSlotRegistry, type SlotAssemblySnapshot} from '../../../extensions';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import {
  installPluginFromDir,
  installPluginPackage,
  openPluginsDir,
  pickPluginPackage,
  refreshPluginSnapshot,
  reloadInstalledPlugins,
  uninstallPlugin,
  useInstalledPlugins,
  usePluginLoadFailures,
} from '../../../plugins/installedPlugins';
import type {RegisteredPluginInfo, RegisteredSettingsTab} from '../../../plugins/types';

/** 插件管理入口：只认插件本身，不关心插件内部改了哪些界面。 */
const emit = defineEmits<{ (e: 'openTab', tabKey: string): void }>();
const { plugins, settingsTabs } = usePluginHost();
const { supported, loading, error: loadError } = useInstalledPlugins();
const loadFailures = usePluginLoadFailures();
const { confirm } = useConfirm();

/**
 * 需要用户安装前看清的能力说明。
 *
 * <p>`native` 意味着插件带原生模块或自带 node 运行时，会以当前登录用户的本机权限执行 ——
 * 这句话必须写在确认框里，而不是藏在插件文档里。</p>
 */
const PERMISSION_LABELS: Readonly<Record<string, string>> = {
  native: '原生模块 / node 运行时（以本机用户权限执行）',
  storage: '插件私有存储',
  slots: '界面槽位',
  settings: '设置页 Tab',
};

const actionError = ref<string | null>(null);
const busyId = ref<string | null>(null);
const installing = ref(false);
const showAssembly = ref(false);

const activeCount = computed(() => plugins.value.filter(p => p.active).length);

/** 内置插件随应用分发、拆不掉；第三方插件是用户自己装的。两类混在一个列表里看不过来。 */
type PluginGroupKey = 'builtin' | 'thirdParty';

const builtinPlugins = computed(() => plugins.value.filter(p => p.builtin));
const thirdPartyPlugins = computed(() => plugins.value.filter(p => !p.builtin));

function pluginsInGroup(group: PluginGroupKey): RegisteredPluginInfo[] {
  return group === 'builtin' ? builtinPlugins.value : thirdPartyPlugins.value;
}

function otherGroup(group: PluginGroupKey): PluginGroupKey {
  return group === 'builtin' ? 'thirdParty' : 'builtin';
}

const selectedGroup = ref<PluginGroupKey | null>(null);

/** 没选过时优先落在有内容的一栏；选中的那栏被清空了也自动让位，不留一个永远空着的 Tab。 */
const activeGroup = computed<PluginGroupKey>(() => {
  const preferred = selectedGroup.value ?? (builtinPlugins.value.length > 0 ? 'builtin' : 'thirdParty');
  const fallback = otherGroup(preferred);
  if (pluginsInGroup(preferred).length === 0 && pluginsInGroup(fallback).length > 0) return fallback;
  return preferred;
});

const pluginGroups = computed<{ key: PluginGroupKey; label: string; count: number }[]>(() => [
  { key: 'builtin', label: '内置插件', count: builtinPlugins.value.length },
  { key: 'thirdParty', label: '第三方插件', count: thirdPartyPlugins.value.length },
]);

const visiblePlugins = computed(() => pluginsInGroup(activeGroup.value));
const slotAssembly = computed(() => globalSlotRegistry.listAssembly());
const slotErrors = computed(() => globalSlotRegistry.listErrors());
const registeredCommands = computed(() => globalCommandRegistry.list());

function handleSelectSingle(slotName: string, value: string): void {
  setSingleSlotSelection(slotName, value || undefined);
}

/** 装配下拉选项：空值＝自动（单候选优先），内置默认单独一档，退位候选把原因写进描述。 */
function buildSlotOptions(item: SlotAssemblySnapshot): { value: string; label: string; desc?: string }[] {
  return [
    { value: '', label: '自动（单候选优先）' },
    { value: 'host/default', label: '内置默认' },
    ...item.entries.map(cand => ({
      value: cand.key,
      label: cand.key,
      desc: cand.abdicated ? '已退位（渲染异常，暂不参与）' : undefined,
    })),
  ];
}

function resolvePluginTabs(pluginId: string): RegisteredSettingsTab[] {
  return settingsTabs.filter(tab => tab.pluginId === pluginId);
}

/** 刷新快照的禁用原因：zip 安装的插件没有源目录，只能重装新版本。 */
function refreshBlockReason(plugin: RegisteredPluginInfo): string {
  if (plugin.sourceType === 'zip') return '该插件是安装包安装的，没有源目录可刷新（请重装新版本）';
  if (plugin.sourceDir) return `重新从 ${plugin.sourceDir} 拷贝快照并重新应用`;
  return '该插件没有记录安装来源（内置插件或旧版安装），无法刷新快照';
}

async function runAction(action: () => Promise<unknown>): Promise<void> {
  actionError.value = null;
  try {
    await action();
  } catch (err) {
    actionError.value = err instanceof Error ? err.message : String(err);
  }
}

async function handleToggle(plugin: RegisteredPluginInfo): Promise<void> {
  busyId.value = plugin.id;
  await runAction(() => togglePlugin(plugin.id));
  busyId.value = null;
}

async function handleInstall(): Promise<void> {
  installing.value = true;
  await runAction(installPluginFromDir);
  installing.value = false;
}

/**
 * 从 zip 安装包安装：先取摘要，用户确认能力后才真正安装。
 *
 * <p>顺序不能反：装完再问「它要 native 权限」等于问晚了 —— 文件已经落盘、原生模块随时能起来。</p>
 */
async function handleInstallPackage(): Promise<void> {
  installing.value = true;
  actionError.value = null;
  try {
    const preview = await pickPluginPackage();
    if (!preview) return;
    const permissions = preview.manifest.permissions ?? [];
    const permissionText = permissions.length
      ? `\n\n它会用到：${permissions.map(item => PERMISSION_LABELS[item] ?? item).join('、')}`
      : '';
    const description = preview.manifest.description ? `\n\n${preview.manifest.description}` : '';
    const confirmed = await confirm({
      title: '安装插件',
      content: `安装「${preview.manifest.name}」v${preview.manifest.version}？${description}${permissionText}`,
      confirmText: '安装',
    });
    if (!confirmed) return;
    await installPluginPackage(preview);
  } catch (err) {
    actionError.value = err instanceof Error ? err.message : String(err);
  } finally {
    installing.value = false;
  }
}

async function handleRefresh(plugin: RegisteredPluginInfo): Promise<void> {
  busyId.value = plugin.id;
  await runAction(() => refreshPluginSnapshot(plugin.id));
  busyId.value = null;
}

async function handleUninstall(plugin: RegisteredPluginInfo): Promise<void> {
  const confirmed = await confirm({
    title: '卸载插件',
    content: `确定卸载「${plugin.name}」吗？插件文件会从本机删除，它带来的界面改动会立即撤销。`,
    type: 'danger',
    confirmText: '卸载',
  });
  if (!confirmed) return;
  busyId.value = plugin.id;
  await runAction(() => uninstallPlugin(plugin.id));
  busyId.value = null;
}
</script>

<template>
  <div class="plugins-tab space-y-6">
    <header class="flex items-start justify-between gap-4">
      <div class="min-w-0">
        <div class="flex items-center gap-2">
          <h2 class="text-base font-semibold text-lx-primary">插件</h2>
          <span class="plugins-badge">已启用 {{ activeCount }} 个</span>
        </div>
        <p class="mt-1 text-xs text-lx-secondary">
          插件可改变界面、增加设置页 Tab 或扩展交互能力，停用即完整撤销。
        </p>
      </div>
      <div v-if="supported" class="flex shrink-0 gap-2">
        <button type="button" class="plugins-btn" @click="runAction(openPluginsDir)">打开插件目录</button>
        <button
          type="button"
          class="plugins-btn"
          :disabled="loading"
          title="只重读已安装插件的 manifest，不复制文件"
          @click="runAction(reloadInstalledPlugins)"
        >
          重新扫描清单
        </button>
        <button
          type="button"
          class="plugins-btn"
          :disabled="installing"
          title="选开发中的插件目录，改完源码可用卡片上的「刷新快照」重新拷贝"
          @click="handleInstall"
        >
          {{ installing ? '安装中…' : '从目录安装' }}
        </button>
        <button
          type="button"
          class="plugins-btn plugins-btn--primary"
          :disabled="installing"
          title="选 zip 安装包，顶层须是插件目录；安装前会列出它用到的能力"
          @click="handleInstallPackage"
        >
          {{ installing ? '安装中…' : '安装插件包' }}
        </button>
      </div>
    </header>

    <div class="plugins-switch" role="tablist">
      <button
        v-for="group in pluginGroups"
        :key="group.key"
        type="button"
        role="tab"
        :aria-selected="activeGroup === group.key"
        :class="['plugins-switch__item', activeGroup === group.key ? 'plugins-switch__item--active' : '']"
        @click="selectedGroup = group.key"
      >
        {{ group.label }} {{ group.count }}
      </button>
    </div>

    <p class="plugins-group-hint">
      <template v-if="activeGroup === 'builtin'">
        随应用一起分发，跟版本更新；不能卸载，只能停用。
      </template>
      <template v-else>
        你自己装的插件，装的是目录快照，改仓库或源目录不会自动生效。
      </template>
    </p>

    <p v-if="actionError || loadError" class="plugins-error">{{ actionError || loadError }}</p>

    <section>
      <p v-if="!supported" class="plugins-empty">安装第三方插件仅在桌面端可用。</p>
      <p v-else-if="visiblePlugins.length === 0" class="plugins-empty">
        <template v-if="activeGroup === 'thirdParty'">
          还没有安装第三方插件。点右上角「安装插件包」选 zip 安装包，或「从目录安装」选包含 manifest.json 的插件目录。
        </template>
        <template v-else>没有内置插件。</template>
      </p>
      <ul v-else class="space-y-2">
        <li v-for="plugin in visiblePlugins" :key="plugin.id" class="plugins-card" :data-plugin-id="plugin.id">
          <div class="min-w-0 flex-1">
            <div class="flex items-center gap-2">
              <span class="truncate text-sm font-medium text-lx-primary">{{ plugin.name }}</span>
              <span class="text-[11px] text-lx-tertiary">v{{ plugin.version }}</span>
              <span v-if="plugin.author" class="text-[11px] text-lx-tertiary">· {{ plugin.author }}</span>
              <span v-if="plugin.builtin" class="plugins-badge plugins-badge--builtin">内置</span>
              <span v-if="plugin.active" class="plugins-badge">已应用</span>
            </div>
            <p v-if="plugin.description" class="mt-0.5 line-clamp-2 text-xs text-lx-secondary">{{ plugin.description }}</p>
            <p v-if="plugin.error" class="mt-1 text-xs text-lx-danger">{{ plugin.error }}</p>
          </div>
          <div class="flex shrink-0 gap-2">
            <button
              v-for="tab in resolvePluginTabs(plugin.id)"
              :key="tab.key"
              type="button"
              class="plugins-btn"
              @click="emit('openTab', tab.key)"
            >
              {{ tab.title }}
            </button>
            <button
              type="button"
              class="plugins-btn"
              data-testid="plugin-refresh"
              :disabled="busyId === plugin.id || !plugin.sourceDir"
              :title="refreshBlockReason(plugin)"
              @click="handleRefresh(plugin)"
            >
              {{ busyId === plugin.id ? '刷新中…' : '刷新快照' }}
            </button>
            <button
              v-if="!plugin.builtin"
              type="button"
              class="plugins-btn"
              :disabled="busyId === plugin.id"
              @click="handleUninstall(plugin)"
            >
              卸载
            </button>
            <button
              type="button"
              :class="['plugins-btn', plugin.active ? '' : 'plugins-btn--primary']"
              :disabled="busyId === plugin.id"
              @click="handleToggle(plugin)"
            >
              {{ plugin.active ? '停用' : '应用' }}
            </button>
          </div>
        </li>
      </ul>
    </section>

    <!-- 体检不过的插件不会进入上面的列表（整体跳过注册），原因必须单独显示，否则用户只看到它"消失了" -->
    <section v-if="loadFailures.length > 0" class="space-y-2 border-t border-lx-border-subtle pt-4">
      <div>
        <h3 class="text-sm font-medium text-lx-primary">加载失败（{{ loadFailures.length }}）</h3>
        <p class="text-xs text-lx-tertiary">这些插件体检没通过，没有被加载。修好后点「重新扫描清单」重试。</p>
      </div>
      <ul class="space-y-2">
        <li v-for="failure in loadFailures" :key="failure.id" class="plugins-card">
          <div class="min-w-0">
            <div class="flex items-center gap-2">
              <span class="truncate text-sm font-medium text-lx-primary">{{ failure.name }}</span>
              <span class="text-[11px] font-mono text-lx-tertiary">{{ failure.code }}</span>
            </div>
            <p class="mt-0.5 text-xs text-lx-danger">{{ failure.message }}</p>
            <p class="mt-0.5 text-[11px] text-lx-tertiary">插件 ID：{{ failure.id }}</p>
          </div>
        </li>
      </ul>
    </section>

    <section class="space-y-3 border-t border-lx-border-subtle pt-4">
      <div class="flex items-center justify-between gap-2">
        <div>
          <h3 class="text-sm font-medium text-lx-primary">当前装配</h3>
          <p class="text-xs text-lx-tertiary">查看已声明槽位的候选、生效项、冲突与异常退位状态。</p>
        </div>
        <button type="button" class="plugins-btn" @click="showAssembly = !showAssembly">
          {{ showAssembly ? '收起装配' : '查看当前装配' }}
        </button>
      </div>

      <div v-if="showAssembly" class="space-y-3">
        <div v-if="slotErrors.length > 0" class="plugins-error space-y-1">
          <div class="font-medium">已捕获并退位的渲染异常（{{ slotErrors.length }}）</div>
          <div v-for="err in slotErrors" :key="`${err.slot}::${err.key}`" class="text-xs">
            {{ err.slot }} / {{ err.key }}：{{ err.message }}
          </div>
        </div>

        <div class="space-y-2">
          <div
            v-for="item in slotAssembly"
            :key="item.slot"
            class="plugins-card justify-between"
          >
            <div class="min-w-0">
              <div class="flex items-center gap-2">
                <span class="text-xs font-mono text-lx-primary">{{ item.slot }}</span>
                <span class="plugins-badge">{{ item.kind ?? 'single' }}</span>
                <span
                  v-if="item.singleResolution?.status === 'conflict'"
                  class="text-xs text-lx-warning"
                >
                  多候选冲突（已回落内置）
                </span>
              </div>
              <div class="mt-1 text-xs text-lx-tertiary">
                候选：{{ item.entries.length ? item.entries.map(e => e.key + (e.abdicated ? ' [已退位]' : '')).join('、') : '内置默认' }}
              </div>
            </div>
            <!-- 宽度由外层收口：LxSelect 触发器是 w-full，在 flex 行里不给定宽会塌成内容宽 -->
            <div v-if="item.kind === 'single' && item.entries.length > 0" class="w-64 shrink-0">
              <SettingsSelect
                :id="`slot-select-${item.slot}`"
                :label="`${item.slot} 生效插件`"
                :model-value="item.selectedKey ?? ''"
                :options="buildSlotOptions(item)"
                placeholder="未生效"
                @update:model-value="handleSelectSingle(item.slot, $event)"
              />
            </div>
          </div>
        </div>

        <div v-if="registeredCommands.length > 0" class="text-xs text-lx-secondary">
          已注册命令（{{ registeredCommands.length }}）：{{ registeredCommands.map(c => `/${c.name} (${c.key})`).join('、') }}
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.plugins-card {
  display: flex;
  align-items: center;
  gap: 1rem;
  padding: 0.75rem 1rem;
  border: 1px solid var(--lx-border-subtle);
  border-radius: var(--lx-radius-md);
  background: var(--lx-surface-elevated);
}
.plugins-badge {
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 11px;
  color: var(--lx-accent);
  background: var(--lx-accent-soft);
}
/* 内置是「身份」，不是「状态」：用中性色，别和「已应用」抢注意力 */
.plugins-badge--builtin {
  color: var(--lx-text-secondary);
  background: transparent;
  border: 1px solid var(--lx-border-default);
}
.plugins-btn {
  padding: 0.375rem 0.75rem;
  border: 1px solid var(--lx-border-default);
  border-radius: var(--lx-radius-md);
  font-size: 12px;
  color: var(--lx-text-primary);
  background: var(--lx-surface-elevated);
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease;
}
.plugins-btn:hover:not(:disabled) { background: var(--lx-surface-hover); }
.plugins-btn:disabled { opacity: 0.5; cursor: not-allowed; }
.plugins-btn--primary { border-color: var(--lx-accent); color: var(--lx-text-on-accent); background: var(--lx-accent); }
.plugins-btn--primary:hover:not(:disabled) { background: var(--lx-accent-hover); }
.plugins-switch {
  display: inline-flex;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--lx-border-subtle);
  border-radius: var(--lx-radius-md);
  background: var(--lx-surface-hover);
}
.plugins-switch__item {
  padding: 0.25rem 0.75rem;
  border: none;
  border-radius: calc(var(--lx-radius-md) - 2px);
  font-size: 12px;
  color: var(--lx-text-secondary);
  background: transparent;
  cursor: pointer;
  transition: background-color 150ms ease, color 150ms ease;
}
.plugins-switch__item:hover { color: var(--lx-text-primary); }
.plugins-switch__item--active {
  color: var(--lx-text-primary);
  background: var(--lx-surface-elevated);
  box-shadow: 0 1px 2px rgb(0 0 0 / 0.06);
}
.plugins-group-hint {
  margin: -0.25rem 0 0.25rem;
  font-size: 12px;
  color: var(--lx-text-tertiary);
}
.plugins-empty {
  padding: 1.25rem;
  border: 1px dashed var(--lx-border-default);
  border-radius: var(--lx-radius-md);
  font-size: 12px;
  text-align: center;
  color: var(--lx-text-tertiary);
}
.plugins-error {
  padding: 0.5rem 0.75rem;
  border-radius: var(--lx-radius-md);
  font-size: 12px;
  color: var(--lx-danger);
  background: var(--lx-danger-soft);
}
</style>
