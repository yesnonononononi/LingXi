<script setup lang="ts">
import {FitAddon} from '@xterm/addon-fit';
import {Terminal} from '@xterm/xterm';
import {computed, nextTick, onBeforeUnmount, ref, useCssModule, watch} from 'vue';
import type {PluginRuntimeApi, RuntimeExitInfo, SpawnResult, TerminalShellInfo} from './contract';
import {SHELL_PREF_KEY, useHostContext} from './host';
import LxSelect from './lxSelect';
import {createTerminalMenuActions, resolveTerminalMenuCommands} from './terminalContextMenu';
import {
  drainTerminalCommands,
  registerTerminalWriter,
  releaseTerminal,
  unregisterTerminalWriter,
} from './terminals';
import {resolveTerminalTheme} from './xtermTheme';
import {resolveTerminalOptions} from './xtermOptions';

/**
 * 一个终端面板：xterm 负责渲染与键盘，pty 在插件的 node 运行时里。
 *
 * <p>为什么 xterm 实例故意不进响应式：它内部维护 DOM、渲染上下文与滚动缓冲，
 * 交给 Vue 代理会让每次输入都过一遍 Proxy，长输出时卡到不能用。</p>
 *
 * <p>生命周期跟着面板走：挂载即连接，卸载即 `pty.kill` 并注销台账里的标签 id ——
 * 宿主的标签条允许多开，一页一个实例，谁被关掉谁自己收尾。</p>
 */
const props = defineProps<{
  /** 插件内标签 id：卸载时用它把「还开着的终端」从台账摘掉。 */
  readonly tabId: string;
  readonly runtime: PluginRuntimeApi;
  /** 打开标签时带的 shell（空串 = 跟着设置里存的那份走）。只在连接时读。 */
  readonly shell: string;
  readonly active: boolean;
  readonly isDark: boolean;
}>();

type PaneState = 'idle' | 'starting' | 'running' | 'exited' | 'failed';

const ctx = useHostContext();
const cssModule = useCssModule();
const hostEl = ref<HTMLDivElement | null>(null);
const state = ref<PaneState>('idle');
const message = ref('');
const shellLabel = ref('终端');
/** 头部下拉的候选项：`shells.list` 现查，没装的机器不该看到点了报错的选项。 */
const shells = ref<TerminalShellInfo[]>([]);
const selectedShell = ref(props.shell || ctx.storage.get<string>(SHELL_PREF_KEY, ''));

/** 交给宿主 LxSelect 的选项：未安装的置灰而不是藏掉，用户才知道「本来有这个 shell」。 */
const shellOptions = computed(() =>
  shells.value.map(item => ({
    value: item.kind,
    label: item.available ? item.label : `${item.label}（未安装）`,
    disabled: !item.available,
  })),
);

let term: Terminal | null = null;
let fit: FitAddon | null = null;
let sessionId = '';
let offData: (() => void) | undefined;
let offExit: (() => void) | undefined;
let dataDisposable: {dispose: () => void} | undefined;
let observer: ResizeObserver | null = null;
let resizeFrame = 0;

function toMessage(err: unknown): string {
  return err instanceof Error ? err.message : String(err);
}

/** 尺寸只跟可见时的真实像素走：隐藏时容器是 0×0，fit 会算出 0 列。 */
function syncSize(): void {
  if (!term || !fit || !props.active || !hostEl.value) return;
  try {
    fit.fit();
  } catch {
    return;
  }
  if (sessionId) {
    void props.runtime.request('pty.resize', {sessionId, cols: term.cols, rows: term.rows}).catch(() => {});
  }
}

function scheduleSync(): void {
  if (resizeFrame) cancelAnimationFrame(resizeFrame);
  resizeFrame = requestAnimationFrame(() => {
    resizeFrame = 0;
    syncSize();
  });
}

function createTerminal(): Terminal {
  const instance = new Terminal(resolveTerminalOptions());
  fit = new FitAddon();
  instance.loadAddon(fit);
  instance.open(hostEl.value as HTMLDivElement);
  // 键盘字节原样交给 pty：换行与补全都由 shell 决定，前端不许替用户改
  dataDisposable = instance.onData(data => {
    if (!sessionId) return;
    void props.runtime.request('pty.write', {sessionId, data}).catch(err => {
      message.value = toMessage(err);
    });
  });
  return instance;
}

function bindRuntimeEvents(): void {
  offData?.();
  offExit?.();
  offData = props.runtime.on('pty.data', payload => {
    const data = payload as {sessionId?: string; data?: string} | undefined;
    if (!data || data.sessionId !== sessionId) return;
    term?.write(String(data.data ?? ''));
  });
  offExit = props.runtime.onExit((info: RuntimeExitInfo) => {
    state.value = 'exited';
    message.value =
      info.stderrTail.length > 0
        ? `终端进程退出（code=${info.code}）：${info.stderrTail[info.stderrTail.length - 1]}`
        : `终端进程退出（code=${info.code}）`;
  });
}

async function connect(): Promise<void> {
  if (state.value === 'starting' || state.value === 'running') return;
  state.value = 'starting';
  message.value = '';
  try {
    await props.runtime.start();
    // shell 列表跟着运行时一起拿：进程没起来时这一个调用就会抛，正好当启动失败上报
    shells.value = await props.runtime.request<TerminalShellInfo[]>('shells.list');
    // 存下来的偏好可能是已经卸掉的 shell（比如删了 PowerShell 7），不要拿着死偏好去 spawn
    const usable = shells.value.filter(item => item.available);
    if (!usable.some(item => item.kind === selectedShell.value)) {
      selectedShell.value = usable.length > 0 ? usable[0].kind : '';
    }
    const created = term === null;
    term ??= createTerminal();
    bindRuntimeEvents();
    syncSize();
    // 重连要先把上一台 shell 的屏幕清掉：旧提示符留着，用户会以为新 shell 没起来
    if (!created) term.reset();
    const result = await props.runtime.request<SpawnResult>('pty.spawn', {
      shell: selectedShell.value,
      cols: term.cols,
      rows: term.rows,
    });
    sessionId = result.sessionId;
    shellLabel.value = result.shellLabel;
    selectedShell.value = result.shell;
    state.value = 'running';
    registerTerminalWriter(props.tabId, data => {
      if (!sessionId) return;
      void props.runtime.request('pty.write', {sessionId, data}).catch(err => {
        message.value = toMessage(err);
      });
      term?.focus();
    });
    for (const queued of drainTerminalCommands(props.tabId)) {
      void props.runtime.request('pty.write', {sessionId, data: queued}).catch(err => {
        message.value = toMessage(err);
      });
    }
    syncSize();
    if (props.active) term.focus();
  } catch (err) {
    // 起不来就把原因摆在面板里：空白终端最容易被当成「插件坏了」
    state.value = 'failed';
    message.value = toMessage(err);
  }
}

/** 换 shell 必须换一条 pty：给运行中的会话改 env 是假象，旧 shell 还在跑。 */
async function onShellChange(value: string): Promise<void> {
  selectedShell.value = value;
  ctx.storage.set(SHELL_PREF_KEY, value);
  await reconnect();
}

async function disconnect(): Promise<void> {
  unregisterTerminalWriter(props.tabId);
  const id = sessionId;
  sessionId = '';
  // 状态必须落回 idle：connect() 见到 running/starting 会直接早退，
  // 于是「断开后重连」变成什么也没发生、输入全丢（换 shell 后没反应就是这个坑）
  state.value = 'idle';
  if (id) await props.runtime.request('pty.kill', {sessionId: id}).catch(() => {});
}

async function reconnect(): Promise<void> {
  await disconnect();
  await connect();
}

/** 终端右键菜单：复用宿主全站唯一的 ContextMenu 浮层，只出此刻可用的编辑命令。 */
function onContextMenu(event: MouseEvent): void {
  if (!term) return;
  const selectedText = term.getSelection();
  const commands = resolveTerminalMenuCommands({
    hasSelection: selectedText.length > 0,
    canWrite: state.value === 'running' && sessionId !== '',
  });
  if (commands.length === 0) return;
  // 粘贴走宿主原生 paste 事件，依赖焦点停在 xterm 隐藏 textarea 上（菜单用 pointerdown.prevent 保焦点）
  term.focus();
  const opened = ctx.contextMenu.openTextCommands(
    event,
    commands,
    createTerminalMenuActions({selectedText, term}),
  );
  if (opened) event.preventDefault();
}

watch(
  () => props.active,
  active => {
    if (!active) return;
    void nextTick(() => {
      syncSize();
      term?.focus();
    });
  },
);

watch(
  () => props.isDark,
  () => {
    void nextTick(() => {
      if (term) term.options.theme = resolveTerminalTheme();
    });
  },
);

/** 换 shell：断掉旧会话，用新的重连（设置页已砍，选择权就在这颗下拉里）。 */
watch(
  () => props.shell,
  () => {
    void reconnect();
  },
);

onBeforeUnmount(() => {
  offData?.();
  offExit?.();
  dataDisposable?.dispose();
  observer?.disconnect();
  if (resizeFrame) cancelAnimationFrame(resizeFrame);
  const id = sessionId;
  sessionId = '';
  if (id) void props.runtime.request('pty.kill', {sessionId: id}).catch(() => {});
  term?.dispose();
  term = null;
  fit = null;
  // 标签已经不在标签条上了：台账不摘掉的话，快捷键会切到一个不存在的 id
  releaseTerminal(props.tabId);
});

// 容器尺寸变化（面板拖动、窗口缩放、切标签回来）都要重新 fit，否则列数停在旧值
void nextTick(() => {
  if (!hostEl.value) return;
  observer = new ResizeObserver(() => scheduleSync());
  observer.observe(hostEl.value);
  void connect();
});
</script>

<template>
  <section :class="$style.pane">
    <header :class="$style.bar">
      <span :class="$style.dot" :data-state="state"></span>
      <LxSelect
        v-if="shellOptions.length > 0"
        :model-value="selectedShell"
        :options="shellOptions"
        variant="popup"
        size="sm"
        panel-width="content"
        :trigger-class="cssModule.shellTrigger"
        label="选择 shell"
        :disabled="state === 'starting'"
        data-testid="terminal-shell-select"
        @update:model-value="onShellChange"
      />
      <span v-else :class="$style.title">{{ shellLabel }}</span>
      <span :class="$style.spacer"></span>
      <button v-if="state === 'exited' || state === 'failed'" :class="$style.action" type="button" @click="reconnect">
        重新连接
      </button>
    </header>
    <div ref="hostEl" :class="$style.viewport" @contextmenu="onContextMenu"></div>
    <p v-if="message" :class="$style.notice">{{ message }}</p>
  </section>
</template>

<style module>
.pane {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: var(--lx-preview-surface, #0b0b0f);
  pointer-events: auto;
}

.bar {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border-bottom: 1px solid var(--lx-border-subtle, rgba(255, 255, 255, 0.08));
  font-size: 12px;
  color: var(--lx-text-secondary, #a1a1aa);
}

.dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  background: var(--lx-text-muted, #71717a);
}

.dot[data-state='running'] {
  background: var(--lx-success, #22c55e);
}

.dot[data-state='failed'],
.dot[data-state='exited'] {
  background: var(--lx-danger, #ef4444);
}

.title {
  font-weight: 600;
  color: var(--lx-text-primary, #e4e4e7);
}

/* 宿主 LxSelect 的触发器外观：只改壳子尺寸与配色，开合/键盘/aria 全归 LxSelect */
.shellTrigger {
  flex: 0 0 auto;
  min-width: 0;
  max-width: 200px;
  padding: 2px 6px;
  border: 1px solid var(--lx-border-subtle, rgba(255, 255, 255, 0.12));
  border-radius: 6px;
  background: var(--lx-surface-hover, rgba(255, 255, 255, 0.06));
  color: var(--lx-text-primary, #e4e4e7);
  font-size: 12px;
  font-weight: 600;
}

.spacer {
  flex: 1 1 auto;
}

.action {
  padding: 2px 8px;
  border: 1px solid var(--lx-border-subtle, rgba(255, 255, 255, 0.12));
  border-radius: 6px;
  background: var(--lx-surface-hover, rgba(255, 255, 255, 0.06));
  color: var(--lx-text-secondary, #a1a1aa);
  font-size: 11px;
  cursor: pointer;
}

.viewport {
  flex: 1 1 auto;
  min-height: 0;
  padding: 6px 8px;
  overflow: hidden;
}

.notice {
  flex: 0 0 auto;
  margin: 0;
  padding: 6px 10px;
  border-top: 1px solid var(--lx-border-subtle, rgba(255, 255, 255, 0.08));
  font-size: 11px;
  color: var(--lx-warning, #f59e0b);
}
</style>
