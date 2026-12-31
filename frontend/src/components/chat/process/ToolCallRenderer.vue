<script setup lang="ts">
/**
 * 普通工具行 renderer：头部操作条（类型图标 / 目标 / 行范围 / diff 统计）+ 展开详情卡片。
 *
 * <p>根元素与 class 与原 `ProcessDetails.vue` 的 tool 分支逐字一致；
 * 头部按钮的「箭头列恒定占位」由 `tests/toolRowIconAlignment.test.cjs` 锁定。</p>
 *
 * <p>纯逻辑（meta / diff / 状态灯 / 可展开判定 / diff 文本块）全部来自 `utils/toolRowUi.ts`，
 * 这里只做「绑定 + 本地折叠状态」。</p>
 *
 * <p>详情卡片的头部把「复制」收成一枚 ⋯ 菜单：命令与输出是两样东西，只留一个「复制」
 * 时用户永远不知道剪贴板里拿到的是哪一个。</p>
 */
import {computed, inject, ref} from 'vue';
import type {ImageProcessItem} from '../../../utils/readImageTools';
import type {ChatMessage} from '../../../types/chat';
import {
  isFileMutationTool,
  isReadFileTool
} from '../../../utils/toolMeta';
import {resolveToolRenderName} from '../../../utils/toolDisplayNames';
import {
  canExpandToolRow,
  cleanDisplayPath,
  formatExternalToolPayload,
  isToolInProgress,
  resolveToolRowDiff,
  resolveToolRowMeta,
  toolRowHeaderClass,
} from '../../../utils/toolRowUi';
import {useCopyFeedback} from '../../../composables/useCopyFeedback';
import {toast} from '../../../composables/useToast';
import {resolveDisplayTool, stripExitCodeSuffix} from '../../../utils/toolResultPayload';
import {FILE_PREVIEW_KEY} from '../../../types/filePreview';
import {PROCESS_SEGMENT_SCROLL_KEY} from '../../../types/processScroll';
import {t} from '../../../i18n';
import ActionMenu from '../../common/ActionMenu.vue';
import type {ActionMenuItem} from '../../common/actionMenu';
import CollapseTransition from '../../common/CollapseTransition.vue';
import LxMarqueeText from '../../common/LxMarqueeText.vue';
import McpServerHint from './McpServerHint.vue';
import ToolStatusTag from './ToolStatusTag.vue';
import ToolDiffLabel from './ToolDiffLabel.vue';
import ToolRowIcon from './ToolRowIcon.vue';
import ToolResultView from './toolResult/ToolResultView.vue';

const props = defineProps<{
  item: ImageProcessItem;
  isDark: boolean;
  /** 文件预览要用的会话 id（`openFilePreview({ sessionId, path })` 的入参）。 */
  sessionId?: string | number;
  /** `getToolDiffStat` 唯一用到的消息字段（权威编辑记录）。 */
  fileEdits?: ChatMessage['fileEdits'];
  /** 轮次是否仍在运行（保留供扩展槽位使用）。 */
  isRunningTurn?: boolean;
  /** 领取本行的一次入场动画：同一行 id 只有首次挂载能领到（由 ProcessDetails 按 id 托管）。 */
  claimEntrance?: () => boolean;
  /** 虚拟列表托管的展开态（未传时回落组件本地 ref，独立使用与单测零侵入）。 */
  expanded?: boolean;
  /** 虚拟列表托管的展开切换回调。 */
  onToggleExpanded?: (next: boolean) => void;
}>();

const tool = computed(() => props.item.tool);
/** 入场动画只在首次挂载领一次；播完即摘掉 data-tool-live，不留常驻 will-change。 */
const isLiveMount = ref(props.claimEntrance?.() === true);
const isExternal = computed(() => tool.value?.isExternal === true);
const displayToolName = computed(() => (
  !tool.value ? '' : (isExternal.value ? tool.value.toolName : resolveToolRenderName(tool.value.toolName))
));
const meta = computed(() => (tool.value ? resolveToolRowMeta(tool.value) : null));
const diff = computed(() => (tool.value ? resolveToolRowDiff(tool.value, props.fileEdits) : null));
const expandable = computed(() => !!tool.value && canExpandToolRow(tool.value.toolName, tool.value.status, tool.value.isExternal));
const externalQuery = computed(() => (isExternal.value ? formatExternalToolPayload(tool.value?.query) : ''));
const externalResult = computed(() => (
  isExternal.value && tool.value ? formatExternalToolPayload(resolveDisplayTool(tool.value).result) : ''
));

/** 工具行的折叠状态：受控时由 ProcessDetails 按 item.id 托管（防虚拟滚动卸载丢失），否则本地 ref。 */
const localExpanded = ref(false);
const expanded = computed(() => (props.expanded !== undefined ? props.expanded : localExpanded.value));
/** 上层过程框的「用户接管」通道；独立挂载（组件单测）时不存在。 */
const segmentScroll = inject(PROCESS_SEGMENT_SCROLL_KEY, null);
const toggle = (): void => {
  if (!expandable.value) return;
  // 展开/收起是用户手势：先暂停过程框自动贴底，否则内容变高的那一帧就把刚展开的卡片顶出视野。
  segmentScroll?.pauseAutoFollow();
  const next = !expanded.value;
  if (props.onToggleExpanded) {
    props.onToggleExpanded(next);
  } else {
    localExpanded.value = next;
  }
};

const openFilePreview = inject(FILE_PREVIEW_KEY);
const canPreviewFile = computed(() => !!openFilePreview && !!tool.value && !isExternal.value
  && (isReadFileTool(tool.value.toolName) || isFileMutationTool(tool.value.toolName)));

const previewTarget = (): void => {
  if (!tool.value || !canPreviewFile.value) return;
  const {executionId, recordId} = tool.value;
  // 只有文件写入工具且两个标识齐全时才带差异上下文；读文件保持「只看文件」的原行为。
  const edit = isFileMutationTool(tool.value.toolName) && executionId && recordId
    ? {executionId, recordId}
    : undefined;
  openFilePreview?.({
    sessionId: props.sessionId,
    path: meta.value?.target ?? '',
    edit,
  });
};

/** 命令工具才有命令行可复制；其余工具的参数不是命令行。 */
const commandText = computed(() => meta.value?.command ?? '');

/**
 * 输出文本：与结果区共用同一条「运行中先看 liveOutput」口径，
 * 否则执行中的命令会出现「界面上有输出、复制出来是空的」。
 * 尾部 `Exiting code :N` 剥掉 —— 退出码在卡片里有独立徽标，剪贴板里不用再来一遍。
 */
const outputText = computed(() => (tool.value ? stripExitCodeSuffix(resolveDisplayTool(tool.value).result ?? '') : ''));

const { copy } = useCopyFeedback();

/** 复制并给一条轻提示：菜单选完即关闭，把「已复制」写在菜单项里用户看不到。 */
const copyText = async (text: string): Promise<void> => {
  if (await copy(text)) toast(t('common.copied'));
};

const menuItems = computed<ActionMenuItem[]>(() => {
  const items: ActionMenuItem[] = [];
  if (commandText.value) {
    items.push({key: 'command', label: t('chat.message.copyCommand'), onSelect: () => copyText(commandText.value)});
  }
  const empty = !outputText.value.trim();
  items.push({
    key: 'output',
    label: t('chat.message.copyOutput'),
    disabled: empty,
    hint: empty ? t('chat.message.noOutput') : undefined,
    onSelect: () => copyText(outputText.value),
  });
  return items;
});
</script>

<template>
  <!-- 4. 普通 Agent 工具调用展示 -->
  <div
    v-if="tool"
    data-slot="process-tool"
    class="w-full"
    :data-tool-live="isLiveMount ? 'true' : undefined"
    @animationend.self="isLiveMount = false"
  >
    <!-- 普通工具调用 -->
    <div class="w-full">
      <!-- 头部操作条 (始终显示，带旋转指示箭头和类型图标) -->
      <div
        @click="toggle"
        class="flex items-center gap-1.5 text-lx-fs-lg py-0.5 transition group select-none w-full max-w-full min-w-0 text-left"
        :class="toolRowHeaderClass(tool, isDark)"
        :title="cleanDisplayPath(meta?.description) || displayToolName"
      >
        <!-- 箭头列恒定占位：读文件没有详情不渲染箭头，缺了这格图标会左移一格，与可展开行的图标列对不齐 -->
        <button v-if="expandable" type="button" class="shrink-0 cursor-pointer" :aria-expanded="expanded" :aria-label="t('chat.message.viewToolDetail', { category: displayToolName })" @click.stop="toggle">
        <svg
          :class="['w-3.5 h-3.5 transition-transform duration-200 shrink-0', expanded ? 'rotate-90' : '', isDark ? 'text-lx-primary' : 'text-lx-muted']"
          fill="none"
          stroke="currentColor"
          viewBox="0 0 24 24"
        >
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 5l7 7-7 7" />
        </svg>
        </button>
        <span v-else class="w-3.5 h-3.5 shrink-0" aria-hidden="true"></span>
        <ToolRowIcon :tool-name="isExternal ? undefined : tool.toolName" :category="isExternal ? undefined : meta?.category" :loading="tool.status === 'calling'" :is-dark="isDark" />
        <!-- 有目标路径/对象时（如读取/写入）：分类名 + 目标（文件类只显文件名，全路径进 tooltip） -->
        <template v-if="meta?.targetText">
          <span class="font-normal shrink-0" :class="isDark ? 'text-lx-primary font-medium' : 'text-lx-secondary'">{{ displayToolName }}</span>
          <button
            type="button"
            :disabled="!canPreviewFile"
            :title="meta?.targetTitle || undefined"
            @click.stop="previewTarget()"
            class="border-b border-dotted font-mono text-lx-fs-lg pb-px transition-colors truncate min-w-0"
            :class="isDark ? 'border-lx-border-subtle text-lx-secondary' : 'border-lx-border text-lx-secondary'"
          >
            {{ meta?.targetText }}
          </button>
          <span
            v-if="meta?.lineRange"
            class="font-mono text-lx-fs-md shrink-0 select-none"
            :class="isDark ? 'text-lx-faint' : 'text-lx-faint'"
          >
            {{ meta?.lineRange }}
          </span>
        </template>

        <!-- 无目标路径时（如执行命令 / 外部 ACP 工具）：描述文本与工具名二选一 -->
        <template v-else>
          <button
            type="button"
            :disabled="!expandable"
            :aria-expanded="expanded"
            @click.stop="toggle"
            class="transition-colors truncate min-w-0 font-medium"
            :class="isDark ? 'text-lx-fs-lg text-lx-primary-soft' : 'text-lx-fs-lg text-lx-secondary'"
          >
            {{ cleanDisplayPath(meta?.description) || displayToolName }}
          </button>
          <McpServerHint
            v-if="!isExternal"
            :tool-name="tool.toolName"
            class="text-lx-muted hover:text-lx-tertiary dark:text-lx-faint dark:hover:text-lx-tertiary transition-colors"
          />
        </template>

        <!-- edit_file 差异行指示（完全还原图片风格：绿+N 红-M） -->
        <ToolDiffLabel :stat="diff" />
      </div>

      <!-- 展开的工具详情：外部 ACP 工具去卡片壳轻量展示原始入参/结果，内置工具保留完整卡片 -->
      <CollapseTransition>
        <div v-if="expandable && expanded">
          <div :class="isExternal ? 'h-1' : 'h-1.5'" aria-hidden="true" />
          <div
            v-if="isExternal"
            data-slot="process-external-tool-detail"
            class="ml-5 pl-3 border-l border-lx-border-subtle space-y-2 py-0.5"
          >
            <pre
              v-if="externalQuery"
              data-testid="external-tool-arguments"
              :class="['font-mono text-lx-fs-sm leading-relaxed whitespace-pre-wrap break-all overflow-y-auto max-h-48 px-2.5 py-2 rounded-lg bg-lx-surface-hover/70 scrollbar-thin select-text', isDark ? 'text-lx-tertiary' : 'text-lx-secondary']"
            >{{ externalQuery }}</pre>
            <pre
              v-if="externalResult"
              data-testid="external-tool-result"
              :class="['font-mono text-lx-fs-sm leading-relaxed whitespace-pre-wrap break-all overflow-y-auto max-h-64 px-2.5 py-2 rounded-lg bg-lx-surface-hover/40 scrollbar-thin select-text', isDark ? 'text-lx-primary-soft' : 'text-lx-primary']"
            >{{ externalResult }}</pre>
            <div v-else-if="tool.status === 'pending'" class="font-mono text-lx-fs-sm text-lx-warning/90">
              {{ t('chat.message.awaitingDecision') }}
            </div>
            <div v-else-if="isToolInProgress(tool.status)" class="font-mono text-lx-fs-sm text-lx-muted">
              {{ t('chat.message.toolInProgress') }}
            </div>
            <div v-else-if="!externalQuery" class="font-mono text-xs text-lx-muted">
              {{ t('chat.message.noOutput') }}
            </div>
          </div>
          <div
            v-else
            data-slot="process-tool-detail"
            class="w-full rounded-2xl border overflow-hidden border-lx-border-subtle bg-lx-surface shadow-xs transition-colors"
          >
            <div class="px-4 py-2.5 flex items-center justify-between gap-3 text-lx-fs-md border-b border-lx-border-faint">
              <div class="flex items-center gap-2.5 min-w-0 flex-1 overflow-hidden">
                <ToolStatusTag :status="tool.status" />
                <span class="text-lx-faint font-mono text-lx-fs-md flex-shrink-0 select-none">
                  {{ tool.workDir }}
                </span>
                <!-- 命令行常常长到一行放不下：hover 时跑马灯滚完，静止态仍是「…」截断 -->
                <LxMarqueeText
                  :text="cleanDisplayPath(meta?.detail)"
                  class="font-mono text-lx-fs-md text-lx-primary-soft dark:text-lx-secondary select-text"
                />
                <!-- 卡片栏中的 diff 状态指示 -->
                <ToolDiffLabel :stat="diff" />
              </div>
              <!-- 垂直三点：这一行只有「复制命令 / 复制输出」两件事，摆两个文字按钮太吵 -->
              <ActionMenu :items="menuItems" :label="t('chat.message.toolActions')" triggerSize="sm" align="end">
                <template #trigger>
                  <!-- 尺寸写死在 svg 上：scoped 的 `.action-menu__trigger--sm svg` 管不到插槽内容 -->
                  <svg class="w-3 h-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 5v.01M12 12v.01M12 19v.01M12 6a1 1 0 110-2 1 1 0 010 2zm0 7a1 1 0 110-2 1 1 0 010 2zm0 7a1 1 0 110-2 1 1 0 010 2z" />
                  </svg>
                </template>
              </ActionMenu>
            </div>

            <!-- 结果区：载荷解析、形态判别、正文留白全在桥接层，卡片这层只给上下文 -->
            <ToolResultView :tool="tool" :meta="meta" :is-dark="isDark" :session-id="sessionId" />
          </div>
        </div>
      </CollapseTransition>
    </div>
  </div>
</template>
