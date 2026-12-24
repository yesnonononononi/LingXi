<script setup lang="ts">
import {computed} from 'vue';
import TerminalPane from './TerminalPane.vue';
import {PLUGIN_ID, useHostContext} from './host';
import type {PreviewPanelOverlayOwner} from './contract';

/**
 * 终端常驻层。
 *
 * <p>挂 `preview.panel.overlay` 而不是内容区：内容区切走就卸载，终端会跟着丢屏幕内容 ——
 * 但 pty 进程还在跑，回来只看到一片空白，比直接崩掉更难理解。常驻层里按
 * `activeTabKey` 做 `v-show`，切走只是不可见，scrollback 与光标位置都还在。</p>
 *
 * <p>一页终端对应一个 `TerminalPane`（各自一条 pty 会话）：标签开几个就渲染几个，
 * 每个实例自己启停 pty，切走只是 `v-show` 隐掉。</p>
 */
const props = defineProps<PreviewPanelOverlayOwner>();
const ctx = useHostContext();

interface PaneSpec {
  /** 标签条里的全局键：拿来做 `v-show` 与 diff。 */
  readonly key: string;
  /** 插件内标签 id：pane 卸载时要拿它注销「还开着的终端」台账。 */
  readonly tabId: string;
  readonly shell: string;
}

const panes = computed<PaneSpec[]>(() =>
  props.tabs
    .filter(tab => tab.pluginId === PLUGIN_ID && tab.kind === 'plugin')
    .map(tab => {
      const data = tab.data as {shell?: unknown} | undefined;
      return {
        key: tab.key,
        tabId: tab.targetId,
        shell: typeof data?.shell === 'string' ? data.shell : '',
      };
    }),
);

const activeKey = computed(() => props.activeTabKey);
</script>

<template>
  <div :class="$style.layer">
    <TerminalPane
      v-for="pane in panes"
      v-show="pane.key === activeKey"
      :key="pane.key"
      :tab-id="pane.tabId"
      :terminal="ctx.terminal"
      :shell="pane.shell"
      :workspace-dir="props.workspaceDir ?? ''"
      :session-id="props.sessionId ?? null"
      :actions="props.actions"
      :active="pane.key === activeKey"
      :is-dark="props.isDark"
    />
  </div>
</template>

<style module>
/* 层本身不吃指针事件：其他标签（文件预览、画布）还要能操作 */
.layer {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.layer > * {
  pointer-events: auto;
}
</style>
