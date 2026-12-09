<script setup lang="ts">
import {computed, nextTick, onMounted, onUnmounted, ref, watch} from 'vue';
import type {BackgroundTasksState} from '../../views/chat/useBackgroundTasks';
import {type BackgroundTask, formatCompletedTaskDuration, isTaskActive} from '../../types/backgroundTask';
import {t} from '../../i18n';
import LxSkeleton from '../common/LxSkeleton.vue';
import './backgroundTaskOutput.css';

/**
 * 一条后台任务的命令与输出。
 *
 * <p>它是右侧预览面板的内容，也可被窄容器（子会话侧栏）内嵌复用：空间归容器所有，组件只负责
 * 「命令摘要 + 状态 + 输出正文」三块，样式全部走 `.task-output-view` 命名空间。</p>
 *
 * <p>输出取 {@code feed.taskOutput(taskId)}（按任务分桶）：快照打底、增量续写，运行中自动跟随到底部；
 * 用户手动向上滚开之后就不再抢滚动位置。多个面板可以同时看不同任务，各自一份输出互不干扰。</p>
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

const outputRef = ref<HTMLElement | null>(null);
const pinned = ref(true);

/** 只有用户本来就停在底部时才跟随；否则他正在翻日志，别把他拽回去。 */
function followTail(): void {
  if (!pinned.value) return;
  const element = outputRef.value;
  if (element) element.scrollTop = element.scrollHeight;
}
function onScroll(): void {
  const element = outputRef.value;
  if (!element) return;
  pinned.value = element.scrollHeight - element.scrollTop - element.clientHeight <= 8;
}

const { read, closeOutput } = props.feed;
onMounted(() => { void read(props.taskId); });
onUnmounted(() => closeOutput(props.taskId));
watch(() => props.taskId, id => { pinned.value = true; void read(id); });
watch(output, () => { void nextTick(followTail); });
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
    <LxSkeleton v-else-if="!detail && feed.reading.value" variant="code" :rows="5" :label="t('common.loading')" class="px-3 py-2" />
    <pre v-else ref="outputRef" class="task-output-body" data-testid="background-task-output-body"
      :data-empty="output.length === 0" @scroll="onScroll">{{ output || t('chat.backgroundTasks.noOutput') }}</pre>
    <p v-if="detail?.truncated" class="task-output-note">{{ t('chat.backgroundTasks.truncated') }}</p>
  </section>
</template>
