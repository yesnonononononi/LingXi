<script setup lang="ts">
import {onMounted, ref} from 'vue';
import {SHELL_PREF_KEY, TERMINAL_ICON, TERMINAL_TAB_ID, useHostContext} from './host';
import type {TerminalShellInfo} from './contract';

/**
 * 设置页：选 shell、开终端。
 *
 * <p>shell 三选一靠 `shells.list` 现查，不是写死列表 —— 没装 PowerShell 7 的机器
 * 不该看到一个点了报错的选项。</p>
 */
const ctx = useHostContext();
const shells = ref<TerminalShellInfo[]>([]);
const selected = ref(ctx.storage.get<string>(SHELL_PREF_KEY, ''));
const loading = ref(true);
const error = ref('');

function toMessage(err: unknown): string {
  return err instanceof Error ? err.message : String(err);
}

onMounted(async () => {
  try {
    await ctx.runtime.start();
    shells.value = await ctx.runtime.request<TerminalShellInfo[]>('shells.list');
  } catch (err) {
    error.value = toMessage(err);
  } finally {
    loading.value = false;
  }
});

function choose(kind: string, available: boolean): void {
  if (!available) return;
  selected.value = kind;
  ctx.storage.set(SHELL_PREF_KEY, kind);
}

/** 重开标签而不是改运行中会话的 data：换 shell 必须换一条 pty，旧的留着也没用。 */
function openTerminal(): void {
  ctx.previewTabs.close(TERMINAL_TAB_ID);
  ctx.previewTabs.open({
    id: TERMINAL_TAB_ID,
    title: '终端',
    iconPath: TERMINAL_ICON,
    data: {shell: selected.value},
  });
}
</script>

<template>
  <div :class="$style.root">
    <h3 :class="$style.heading">终端</h3>
    <p :class="$style.hint">
      终端跑在你自己的用户账号下（不是 Agent 沙箱），能读写你有权限的文件。
    </p>

    <p v-if="loading" :class="$style.hint">正在检测本机 shell…</p>
    <p v-else-if="error" :class="$style.error">{{ error }}</p>
    <ul v-else :class="$style.list">
      <li v-for="shell in shells" :key="shell.kind" :class="$style.item">
        <label :class="$style.option" :data-disabled="!shell.available">
          <input
            type="radio"
            name="lx-terminal-shell"
            :checked="selected === shell.kind"
            :disabled="!shell.available"
            @change="choose(shell.kind, shell.available)"
          />
          <span :class="$style.label">{{ shell.label }}</span>
          <span :class="$style.path">{{ shell.available ? shell.path : '未安装' }}</span>
        </label>
      </li>
    </ul>

    <button :class="$style.primary" type="button" @click="openTerminal">打开终端</button>
  </div>
</template>

<style module>
.root {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 4px 2px 12px;
  color: var(--lx-text-secondary, #a1a1aa);
  font-size: 13px;
}

.heading {
  margin: 0;
  font-size: 13px;
  font-weight: 600;
  color: var(--lx-text-primary, #e4e4e7);
}

.hint {
  margin: 0;
  font-size: 12px;
  color: var(--lx-text-muted, #71717a);
}

.error {
  margin: 0;
  font-size: 12px;
  color: var(--lx-danger, #ef4444);
}

.list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.item {
  margin: 0;
}

.option {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border: 1px solid var(--lx-border-subtle, rgba(255, 255, 255, 0.1));
  border-radius: 8px;
  cursor: pointer;
}

.option[data-disabled='true'] {
  cursor: not-allowed;
  opacity: 0.5;
}

.label {
  color: var(--lx-text-primary, #e4e4e7);
}

.path {
  margin-left: auto;
  font-size: 11px;
  color: var(--lx-text-muted, #71717a);
}

.primary {
  align-self: flex-start;
  padding: 5px 12px;
  border: 1px solid var(--lx-accent, #3b82f6);
  border-radius: 8px;
  background: var(--lx-accent-soft, rgba(59, 130, 246, 0.16));
  color: var(--lx-accent, #3b82f6);
  font-size: 12px;
  cursor: pointer;
}
</style>
