<script setup lang="ts">
import {computed, nextTick, onUnmounted, ref, watch} from 'vue';
import {t} from '../../i18n';
import {highlightCodeLines, plainLines, resolveCodeLang} from '../../utils/codeHighlight';
import type {FilePreviewTab} from '../../types/filePreview';

/**
 * 代码文本视图：预览面板「源码」档。
 *
 * <p>渲染载体是普通 DOM，不是编辑器——着色真源与差异视图、Markdown 围栏同一个
 * （`utils/codeHighlight.ts`，shiki），换来三处配色与语法完全一致，也省掉整个编辑器内核。
 * 读盘上限 3000 行（`electron/file-preview.cjs`），全量 DOM 没有性能问题。</p>
 *
 * <p>行菜单只对外抛坐标与行号：菜单本身归面板，行组件不持有任何评论状态 ——
 * 这样同一份代码在「只是看」和「要评论」两种场景下渲染完全一致。</p>
 */
const props = withDefaults(defineProps<{
  tabs: FilePreviewTab[];
  activeId: string;
  isDark: boolean;
  /** 有评论的行号（1 起）：只把行号标出来，正文着色不受影响。 */
  commentedLines?: readonly number[];
}>(), {commentedLines: () => []});

const emit = defineEmits<{
  (e: 'line-menu', payload: { line: number; x: number; y: number }): void;
}>();

const active = computed(() => props.tabs.find(tab => tab.id === props.activeId));
const content = computed(() => {
  const data = active.value?.data;
  return data?.kind === 'text' ? data.content : '';
});
const language = computed(() => resolveCodeLang(active.value?.name ?? ''));
/** 行号集合：模板里按行二分/查找都走它，不在渲染循环里线性扫数组。 */
const commentedLines = computed(() => new Set(props.commentedLines));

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
  const row = container.children[anchor.line - 1];
  if (!(row instanceof HTMLElement)) return;
  row.scrollIntoView({block: 'center'});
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
</script>

<template>
  <div ref="scroller" class="code-text" role="tabpanel" :aria-label="t('filePreview.codeAria')">
    <div
      v-for="(html, index) in lineHtml"
      :key="index"
      class="code-line"
      :class="{'is-flash': flashLine === index + 1, 'is-commented': commentedLines.has(index + 1)}"
      @contextmenu.prevent.stop="emit('line-menu', {line: index + 1, x: $event.clientX, y: $event.clientY})"
    >
      <span class="code-no">{{ index + 1 }}</span>
      <span class="code-cell" v-html="html"></span>
    </div>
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
  width: 56px;
  padding-right: 12px;
  text-align: right;
  opacity: .45;
  user-select: none;
}
.code-cell { flex: 1 1 auto; padding-right: 16px; min-width: 0; }
/* 行定位提示：背景走主题令牌，深色浅色都不用另配。 */
.code-line.is-flash {
  background-color: color-mix(in srgb, var(--lx-info) 18%, transparent);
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
