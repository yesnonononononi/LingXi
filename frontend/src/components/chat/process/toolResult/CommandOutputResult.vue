<script setup lang="ts">
/**
 * 终端命令结果渲染器。
 *
 * <p>命令回执此前只有一段混排文本：输出、`Exiting code :N`、截断提示全糊在一起，
 * 退出码只能靠尾部字符串猜，截断后连那行都没了。后端补了
 * `_meta.commandOutput{exitCode, truncated}` 之后，这里把三件事分开显示：</p>
 *
 * <ol>
 *   <li>正文只剩 stdout（尾部 `Exiting code :N` 剥掉，退出码有独立徽标）；</li>
 *   <li>退出码按零/非零着色；<b>缺省不显示</b>——null 表示「没有这个信息」，绝不渲染成 0；</li>
 *   <li>截断单独提示，不让用户以为命令真的只输出了这么点。</li>
 * </ol>
 *
 * <p>后台分支（`{taskId, message}`）没有 stdout 也没有退出码，走另一条展示。</p>
 */
import {computed} from 'vue';
import type {ToolResultRenderContext} from './toolResultRenderers';
import {t} from '../../../../i18n';
import {useStreamStickyScroll} from '../../../../composables/useStreamStickyScroll';
import {stripExitCodeSuffix} from '../../../../utils/toolResultPayload';
import {isToolInProgress} from '../../../../utils/toolRowUi';

const props = defineProps<ToolResultRenderContext>();

const STDOUT_BOX_ID = 'stdout';

/** 后台命令回执：`{taskId, message}`。没有退出码，也没有输出正文。 */
const background = computed<{taskId: string; message?: string} | null>(() => {
  const json = props.payload.json;
  if (!json || typeof json.taskId !== 'string') return null;
  return {
    taskId: json.taskId,
    message: typeof json.message === 'string' ? json.message : undefined,
  };
});

/** 正文：剥掉尾部 `Exiting code :N`（结构化退出码已有独立徽标，正文里再来一遍是噪音）。 */
const stdout = computed(() => stripExitCodeSuffix(props.payload.text));

/** 退出码：只有真的拿到数值才显示；`0` 是有效值。 */
const exitCode = computed(() => (typeof props.tool.exitCode === 'number' ? props.tool.exitCode : null));

/** 截断：以权威字段为准，历史数据回退到正文里的框架标记。 */
const truncated = computed(() => props.tool.outputTruncated === true || props.payload.truncated);

/**
 * 流式输出贴底跟随：运行中的命令从底部开始并跟随增量，用户上滑接管后停止抢位置；
 * 已完成的命令展开时停在顶部供从头阅读。
 */
const streamScroll = useStreamStickyScroll({
  streamSignature: () => stdout.value,
  boxIds: () => [STDOUT_BOX_ID],
  shouldStickOnMount: () => isToolInProgress(props.tool.status),
});
</script>

<template>
  <div v-if="background" class="font-mono text-lx-fs-md leading-relaxed select-text">
    <div :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'">
      {{ t('chat.message.commandBackground', {taskId: background.taskId}) }}
    </div>
    <div v-if="background.message" class="mt-1 whitespace-pre-wrap text-lx-muted">{{ background.message }}</div>
  </div>
  <div v-else>
    <div
      v-if="exitCode !== null || truncated"
      class="mb-1.5 flex flex-wrap items-center gap-x-3 gap-y-1 font-mono text-lx-fs-md select-none"
    >
      <span v-if="exitCode !== null" :class="exitCode === 0 ? 'text-lx-success' : 'text-lx-danger'">
        {{ t('chat.message.commandExitCode', {code: exitCode}) }}
      </span>
      <span v-if="truncated" class="text-lx-warning">{{ t('chat.message.commandTruncated') }}</span>
    </div>
    <pre
      v-if="stdout.trim()"
      :ref="(el) => streamScroll.setBoxRef(STDOUT_BOX_ID, el)"
      :class="['font-mono text-lx-fs-md leading-relaxed whitespace-pre overflow-auto max-h-[380px] scrollbar-thin select-text', props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft']"
      @scroll="streamScroll.handleScroll(STDOUT_BOX_ID, $event)"
    >{{ stdout }}</pre>
    <div v-else-if="exitCode === null" class="text-xs text-lx-muted font-mono">{{ t('chat.message.noOutput') }}</div>
  </div>
</template>
