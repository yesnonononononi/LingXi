<script setup lang="ts">
import {computed, nextTick, onUnmounted, ref, watch} from 'vue';
import {t} from '../../i18n';
import {highlightCodeLines, plainLines, resolveCodeLang} from '../../utils/codeHighlight';
import {resolveSelectedLineRange} from '../../utils/codeSelectionRange';
import {readSelectionTextWithin} from '../../utils/contextMenu';
import InlineLineCommentEditor from './InlineLineCommentEditor.vue';
import type {FilePreviewTab} from '../../types/filePreview';
import type {LineCommentRange} from '../../types/lineReview';

/**
 * 代码文本视图：预览面板「源码」档。
 *
 * <p>渲染载体是普通 DOM，不是编辑器——着色真源与差异视图、Markdown 围栏同一个
 * （`utils/codeHighlight.ts`，shiki），换来三处配色与语法完全一致，也省掉整个编辑器内核。
 * 读盘上限 3000 行（`electron/file-preview.cjs`），全量 DOM 没有性能问题。</p>
 *
 * <p>行菜单与内联评论只在交互发生时读取当前 DOM 选区或抛出行区间：行组件不持有评论草稿状态 ——
 * 这样同一份代码在「只是看」和「要评论」两种场景下渲染完全一致。</p>
 *
 * <p>行号与正文之间留出常驻槽位：已有评论的行显示气泡按钮，其余行在 hover 时显示 `+` 触发器，
 * 加/删评论或悬停时正文不会左右跳动。</p>
 */
const props = withDefaults(defineProps<{
  tabs: FilePreviewTab[];
  activeId: string;
  isDark: boolean;
  /** 已评论的行区间（两端含）：起始行出图标，区间内所有行点亮行号。 */
  commentedRanges?: readonly LineCommentRange[];
  /** 当前正在编辑的评论区间与初稿：非空时在该区间末行下方嵌出内联输入框。 */
  editingComment?: { range: LineCommentRange; initial: string } | null;
}>(), {
  commentedRanges: () => [],
  editingComment: null,
});

const emit = defineEmits<{
  (e: 'line-menu', payload: { line: number; range: LineCommentRange; x: number; y: number; selectionText: string }): void;
  (e: 'line-comment', range: LineCommentRange): void;
  (e: 'save-comment', payload: { range: LineCommentRange; comment: string }): void;
  (e: 'remove-comment'): void;
  (e: 'cancel-comment'): void;
}>();

const active = computed(() => props.tabs.find(tab => tab.id === props.activeId));
const content = computed(() => {
  const data = active.value?.data;
  return data?.kind === 'text' ? data.content : '';
});
const language = computed(() => resolveCodeLang(active.value?.name ?? ''));
/**
 * 行号集合：被任何区间覆盖到的行（点亮行号）。
 *
 * <p>模板里按行查找都走 Set，不在渲染循环里线性扫数组。</p>
 */
const highlightedLines = computed(() => {
  const lines = new Set<number>();
  for (const range of props.commentedRanges) {
    for (let line = range.start; line <= range.end; line++) lines.add(line);
  }
  return lines;
});
/** 起始行 → 该段评论：图标只长在区间第一行，点它回到那一条评论。 */
const rangeByStart = computed(() => {
  const byStart = new Map<number, LineCommentRange>();
  for (const range of props.commentedRanges) byStart.set(range.start, range);
  return byStart;
});

/** 逐行着色结果，与行号一一对应。 */
const lineHtml = ref<string[]>([]);
const scroller = ref<HTMLElement>();
/** 正在闪烁的行（点击本地文件链接跳过来的目标行）。 */
const flashLine = ref(0);

let renderSeq = 0;
/** 已经定位过的请求序号：后台刷新换掉内容，不能把用户又拽回那一行。 */
let revealedSeq = 0;
let flashTimer: ReturnType<typeof setTimeout> | undefined;

/**
 * 把视图滚到 anchor 指定的行并短暂高亮。
 *
 * <p>面板可能是刚从隐藏切到可见，首帧容器高度是 0，此时 scrollIntoView 找不到落点。
 * 高度为 0 就等下一帧重试，而不是先滚一个错位置再指望事后纠正。</p>
 */
const revealAnchorLine = (attempt = 0): void => {
  const anchor = active.value?.lineAnchor;
  const container = scroller.value;
  if (!anchor || !container) return;
  if (container.clientHeight <= 0 && attempt < 10) {
    requestAnimationFrame(() => revealAnchorLine(attempt + 1));
    return;
  }
  // 行号可能指到文件末尾之外（文件刚被改短），超出范围就当没这回事。
  const row = container.querySelector(`.code-line[data-line="${anchor.line}"]`);
  if (!(row instanceof HTMLElement)) return;
  const rowRect = row.getBoundingClientRect();
  const containerRect = container.getBoundingClientRect();
  const targetTop = container.scrollTop + (rowRect.top - containerRect.top) - (container.clientHeight - rowRect.height) / 2;
  container.scrollTop = Math.max(0, targetTop);
  flashLine.value = anchor.line;
  clearTimeout(flashTimer);
  // 高亮只是「看这里」的一次性提示，停留够久就撤掉。
  flashTimer = setTimeout(() => {
    flashTimer = undefined;
    flashLine.value = 0;
  }, 1800);
};

/** 内容与行都到位后才定位；同一个请求序号只定位一次。 */
const revealIfReady = (): void => {
  const seq = active.value?.lineAnchor?.seq;
  if (!seq || seq === revealedSeq || !lineHtml.value.length) return;
  revealedSeq = seq;
  revealAnchorLine();
};

const refresh = async (): Promise<void> => {
  const seq = ++renderSeq;
  const text = content.value;
  if (!text) {
    lineHtml.value = [];
    return;
  }
  const keepScrollTop = scroller.value?.scrollTop ?? 0;
  // 先铺纯文本：换文件时宁可短暂无色，也不要把上一份文件的着色留在屏幕上。
  lineHtml.value = plainLines(text);
  const html = await highlightCodeLines(text, language.value, props.isDark);
  if (seq !== renderSeq) return;
  lineHtml.value = html;
  await nextTick();
  // 后台刷新会换掉内容，阅读位置要留住。
  if (scroller.value) scroller.value.scrollTop = keepScrollTop;
  revealIfReady();
};

watch([content, language, () => props.isDark], () => void refresh(), {immediate: true});
watch(() => active.value?.lineAnchor?.seq, () => revealIfReady(), {flush: 'post'});

onUnmounted(() => {
  clearTimeout(flashTimer);
});

const resolveRangeForLine = (line: number): LineCommentRange => (
  scroller.value
    ? resolveSelectedLineRange(scroller.value, window.getSelection(), line)
    : {start: line, end: line}
);

const handleLineContextMenu = (line: number, event: MouseEvent): void => {
  // 选区原文一并抛出：行菜单的「问 AI」要解释选中的那一段，而不是整行。
  // 只认落在这一行里的选区，别处留下的旧选区不算（否则解释的是别处的文字）。
  emit('line-menu', {
    line,
    range: resolveRangeForLine(line),
    x: event.clientX,
    y: event.clientY,
    selectionText: readSelectionTextWithin(event.currentTarget),
  });
};

const openCommentAtLine = (line: number): void => {
  emit('line-comment', resolveRangeForLine(line));
};

const isEditingLine = (line: number): boolean => {
  const editing = props.editingComment;
  return Boolean(editing && line >= editing.range.start && line <= editing.range.end);
};
</script>

<template>
  <div ref="scroller" class="code-text" role="tabpanel" :aria-label="t('filePreview.codeAria')">
    <template v-for="(html, index) in lineHtml" :key="index">
      <div
        class="code-line"
        :data-line="index + 1"
        :class="{
          'is-flash': flashLine === index + 1,
          'is-commented': highlightedLines.has(index + 1),
          'is-editing': isEditingLine(index + 1),
        }"
        @contextmenu.prevent.stop="handleLineContextMenu(index + 1, $event)"
      >
        <span class="code-no">{{ index + 1 }}</span>
        <span class="code-mark">
          <button
            v-if="rangeByStart.get(index + 1)"
            type="button"
            class="code-comment-mark"
            data-testid="code-comment-mark"
            :title="t('filePreview.lineCommentOpen')"
            :aria-label="t('filePreview.lineCommentOpen')"
            @click.stop="emit('line-comment', rangeByStart.get(index + 1)!)"
          >
            <svg viewBox="0 0 1024 1024" aria-hidden="true" focusable="false">
              <path d="M511.402 962.766c-29.68 0-57.568-11.561-78.549-32.543L327.52 824.889H142.769C98.238 824.889 62 788.65 62 744.119V144.12c0-44.531 36.238-80.769 80.769-80.769H881.23c44.531 0 80.77 36.238 80.77 80.769v599.999c0 44.531-36.238 80.77-80.77 80.77H695.285L589.952 930.223c-20.981 20.982-48.869 32.543-78.55 32.543zM142.769 132.582c-6.366 0-11.538 5.172-11.538 11.538v599.999c0 6.367 5.172 11.539 11.538 11.539h217.304l13.736 17.623 107.993 107.994c15.82 15.797 43.382 15.797 59.202 0l111.34-112.32 10.389-13.297H881.23c6.367 0 11.539-5.172 11.539-11.539V144.12c0-6.366-5.172-11.538-11.539-11.538H142.769z" fill="currentColor" />
              <path d="M696.615 378.45H304.308c-19.122 0-34.615-15.494-34.615-34.615 0-19.122 15.494-34.616 34.615-34.616h392.308c19.122 0 34.615 15.494 34.615 34.616-0.001 19.122-15.494 34.615-34.616 34.615zM558.154 571.043H304.308c-19.122 0-34.615-15.494-34.615-34.615s15.494-34.615 34.615-34.615h253.847c19.121 0 34.615 15.494 34.615 34.615s-15.495 34.615-34.616 34.615z" fill="currentColor" />
            </svg>
          </button>
          <button
            v-else
            type="button"
            class="code-line-add"
            data-testid="code-line-add"
            :title="t('filePreview.lineCommentAddTrigger', {line: index + 1})"
            :aria-label="t('filePreview.lineCommentAddTrigger', {line: index + 1})"
            @mousedown.prevent
            @click.stop="openCommentAtLine(index + 1)"
          >
            <svg viewBox="0 0 16 16" aria-hidden="true" focusable="false">
              <path d="M8 3.25a.75.75 0 0 1 .75.75v3.25H12a.75.75 0 0 1 0 1.5H8.75V12a.75.75 0 0 1-1.5 0V8.75H4a.75.75 0 0 1 0-1.5h3.25V4A.75.75 0 0 1 8 3.25Z" fill="currentColor" />
            </svg>
          </button>
        </span>
        <span class="code-cell" v-html="html"></span>
      </div>
      <InlineLineCommentEditor
        v-if="editingComment && editingComment.range.end === index + 1"
        :range="editingComment.range"
        :initial="editingComment.initial"
        @save="emit('save-comment', {range: editingComment.range, comment: $event})"
        @remove="emit('remove-comment')"
        @cancel="emit('cancel-comment')"
      />
    </template>
    <div v-if="!lineHtml.length" class="code-empty" role="status">{{ t('filePreview.noContent') }}</div>
  </div>
</template>

<style scoped>
.code-text {
  height: 100%;
  overflow: auto;
  padding: 8px 0 16px;
  box-sizing: border-box;
  font-family: var(--font-lx-code, 'JetBrains Mono', 'Cascadia Mono', 'Fira Code', 'SF Mono', Consolas, Menlo, Monaco, 'Courier New', monospace);
  font-size: 13px;
  line-height: 1.6;
  tab-size: 4;
  -moz-tab-size: 4;
  user-select: text;
}
.code-line {
  display: flex;
  align-items: flex-start;
  min-height: 1.6em;
  white-space: pre;
}
.code-no {
  flex: none;
  width: 48px;
  padding-right: 6px;
  text-align: right;
  opacity: .45;
  user-select: none;
}
.code-cell { flex: 1 1 auto; padding-right: 16px; min-width: 0; }
/*
 * 评论标记槽：每行都占同样宽度，已有评论出气泡，其余行悬停出 `+` ——
 * 加/删评论或悬停时正文不会左右跳一下。
 */
.code-mark {
  flex: none;
  width: 22px;
  display: flex;
  align-items: center;
  justify-content: center;
  user-select: none;
}
.code-comment-mark {
  display: inline-flex;
  margin-top: .25em;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--lx-info);
  line-height: 0;
  cursor: pointer;
  transition: opacity 150ms;
}
.code-comment-mark:hover { opacity: .72; }
.code-comment-mark:focus-visible { outline: 2px solid var(--lx-info); outline-offset: 1px; border-radius: 3px; }
.code-comment-mark svg { width: 13px; height: 13px; }
.code-line-add {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  margin-top: .2em;
  padding: 0;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--lx-preview-muted);
  opacity: 0;
  cursor: pointer;
  transition: opacity 120ms ease, background-color 120ms ease, color 120ms ease;
}
.code-line:hover .code-line-add,
.code-line-add:focus-visible {
  opacity: 1;
}
.code-line-add:hover {
  background: var(--lx-preview-tab);
  color: var(--lx-preview-ink);
}
.code-line-add:focus-visible {
  outline: 2px solid var(--lx-preview-focus);
  outline-offset: 1px;
}
.code-line-add svg { width: 12px; height: 12px; }
/* 行定位提示：背景走主题令牌，深色浅色都不用另配。 */
.code-line.is-flash {
  background-color: color-mix(in srgb, var(--lx-info) 18%, transparent);
}
.code-line.is-editing {
  background-color: color-mix(in srgb, var(--lx-info) 12%, transparent);
}
/* 有评论的行只把行号点亮：评论不是代码状态，别把整行染成告警色。 */
.code-line.is-commented .code-no {
  color: var(--lx-info);
  opacity: 1;
  font-weight: 600;
}
.code-empty {
  padding: 16px;
  opacity: .6;
}
</style>
