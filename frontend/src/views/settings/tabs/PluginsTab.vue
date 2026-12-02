<script setup lang="ts">
import {computed, ref} from 'vue';
import {useConfirm} from '../../../composables/useConfirm';
import {setSingleSlotSelection, togglePlugin, usePluginHost} from '../../../plugins/pluginHost';
import {globalCommandRegistry, globalSlotRegistry, type SlotAssemblySnapshot} from '../../../extensions';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
import ActionMenu from '../../../components/common/ActionMenu.vue';
import type {ActionMenuItem} from '../../../components/common/actionMenu';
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
import LxInput from '../../../components/common/LxInput.vue';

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
  window: '可创建置顶悬浮窗口并读取光标位置',
  storage: '插件私有存储',
  slots: '界面槽位',
  settings: '设置页 Tab',
  mcp: '可向 Agent 注册工具（模型会调用它执行动作）',
};

const actionError = ref<string | null>(null);
const busyId = ref<string | null>(null);
const installing = ref(false);
const showAssembly = ref(false);

/** 内置插件随应用分发、拆不掉；第三方插件是用户自己装的。两类混在一个列表里看不过来。 */
type PluginGroupKey = 'builtin' | 'thirdParty';

const GROUP_LABELS: Readonly<Record<PluginGroupKey, string>> = {
  builtin: '内置插件',
  thirdParty: '第三方插件',
};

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
  { key: 'builtin', label: GROUP_LABELS.builtin, count: builtinPlugins.value.length },
  { key: 'thirdParty', label: GROUP_LABELS.thirdParty, count: thirdPartyPlugins.value.length },
]);

/**
 * 列表搜索词。
 *
 * <p>只过滤展示，不改动插件状态；Tab 上的计数仍是分组总数，不受搜索影响 ——
 * 那是「装了多少个」，不是「搜出几个」。</p>
 */
const searchQuery = ref('');
const searchKeyword = computed(() => searchQuery.value.trim().toLowerCase());

/** 命中「名称 / ID / 作者 / 描述」：插件名重复时用户常靠 ID 或作者认人。 */
function matchesKeyword(plugin: RegisteredPluginInfo, keyword: string): boolean {
  return [plugin.name, plugin.id, plugin.author, plugin.description]
    .some(field => (field ?? '').toLowerCase().includes(keyword));
}

/** 当前分组里通过搜索的插件；无搜索词时就是整组。 */
const visiblePlugins = computed(() => {
  const list = pluginsInGroup(activeGroup.value);
  const keyword = searchKeyword.value;
  return keyword ? list.filter(plugin => matchesKeyword(plugin, keyword)) : list;
});

/** 没有声明作者的插件归到这一段，永远排在最后。 */
const UNKNOWN_AUTHOR = '未署名创作者';

interface PluginAuthorSection {
  author: string;
  plugins: RegisteredPluginInfo[];
}

/**
 * 按创作者分段：插件一多，作者就是最自然的归类维度，比一长串平铺卡片好找。
 *
 * <p>段序规则：插件数降序（装得多说明用得多），同数量保持登记顺序（`sort` 稳定），
 * 未署名的一段垫底 —— 它不是「一个创作者」，不该混在真名之间。</p>
 */
const pluginSections = computed<PluginAuthorSection[]>(() => {
  const buckets = new Map<string, RegisteredPluginInfo[]>();
  for (const plugin of visiblePlugins.value) {
    const author = plugin.author?.trim() || UNKNOWN_AUTHOR;
    const bucket = buckets.get(author);
    if (bucket) bucket.push(plugin);
    else buckets.set(author, [plugin]);
  }
  return [...buckets]
    .map(([author, list]) => ({ author, plugins: list }))
    .sort((a, b) => {
      const unknownDelta = Number(a.author === UNKNOWN_AUTHOR) - Number(b.author === UNKNOWN_AUTHOR);
      if (unknownDelta !== 0) return unknownDelta;
      return b.plugins.length - a.plugins.length;
    });
});

/** 另一个分组里的命中数：搜索不分栏，坑的是用户以为「没装」，所以给一条切过去的入口。 */
const otherGroupMatchCount = computed(() => {
  const keyword = searchKeyword.value;
  if (!keyword) return 0;
  return pluginsInGroup(otherGroup(activeGroup.value)).filter(plugin => matchesKeyword(plugin, keyword)).length;
});

function switchToOtherGroup(): void {
  selectedGroup.value = otherGroup(activeGroup.value);
}

/** 头部「更多操作」：四个入口原来各占一个按钮，全部收进同一个菜单，避免头部被按钮挤爆。 */
const pluginActions = computed<ActionMenuItem[]>(() => [
  {
    key: 'open-dir',
    label: '打开插件目录',
    hint: '在文件管理器里打开已安装插件目录',
    onSelect: () => runAction(openPluginsDir),
  },
  {
    key: 'rescan',
    label: '重新扫描清单',
    hint: '只重读已安装插件的 manifest，不复制文件',
    disabled: loading.value,
    onSelect: () => runAction(reloadInstalledPlugins),
  },
  {
    key: 'install-dir',
    label: installing.value ? '从目录安装（安装中…）' : '从目录安装',
    hint: '选开发中的插件目录，改完源码可用卡片上的刷新快照重新拷贝',
    disabled: installing.value,
    onSelect: handleInstall,
  },
  {
    key: 'install-package',
    label: installing.value ? '安装插件包（安装中…）' : '安装插件包',
    hint: '选 zip 安装包，顶层须是插件目录；安装前会列出它用到的能力',
    disabled: installing.value,
    onSelect: handleInstallPackage,
  },
]);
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
        <h2 class="text-base font-semibold text-lx-primary">插件</h2>
      </div>
      <div v-if="supported" class="flex shrink-0 items-center gap-2">
        <ActionMenu :items="pluginActions" label="插件操作" />
      </div>
    </header>

    <div class="plugins-toolbar">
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

      <div v-if="supported" class="plugins-search">
        <svg class="plugins-search__icon" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M21 21l-4.35-4.35M17 11a6 6 0 11-12 0 6 6 0 0112 0z" />
        </svg>
        <LxInput
          v-model="searchQuery"
          type="text"
          class="plugins-search__input"
          placeholder="搜索名称、ID、作者或描述"
          label="搜索插件"
        />
        <button
          v-if="searchQuery"
          type="button"
          class="plugins-search__clear"
          title="清空搜索"
          @click="searchQuery = ''"
        >
          <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.4" d="M6 6l12 12M18 6L6 18" />
          </svg>
        </button>
      </div>
    </div>

    <p v-if="actionError || loadError" class="plugins-error">{{ actionError || loadError }}</p>

    <section>
      <p v-if="!supported" class="plugins-empty">安装第三方插件仅在桌面端可用。</p>
      <LxSkeleton v-else-if="loading && visiblePlugins.length === 0" variant="cards" :rows="3" label="正在加载插件列表" />
      <p v-else-if="visiblePlugins.length === 0" class="plugins-empty">
        <template v-if="searchKeyword">
          {{ activeGroup === 'builtin' ? '内置插件' : '第三方插件' }}里没有匹配「{{ searchQuery.trim() }}」的插件。
          <button
            v-if="otherGroupMatchCount > 0"
            type="button"
            class="plugins-link"
            @click="switchToOtherGroup"
          >
            在{{ GROUP_LABELS[otherGroup(activeGroup)] }}中查看 {{ otherGroupMatchCount }} 个匹配
          </button>
        </template>
        <template v-else-if="activeGroup === 'thirdParty'">
          还没有安装第三方插件。点右上角「安装插件包」选 zip 安装包，或「从目录安装」选包含 manifest.json 的插件目录。
        </template>
        <template v-else>没有内置插件。</template>
      </p>
      <div v-else class="space-y-4">
        <div v-for="section in pluginSections" :key="section.author" class="plugins-group" :data-plugin-author="section.author">
          <div class="plugins-group__head">
            <h3 class="plugins-group__author">{{ section.author }}</h3>
            <span class="plugins-group__count">{{ section.plugins.length }}</span>
          </div>
          <ul class="space-y-2">
            <li v-for="plugin in section.plugins" :key="plugin.id" class="plugins-card" :data-plugin-id="plugin.id">
              <div class="min-w-0 flex-1">
                <div class="flex items-center gap-2">
                  <span class="truncate text-sm font-medium text-lx-primary">{{ plugin.name }}</span>
                  <span class="text-[11px] text-lx-tertiary">v{{ plugin.version }}</span>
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
                  v-if="plugin.removable"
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
        </div>
      </div>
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
.plugins-group__head {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  margin-bottom: 0.5rem;
}
.plugins-group__author {
  font-size: 12px;
  font-weight: 500;
  color: var(--lx-text-secondary);
}
.plugins-group__count {
  padding: 0 6px;
  border-radius: 999px;
  font-size: 11px;
  color: var(--lx-text-tertiary);
  background: var(--lx-surface-hover);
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
.plugins-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 0.75rem;
}
.plugins-search {
  position: relative;
  width: 13rem;
  max-width: 100%;
}
.plugins-search__icon {
  position: absolute;
  left: 0.625rem;
  top: 50%;
  width: 0.875rem;
  height: 0.875rem;
  transform: translateY(-50%);
  pointer-events: none;
  color: var(--lx-text-tertiary);
}
.plugins-search__input {
  width: 100%;
  height: 30px;
  padding: 0 1.75rem 0 2rem;
  border-radius: var(--lx-radius-md);
  font-size: 12px;
  color: var(--lx-text-primary);
  background: var(--lx-field-bg);
  outline: none;
}
.plugins-search__input::placeholder { color: var(--lx-text-tertiary); }
.plugins-search__clear {
  position: absolute;
  right: 0.375rem;
  top: 50%;
  padding: 2px;
  border: none;
  border-radius: 999px;
  transform: translateY(-50%);
  color: var(--lx-text-tertiary);
  background: transparent;
  cursor: pointer;
}
.plugins-search__clear:hover { color: var(--lx-text-primary); }
.plugins-link {
  display: block;
  margin: 0.5rem auto 0;
  padding: 0;
  border: none;
  font-size: 12px;
  color: var(--lx-accent);
  background: transparent;
  text-decoration: underline;
  cursor: pointer;
}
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
