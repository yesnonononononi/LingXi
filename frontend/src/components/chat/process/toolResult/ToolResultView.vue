<script setup lang="ts">
/**
 * 工具结果区的桥接壳：解析载荷 → 取结果形态 → 交给对应渲染器。
 *
 * <p>「没结果」的四种状态（挂起待决断 / 执行中 / 只展示入参 / 暂无输出）集中在这里，
 * 形态渲染器只负责「有结果时怎么画」，不重复判状态。</p>
 *
 * <p>形态由 `resolveToolResultKind(toolName)` 决定，未登记一律落文本兜底 ——
 * 永不返回 undefined，与 `resolveRenderer` 同一条铁律。</p>
 */
import {computed} from 'vue';
import type {ToolCallTrace} from '../../../../types/chat';
import type {ToolRowMeta} from '../../../../utils/toolRowUi';
import {isToolInProgress} from '../../../../utils/toolRowUi';
import {resolveToolResultPayload, resolveDisplayTool} from '../../../../utils/toolResultPayload';
import {t} from '../../../../i18n';
import {
  canRenderWithoutResult,
  FLUSH_RESULT_KINDS,
  resolveToolResultKind,
  TOOL_RESULT_COMPONENTS,
  type ToolResultRenderContext,
} from './toolResultRenderers';

const props = defineProps<{
  tool: ToolCallTrace;
  meta?: ToolRowMeta | null;
  isDark: boolean;
  sessionId?: string | number;
}>();

/** 展示用轨迹：运行中的命令输出算结果文本（口径集中在 `resolveDisplayTool`）。 */
const effectiveTool = computed<ToolCallTrace>(() => resolveDisplayTool(props.tool));
const payload = computed(() => resolveToolResultPayload(effectiveTool.value));
const kind = computed(() => resolveToolResultKind(props.tool.toolName));
const renderer = computed(() => TOOL_RESULT_COMPONENTS[kind.value]);
/** 贴边形态（差异表）自己管内边距，其余形态由这层统一给四周留白。 */
const flush = computed(() => FLUSH_RESULT_KINDS.includes(kind.value));
/** 编辑类形态只吃入参，流式期间 result 未到也要画（沿用改造前行为）。 */
const hasRenderableResult = computed(() => !!effectiveTool.value.result || canRenderWithoutResult(kind.value));
const context = computed<ToolResultRenderContext>(() => ({
  tool: effectiveTool.value,
  payload: payload.value,
  meta: props.meta ?? null,
  isDark: props.isDark,
  sessionId: props.sessionId,
}));
const showArguments = computed(() => props.tool.shouldShowArgv === true && !!props.tool.query);
/** 通用文本形态（覆盖外部 ACP 工具）在执行中与完成后都并列展示入参与结果；内置命令/编辑已有专属顶栏与 diff 表。 */
const showInlineArguments = computed(() => showArguments.value && kind.value === 'text');
</script>

<template>
  <!-- 结果区外壳：卡片只画框，正文留白在这里给一次；贴边形态自己管。 -->
  <div :class="{ 'p-4': !flush, 'space-y-3': showInlineArguments }">
    <pre
      v-if="showInlineArguments"
      data-testid="tool-arguments"
      :class="['font-mono text-lx-fs-md leading-relaxed whitespace-pre overflow-auto max-h-48 p-2.5 rounded-lg bg-lx-surface-hover border border-lx-border-subtle scrollbar-thin select-text', props.isDark ? 'text-lx-tertiary' : 'text-lx-secondary']"
    >{{ props.tool.query }}</pre>
    <component :is="renderer" v-if="hasRenderableResult" v-bind="context" />
    <div v-else-if="props.tool.status === 'pending'" class="font-mono text-lx-fs-md text-lx-warning/90">
      <span>{{ t('chat.message.awaitingDecision') }}</span>
    </div>
    <div v-else-if="isToolInProgress(props.tool.status)" class="font-mono text-lx-fs-md text-lx-muted">{{ t('chat.message.toolInProgress') }}</div>
    <pre
      v-else-if="showArguments && !showInlineArguments"
      :class="['font-mono text-lx-fs-md leading-relaxed whitespace-pre overflow-x-auto scrollbar-thin select-text', props.isDark ? 'text-lx-muted' : 'text-lx-tertiary']"
    >{{ props.tool.query }}</pre>
    <div v-else class="text-xs text-lx-muted font-mono">
      {{ t('chat.message.noOutput') }}
    </div>
  </div>
</template>
