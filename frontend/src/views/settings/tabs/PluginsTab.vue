<script setup lang="ts">
import {computed, ref} from 'vue';
import {useConfirm} from '../../../composables/useConfirm';
import {togglePlugin, usePluginHost} from '../../../plugins/pluginHost';
import {installPluginFromDir, openPluginsDir, reloadInstalledPlugins, uninstallPlugin, useInstalledPlugins} from '../../../plugins/installedPlugins';
import type {RegisteredPluginInfo, RegisteredSettingsTab} from '../../../plugins/types';

/** 插件管理入口：只认插件本身，不关心插件内部改了哪些界面。 */
const emit = defineEmits<{ (e: 'openTab', tabKey: string): void }>();
const { plugins, settingsTabs } = usePluginHost();
const { supported, loading, error: loadError } = useInstalledPlugins();
const { confirm } = useConfirm();

const actionError = ref<string | null>(null);
const busyId = ref<string | null>(null);
const installing = ref(false);

const installedPlugins = computed(() => plugins.value.filter(p => p.source === 'installed'));
const builtinPlugins = computed(() => plugins.value.filter(p => p.source === 'builtin'));
const activeCount = computed(() => plugins.value.filter(p => p.active).length);

function resolvePluginTabs(pluginId: string): RegisteredSettingsTab[] {
  return settingsTabs.filter(tab => tab.pluginId === pluginId);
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
          插件可以改变任意界面、增加设置页 Tab 或扩展交互能力。应用后立即生效，停用即完整撤销。
        </p>
      </div>
      <div v-if="supported" class="flex shrink-0 gap-2">
        <button type="button" class="plugins-btn" @click="runAction(openPluginsDir)">打开插件目录</button>
        <button type="button" class="plugins-btn" :disabled="loading" @click="runAction(reloadInstalledPlugins)">重新扫描</button>
        <button type="button" class="plugins-btn plugins-btn--primary" :disabled="installing" @click="handleInstall">
          {{ installing ? '安装中…' : '从目录安装' }}
        </button>
      </div>
    </header>

    <p v-if="actionError || loadError" class="plugins-error">{{ actionError || loadError }}</p>

    <section>
      <h3 class="plugins-section-title">已安装</h3>
      <p v-if="!supported" class="plugins-empty">安装第三方插件仅在桌面端可用。</p>
      <p v-else-if="installedPlugins.length === 0" class="plugins-empty">
        还没有安装插件。选择一个包含 manifest.json 的插件目录即可安装。
      </p>
      <ul v-else class="space-y-2">
        <li v-for="plugin in installedPlugins" :key="plugin.id" class="plugins-card" :data-plugin-id="plugin.id">
          <div class="min-w-0 flex-1">
            <div class="flex items-center gap-2">
              <span class="truncate text-sm font-medium text-lx-primary">{{ plugin.name }}</span>
              <span class="text-[11px] text-lx-tertiary">v{{ plugin.version }}</span>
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
            <button type="button" class="plugins-btn" :disabled="busyId === plugin.id" @click="handleUninstall(plugin)">卸载</button>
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

    <section v-if="builtinPlugins.length > 0">
      <h3 class="plugins-section-title">内置</h3>
      <ul class="space-y-2">
        <li v-for="plugin in builtinPlugins" :key="plugin.id" class="plugins-card" :data-plugin-id="plugin.id">
          <div class="min-w-0 flex-1">
            <div class="flex items-center gap-2">
              <span class="truncate text-sm font-medium text-lx-primary">{{ plugin.name }}</span>
              <span v-if="plugin.active" class="plugins-badge">已启用</span>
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
              :class="['plugins-btn shrink-0', plugin.active ? '' : 'plugins-btn--primary']"
              :disabled="busyId === plugin.id"
              @click="handleToggle(plugin)"
            >
              {{ plugin.active ? '停用' : '启用' }}
            </button>
          </div>
        </li>
      </ul>
    </section>
  </div>
</template>

<style scoped>
.plugins-section-title { margin-bottom: 0.5rem; font-size: 12px; font-weight: 600; color: var(--lx-text-secondary); }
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
