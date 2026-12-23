<script setup lang="ts">
import {FitAddon} from '@xterm/addon-fit';
import {Terminal, type IDisposable, type ILink} from '@xterm/xterm';
import {computed, nextTick, onBeforeUnmount, ref, useCssModule, watch} from 'vue';
import type {
  PluginRuntimeApi,
  PreviewPanelActions,
  RuntimeExitInfo,
  SpawnResult,
  TerminalShellInfo,
} from './contract';
import {SHELL_PREF_KEY, useHostContext} from './host';
import {t} from './i18n';
import LxSelect from './lxSelect';
import {readAutoCdWorkspace, resolveSpawnCwd} from './settings';
import {createTerminalMenuActions, resolveTerminalMenuCommands} from './terminalContextMenu';
import {findTerminalLinks, formatSelectionForChat, resolveWorkspaceFilePath} from './terminalLinks';
import {findBufferMatches, stepSearchIndex, type TerminalSearchMatch} from './terminalSearch';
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
  /** 当前激活工作区的本机目录；只在新建、重连或切换 shell 时读取，不驱动已打开终端跳转。 */
  readonly workspaceDir?: string;
  /** 当前会话 ID，供文件链接跳转定位工作区。 */
  readonly sessionId?: string | number | null;
  /** 宿主预览面板注入的协同动作（打开网页/文件、回填对话）。 */
  readonly actions?: PreviewPanelActions;
  readonly active: boolean;
  readonly isDark: boolean;
}>();

type PaneState = 'idle' | 'starting' | 'running' | 'exited' | 'failed';

const ctx = useHostContext();
const cssModule = useCssModule();
const hostEl = ref<HTMLDivElement | null>(null);
const searchInputEl = ref<HTMLInputElement | null>(null);
const state = ref<PaneState>('idle');
const message = ref('');
const shellLabel = ref('');
/** 头部下拉的候选项：`shells.list` 现查，没装的机器不该看到点了报错的选项。 */
const shells = ref<TerminalShellInfo[]>([]);
const selectedShell = ref(props.shell || ctx.storage.get<string>(SHELL_PREF_KEY, ''));

/** 终端内搜索栏状态。 */
const searchOpen = ref(false);
const searchQuery = ref('');
const searchMatches = ref<TerminalSearchMatch[]>([]);
const searchIndex = ref(-1);

const searchCountText = computed(() => {
  const total = searchMatches.value.length;
  if (!searchQuery.value) return '';
  if (total === 0) return '0/0';
  return `${searchIndex.value + 1}/${total}`;
});

/** 交给宿主 LxSelect 的选项：未安装的置灰而不是藏掉，用户才知道「本来有这个 shell」。 */
const shellOptions = computed(() =>
  shells.value.map(item => ({
    value: item.kind,
    label: item.available ? item.label : t('terminalPlugin.pane.notInstalled', {label: item.label}, `${item.label}（未安装）`),
    disabled: !item.available,
  })),
);

let term: Terminal | null = null;
let fit: FitAddon | null = null;
let sessionId = '';
let offData: (() => void) | undefined;
let offExit: (() => void) | undefined;
let dataDisposable: IDisposable | undefined;
let linkDisposable: IDisposable | undefined;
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

function focusMatch(index: number): void {
  if (!term) return;
  const match = searchMatches.value[index];
  if (!match) {
    term.clearSelection();
    return;
  }
  term.select(match.startCol, match.row, match.length);
  term.scrollToLine(Math.max(0, match.row - Math.floor(term.rows / 3)));
}

function runSearch(direction: 1 | -1 = 1, resetIndex = false): void {
  if (!term) return;
  const q = searchQuery.value;
  if (!q) {
    searchMatches.value = [];
    searchIndex.value = -1;
    term.clearSelection();
    return;
  }
  const matches = findBufferMatches(term.buffer.active, q);
  searchMatches.value = matches;
  if (matches.length === 0) {
    searchIndex.value = -1;
    term.clearSelection();
    return;
  }
  const next = resetIndex ? matches.length - 1 : stepSearchIndex(searchIndex.value, matches.length, direction);
  searchIndex.value = next;
  focusMatch(next);
}

function openSearch(): void {
  searchOpen.value = true;
  if (term) {
    const selected = term.getSelection().trim();
    if (selected && !selected.includes('\n') && selected.length <= 80) {
      searchQuery.value = selected;
    }
  }
  void nextTick(() => {
    searchInputEl.value?.focus();
    searchInputEl.value?.select();
    if (searchQuery.value) runSearch(1, true);
  });
}

function closeSearch(): void {
  searchOpen.value = false;
  searchMatches.value = [];
  searchIndex.value = -1;
  term?.focus();
}

function onSearchKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault();
    closeSearch();
    return;
  }
  if (event.key === 'Enter') {
    event.preventDefault();
    runSearch(event.shiftKey ? -1 : 1, false);
  }
}

function onPaneKeydown(event: KeyboardEvent): void {
  if ((event.ctrlKey || event.metaKey) && !event.shiftKey && !event.altKey && event.key.toLowerCase() === 'f') {
    event.preventDefault();
    openSearch();
  }
}

/** 读取当前选区；无选区时回退抓取当前可见屏的非空输出，便于一键带回对话排查。 */
function captureTextForChat(): string {
  if (!term) return '';
  const selected = term.getSelection();
  if (selected.trim()) return selected;
  const buffer = term.buffer.active;
  const lines: string[] = [];
  const start = buffer.viewportY;
  const end = Math.min(buffer.length, start + term.rows);
  for (let row = start; row < end; row += 1) {
    const line = buffer.getLine(row)?.translateToString(true) ?? '';
    lines.push(line);
  }
  return lines.join('\n').trim();
}

function sendOutputToChat(snapshot: string): void {
  if (!props.actions?.sendToChat) return;
  const formatted = formatSelectionForChat(snapshot);
  if (!formatted) return;
  props.actions.sendToChat({prompt: formatted, autoSend: false});
}

function registerLinks(instance: Terminal): void {
  linkDisposable?.dispose();
  linkDisposable = instance.registerLinkProvider({
    provideLinks(bufferLineNumber, callback) {
      const line = instance.buffer.active.getLine(bufferLineNumber - 1);
      const text = line?.translateToString(true) ?? '';
      const matches = findTerminalLinks(text);
      if (matches.length === 0) {
        callback(undefined);
        return;
      }
      const links: ILink[] = matches.map(match => ({
        range: {
          start: {x: match.startCol + 1, y: bufferLineNumber},
          end: {x: match.endCol, y: bufferLineNumber},
        },
        text: match.text,
        decorations: {pointerCursor: true, underline: true},
        activate() {
          if (match.kind === 'url') {
            props.actions?.openTab({type: 'url', tabId: '', url: match.url});
            return;
          }
          const resolvedPath = resolveWorkspaceFilePath(match.path, props.workspaceDir);
          if (!resolvedPath) return;
          props.actions?.openFile?.({
            path: resolvedPath,
            ...(match.line != null ? {line: match.line} : {}),
            sessionId: props.sessionId ?? null,
          });
        },
      }));
      callback(links);
    },
  });
}

function createTerminal(): Terminal {
  const instance = new Terminal(resolveTerminalOptions());
  fit = new FitAddon();
  instance.loadAddon(fit);
  instance.open(hostEl.value as HTMLDivElement);
  instance.attachCustomKeyEventHandler(event => {
    if (
      event.type === 'keydown' &&
      (event.ctrlKey || event.metaKey) &&
      !event.shiftKey &&
      !event.altKey &&
      event.key.toLowerCase() === 'f'
    ) {
      event.preventDefault();
      openSearch();
      return false;
    }
    return true;
  });
  registerLinks(instance);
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
        ? t('terminalPlugin.pane.processExitedWithDetail', {code: info.code, detail: info.stderrTail[info.stderrTail.length - 1]}, `终端进程退出（code=${info.code}）：${info.stderrTail[info.stderrTail.length - 1]}`)
        : t('terminalPlugin.pane.processExited', {code: info.code}, `终端进程退出（code=${info.code}）`);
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
    const cwd = resolveSpawnCwd(props.workspaceDir, readAutoCdWorkspace(ctx.storage));
    const result = await props.runtime.request<SpawnResult>('pty.spawn', {
      shell: selectedShell.value,
      cols: term.cols,
      rows: term.rows,
      ...(cwd ? {cwd} : {}),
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
  const analyzeSnapshot = props.actions?.sendToChat ? captureTextForChat() : '';
  const commands = resolveTerminalMenuCommands({
    hasSelection: selectedText.length > 0,
    canWrite: state.value === 'running' && sessionId !== '',
    canAnalyze: Boolean(props.actions?.sendToChat && analyzeSnapshot),
  });
  if (commands.length === 0) return;
  // 粘贴走宿主原生 paste 事件，依赖焦点停在 xterm 隐藏 textarea 上（菜单用 pointerdown.prevent 保焦点）
  term.focus();
  const opened = ctx.contextMenu.openTextCommands(
    event,
    commands,
    createTerminalMenuActions({
      selectedText,
      term,
      onAnalyze: analyzeSnapshot ? () => sendOutputToChat(analyzeSnapshot) : undefined,
    }),
  );
  if (opened) event.preventDefault();
}

watch(
  () => props.active,
  active => {
    if (!active) return;
    void nextTick(() => {
      syncSize();
      if (searchOpen.value) searchInputEl.value?.focus();
      else term?.focus();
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

watch(searchQuery, () => {
  if (!searchOpen.value) return;
  runSearch(1, true);
});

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
  linkDisposable?.dispose();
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
  <section :class="$style.pane" @keydown="onPaneKeydown">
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
        :label="t('terminalPlugin.pane.selectShell', undefined, '选择 shell')"
        :disabled="state === 'starting'"
        data-testid="terminal-shell-select"
        @update:model-value="onShellChange"
      />
      <span v-else :class="$style.title">{{ shellLabel || t('terminalPlugin.tabTitle', undefined, '终端') }}</span>
      <span :class="$style.spacer"></span>
      <button
        :class="[$style.action, searchOpen ? $style.actionActive : '']"
        type="button"
        :title="t('terminalPlugin.pane.searchToggleTitle', undefined, '搜索终端输出 (Ctrl+F)')"
        data-testid="terminal-search-toggle"
        @click="searchOpen ? closeSearch() : openSearch()"
      >
        {{ t('terminalPlugin.pane.search', undefined, '搜索') }}
      </button>
      <button v-if="state === 'exited' || state === 'failed'" :class="$style.action" type="button" @click="reconnect">
        {{ t('terminalPlugin.pane.reconnect', undefined, '重新连接') }}
      </button>
    </header>

    <div :class="$style.stage">
      <div ref="hostEl" :class="$style.viewport" @contextmenu="onContextMenu"></div>
      <div v-if="searchOpen" :class="$style.searchBar" data-testid="terminal-search-bar">
        <input
          ref="searchInputEl"
          v-model="searchQuery"
          type="text"
          :class="$style.searchInput"
          :placeholder="t('terminalPlugin.pane.searchPlaceholder', undefined, '搜索输出...')"
          @keydown="onSearchKeydown"
        />
        <span v-if="searchCountText" :class="$style.searchCount">{{ searchCountText }}</span>
        <button type="button" :class="$style.searchBtn" :title="t('terminalPlugin.pane.searchPrevTitle', undefined, '上一处 (Shift+Enter)')" @click="runSearch(-1, false)">↑</button>
        <button type="button" :class="$style.searchBtn" :title="t('terminalPlugin.pane.searchNextTitle', undefined, '下一处 (Enter)')" @click="runSearch(1, false)">↓</button>
        <button type="button" :class="$style.searchBtn" :title="t('terminalPlugin.pane.searchCloseTitle', undefined, '关闭 (Esc)')" @click="closeSearch">×</button>
      </div>
    </div>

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
  transition: color 120ms ease, border-color 120ms ease, background-color 120ms ease;
}

.action:hover,
.actionActive {
  color: var(--lx-text-primary, #e4e4e7);
  border-color: var(--lx-border-strong, rgba(255, 255, 255, 0.24));
}

.stage {
  position: relative;
  flex: 1 1 auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
  padding: 6px 8px;
}

/* padding 必须落在外层 .stage，不能写在 hostEl (.viewport) 上：
 * FitAddon 读 parentElement 的 border-box 宽高且只扣 .xterm 自身 padding，
 * hostEl 带 padding 会让 .xterm-screen 宽出 16px、盖住 .xterm-viewport 右侧滚动条并裁切末行。 */
.viewport {
  flex: 1 1 auto;
  min-height: 0;
  min-width: 0;
  overflow: hidden;
}

.viewport > div {
  height: 100%;
}

.searchBar {
  position: absolute;
  top: 8px;
  right: 12px;
  z-index: 10;
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 4px 6px;
  border: 1px solid var(--lx-border-subtle, rgba(255, 255, 255, 0.16));
  border-radius: 8px;
  background: var(--lx-preview-surface, #141419);
  box-shadow: 0 8px 20px rgba(0, 0, 0, 0.28);
}

.searchInput {
  width: 156px;
  padding: 2px 6px;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--lx-text-primary, #e4e4e7);
  font-size: 12px;
}

.searchCount {
  min-width: 28px;
  text-align: right;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  color: var(--lx-text-muted, #71717a);
}

.searchBtn {
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  padding: 0;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: var(--lx-text-secondary, #a1a1aa);
  font-size: 12px;
  cursor: pointer;
}

.searchBtn:hover {
  background: var(--lx-surface-hover, rgba(255, 255, 255, 0.1));
  color: var(--lx-text-primary, #e4e4e7);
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
