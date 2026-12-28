<script setup lang="ts">
import {computed, nextTick, onMounted, onUnmounted, ref, watch} from 'vue';
import {FitAddon} from '@xterm/addon-fit';
import {Terminal} from '@xterm/xterm';
import '@xterm/xterm/css/xterm.css';
import type {BackgroundTasksState} from '../../views/chat/useBackgroundTasks';
import {type BackgroundTask, formatCompletedTaskDuration, isTaskActive} from '../../types/backgroundTask';
import {t} from '../../i18n';
import LxSkeleton from '../common/LxSkeleton.vue';
import {resolveTaskOutputOptions, resolveTaskOutputTheme} from './backgroundTaskOutputTheme';
import './backgroundTaskOutput.css';

/**
 * 一条后台任务的命令与输出。
 *
 * <p>它是右侧预览面板的内容，也可被窄容器（子会话侧栏）内嵌复用：空间归容器所有，组件只负责
 * 「命令摘要 + 状态 + 输出正文」三块，样式全部走 `.task-output-view` 命名空间。</p>
 *
 * <p>输出正文直接交给只读 xterm.js 实例原生解析 ANSI 转义序列（16 色 / 256 色 / 真彩色、
 * 粗体、下划线、回车覆写进度条等）。xterm 实例故意不进响应式，避免长流式输出时被 Vue Proxy
 * 逐字节拦截；只按 {@code renderedLength} 增量 {@code write()}。</p>
 */
const props = defineProps<{ feed: BackgroundTasksState; taskId: string; embedded?: boolean; closable?: boolean }>();
const emit = defineEmits<{ close: [] }>();

const task = computed<BackgroundTask | undefined>(() => {
  const listed = props.feed.tasks.value.find(item => item.id === props.taskId);
  if (listed) return listed;
  const loaded = props.feed.detail.value;
  return loaded?.id === props.taskId ? loaded : undefined;
});
const detail = computed(() => props.feed.detail.value?.id === props.taskId ? props.feed.detail.value : undefined);
// 输出按任务 ID 从自己的桶里取：别的面板去看别的任务不会让这里变空，也不会把这里的输出清掉。
const output = computed(() => props.feed.taskOutput(props.taskId));
const running = computed(() => !!task.value && isTaskActive(task.value));
const title = computed(() => task.value?.intention?.trim() || task.value?.command || t('chat.backgroundTasks.title'));
const completedDuration = computed(() => (task.value ? formatCompletedTaskDuration(task.value) : null));
const showSkeleton = computed(() => !detail.value && props.feed.reading.value);

const terminalHostRef = ref<HTMLDivElement | null>(null);

let term: Terminal | null = null;
let fit: FitAddon | null = null;
let resizeObserver: ResizeObserver | null = null;
let themeObserver: MutationObserver | null = null;
let resizeFrame = 0;
let renderedTaskId = '';
let renderedLength = 0;
let renderedTail = '';

function syncSize(): void {
  if (!term || !fit || !terminalHostRef.value) return;
  if (terminalHostRef.value.clientWidth === 0 || terminalHostRef.value.clientHeight === 0) return;
  try {
    fit.fit();
  } catch {
    return;
  }
}

function scheduleSync(): void {
  if (resizeFrame) cancelAnimationFrame(resizeFrame);
  resizeFrame = requestAnimationFrame(() => {
    resizeFrame = 0;
    syncSize();
  });
}

function syncTheme(): void {
  if (!term) return;
  term.options.theme = resolveTaskOutputTheme();
}

function resetRenderedState(): void {
  renderedLength = 0;
  renderedTail = '';
}

function writeOutput(nextOutput: string, forceReset = false): void {
  if (!term) return;
  const tailLen = Math.min(renderedLength, 64);
  const canAppend =
    !forceReset &&
    renderedTaskId === props.taskId &&
    nextOutput.length >= renderedLength &&
    (tailLen === 0 || nextOutput.slice(renderedLength - tailLen, renderedLength) === renderedTail);

  if (!canAppend) {
    term.reset();
    resetRenderedState();
    renderedTaskId = props.taskId;
    if (nextOutput.length > 0) {
      term.write(nextOutput);
      renderedLength = nextOutput.length;
      renderedTail = nextOutput.slice(Math.max(0, nextOutput.length - 64));
      term.scrollToBottom();
    }
    return;
  }

  if (nextOutput.length === renderedLength) return;
  const chunk = nextOutput.slice(renderedLength);
  term.write(chunk);
  renderedLength = nextOutput.length;
  renderedTail = nextOutput.slice(Math.max(0, nextOutput.length - 64));
}

function mountTerminal(): void {
  const host = terminalHostRef.value;
  if (!host || term) return;
  const instance = new Terminal(resolveTaskOutputOptions());
  const fitAddon = new FitAddon();
  instance.loadAddon(fitAddon);
  instance.open(host);
  term = instance;
  fit = fitAddon;
  syncSize();
  writeOutput(output.value, true);

  resizeObserver = new ResizeObserver(() => scheduleSync());
  resizeObserver.observe(host);

  themeObserver = new MutationObserver(() => syncTheme());
  themeObserver.observe(document.documentElement, {
    attributes: true,
    attributeFilter: ['class', 'data-theme', 'style'],
  });
}

function disposeTerminal(): void {
  if (resizeFrame) {
    cancelAnimationFrame(resizeFrame);
    resizeFrame = 0;
  }
  resizeObserver?.disconnect();
  resizeObserver = null;
  themeObserver?.disconnect();
  themeObserver = null;
  term?.dispose();
  term = null;
  fit = null;
  resetRenderedState();
  renderedTaskId = '';
}

const { read, closeOutput } = props.feed;

onMounted(() => {
  void read(props.taskId);
  void nextTick(mountTerminal);
});

onUnmounted(() => {
  disposeTerminal();
  closeOutput(props.taskId);
});

watch(terminalHostRef, host => {
  if (host) {
    mountTerminal();
  } else {
    disposeTerminal();
  }
});

watch(() => props.taskId, id => {
  renderedTaskId = '';
  resetRenderedState();
  void read(id);
  void nextTick(() => writeOutput(output.value, true));
});

watch(output, next => {
  writeOutput(next);
});
</script>

<template>
  <section class="task-output-view" :class="{ embedded }" data-testid="background-task-output" data-slot="background-tasks-output">
    <header class="task-output-head">
      <div class="task-output-id">
        <span class="task-output-name" :title="task?.command">{{ title }}</span>
        <span v-if="task" class="task-output-status" :data-status="task.status">
          {{ t(`chat.backgroundTasks.status.${task.status}`) }}
        </span>
        <span v-if="completedDuration" class="task-output-meta" data-testid="background-task-output-duration">{{ completedDuration }}</span>
        <span v-if="detail?.exitCode != null" class="task-output-meta">
          {{ t('chat.backgroundTasks.exitCode', { code: detail.exitCode }) }}
        </span>
      </div>
      <div class="task-output-actions">
        <button v-if="running" type="button" class="task-output-button" data-testid="background-task-output-stop"
          :disabled="!!feed.stoppingId.value" @click="feed.stop(props.taskId)">
          {{ feed.stoppingId.value === props.taskId ? t('chat.backgroundTasks.stopping') : t('chat.backgroundTasks.stop') }}
        </button>
        <button type="button" class="task-output-button" :disabled="feed.reading.value"
          :aria-label="t('common.refresh')" @click="read(props.taskId)">↻</button>
        <button v-if="closable" type="button" class="task-output-button" data-testid="background-task-output-close"
          :aria-label="t('common.close')" @click="emit('close')">×</button>
      </div>
    </header>
    <p class="task-output-command" data-slot="background-tasks-command">{{ task?.command }}</p>
    <p v-if="feed.detailError.value" role="alert" class="task-output-error">{{ feed.detailError.value }}</p>
    <LxSkeleton v-else-if="showSkeleton" variant="code" :rows="5" :label="t('common.loading')" class="px-3 py-2" />
    <div v-else class="task-output-body" data-testid="background-task-output-body" :data-empty="output.length === 0">
      <div ref="terminalHostRef" class="task-output-terminal" />
      <p v-if="output.length === 0" class="task-output-empty">{{ t('chat.backgroundTasks.noOutput') }}</p>
    </div>
    <p v-if="detail?.truncated" class="task-output-note">{{ t('chat.backgroundTasks.truncated') }}</p>
  </section>
</template>
