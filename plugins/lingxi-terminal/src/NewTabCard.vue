<script setup lang="ts">
import type {PreviewNewTabCardOwner} from './contract';
import {TERMINAL_ICON, useHostContext} from './host';
import {t} from './i18n';
import {createTerminal} from './terminals';

/**
 * 新标签页上的「终端」入口卡片，和「设计原型」并排。
 *
 * <p>卡片由插件贡献：插件停用后卡片跟着消失，不会留下点了没反应的死入口。
 * 点的时候用 `replaceKey` 顶掉当前这张空白页，用户看到的是原地变成终端，而不是又多开一页；
 * 这里走 {@link createTerminal} 而不是 openTerminal —— 用户点卡片就是要**再开一页**，
 * 已有终端在跑时切回旧标签，正是「新标签页里点终端没反应」的旧毛病。</p>
 */
const props = defineProps<PreviewNewTabCardOwner>();
const ctx = useHostContext();

function open(): void {
  createTerminal(ctx, {replaceKey: props.tabId ? `new:${props.tabId}` : undefined});
}
</script>

<template>
  <button
    type="button"
    :class="$style.card"
    data-testid="new-tab-open-terminal"
    :title="t('terminalPlugin.newTabCardTooltip', undefined, '终端：在右侧预览面板打开本机 shell')"
    @click="open"
  >
    <span :class="$style.icon">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
        <path stroke-linecap="round" stroke-linejoin="round" :d="TERMINAL_ICON" />
      </svg>
    </span>
    <span :class="$style.meta">
      <span :class="$style.title">{{ t('terminalPlugin.newTabCardTitle', undefined, '终端') }}</span>
      <span :class="$style.desc">{{ t('terminalPlugin.newTabCardDesc', undefined, '打开本机 PowerShell 或命令提示符，以你的用户权限执行') }}</span>
    </span>
  </button>
</template>

<style module>
.card { display: flex; align-items: center; gap: 10px; padding: 10px 12px; border: 1px solid var(--file-line, #e4e4e7); border-radius: 10px; background: transparent; color: inherit; text-align: left; cursor: pointer; min-width: 0; transition: background-color 150ms ease; }
.card:hover { background: var(--file-tab, #f4f4f5); }
.icon { display: grid; place-items: center; width: 28px; height: 28px; border-radius: 8px; background: var(--file-tab, #f4f4f5); color: var(--file-muted, #71717a); flex-shrink: 0; }
.icon svg { width: 15px; height: 15px; }
.meta { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.title { font-size: var(--lx-font-size-md, 13px); font-weight: 500; }
.desc { font-size: var(--lx-font-size-xs, 11px); color: var(--file-muted, #71717a); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
