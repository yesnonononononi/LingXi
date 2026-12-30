<script setup lang="ts">
/**
 * 公共 Diff 审查工作台组件：被「工作区 Diff 审查页」与「预览面板轮次/Git 差异视图」共用。
 *
 * <p>统一视觉与布局基线：</p>
 * <ul>
 *   <li>纯主题画布底色（{@code --lx-canvas}，亮色纯白），左侧可选 268px 清单栏 + 右侧 Diff 审阅区；</li>
 *   <li>同时支持「全文合并 + 上下文折叠」（传入 {@code fullText} 时）与「纯补丁 Hunk 审阅」两种数据源；</li>
 *   <li>同时支持合并（Unified）与严格 50/50 等分分栏（Split）模式：分栏模式下容器锁死 100% 宽度并按
 *       {@code minmax(0, 1fr)} 自动换行，杜绝压缩 JS 等超长单行把右栏挤出视口。</li>
 * </ul>
 */
import {computed, ref, watch} from 'vue';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import {ArrowDown01Icon, ArrowUp01Icon, ChevronsUpDown} from '@hugeicons/core-free-icons';
import {t} from '../../i18n';
import {escapeCodeHtml, highlightCodeLines, resolveCodeLang} from '../../utils/codeHighlight';
import {
  buildDiffDisplayItems,
  DEFAULT_DIFF_FOLD_STEP,
  mergeFullFileDiff,
  type DiffDisplayItem,
  type DiffFoldReveal,
  type MergedDiffLine,
} from '../../utils/fileDiff';
import LxSkeleton from '../common/LxSkeleton.vue';

export type DiffViewLayoutMode = 'unified' | 'split';

const props = withDefaults(defineProps<{
  /** 统一差异文本（unified diff）。 */
  patch?: string;
  /** 可选当前文件全文：提供时合并进全文并支持未改动上下文折叠；缺省时按 Hunk 渲染。 */
  fullText?: string;
  /** 文件名（用于 Shiki 语法语言识别）。 */
  fileName?: string;
  isDark?: boolean;
  /** 合并 / 分栏视图模式。 */
  mode?: DiffViewLayoutMode;
  /** 是否展示左侧清单栏（通过 `#sidebar` 插槽注入具体列表）。 */
  showSidebar?: boolean;
  loading?: boolean;
  error?: string;
  binary?: boolean;
  truncated?: boolean;
  /** 无可展示内容时的占位文案（缺省取通用「暂无内容」）。 */
  emptyText?: string;
}>(), {
  patch: '',
  fullText: undefined,
  fileName: '',
  isDark: false,
  mode: 'unified',
  showSidebar: false,
  loading: false,
  error: '',
  binary: false,
  truncated: false,
  emptyText: '',
});

interface PatchLine {
  kind: 'context' | 'add' | 'del';
  oldLine: number | null;
  newLine: number | null;
  text: string;
}

interface PatchHunk {
  header: string;
  lines: PatchLine[];
}

interface SplitCell {
  kind: 'context' | 'add' | 'del';
  lineNumber: number | null;
  html: string;
}

interface SplitRow {
  left: SplitCell | null;
  right: SplitCell | null;
}

type FullSplitItem =
  | {kind: 'fold'; item: Extract<DiffDisplayItem, {kind: 'fold'}>}
  | {kind: 'pair'; key: string; row: SplitRow};

interface HighlightedHunk {
  header: string;
  unified: Array<{line: PatchLine; html: string}>;
  split: SplitRow[];
}

const HUNK_HEADER = /^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@/;

function parsePatchHunks(patch: string): PatchHunk[] {
  if (!patch) return [];
  const hunks: PatchHunk[] = [];
  let current: PatchHunk | null = null;
  let oldLn = 0;
  let newLn = 0;
  for (const raw of patch.split('\n')) {
    const line = raw.endsWith('\r') ? raw.slice(0, -1) : raw;
    const match = HUNK_HEADER.exec(line);
    if (match) {
      oldLn = Number(match[1]);
      newLn = Number(match[2]);
      current = {header: line, lines: []};
      hunks.push(current);
      continue;
    }
    if (!current || line.startsWith('\\')) continue;
    const sign = line.charAt(0);
    if (sign === '+') {
      current.lines.push({kind: 'add', oldLine: null, newLine: newLn++, text: line.slice(1)});
    } else if (sign === '-') {
      current.lines.push({kind: 'del', oldLine: oldLn++, newLine: null, text: line.slice(1)});
    } else if (sign === ' ') {
      current.lines.push({kind: 'context', oldLine: oldLn++, newLine: newLn++, text: line.slice(1)});
    }
  }
  return hunks;
}

function pairIntoSplitRows(entries: Array<{kind: 'context' | 'add' | 'del'; oldLine: number | null; newLine: number | null; html: string}>): SplitRow[] {
  const rows: SplitRow[] = [];
  let i = 0;
  while (i < entries.length) {
    const item = entries[i]!;
    if (item.kind === 'context') {
      rows.push({
        left: {kind: 'context', lineNumber: item.oldLine, html: item.html},
        right: {kind: 'context', lineNumber: item.newLine, html: item.html},
      });
      i++;
      continue;
    }
    const dels: typeof entries = [];
    const adds: typeof entries = [];
    while (i < entries.length && entries[i]!.kind === 'del') {
      dels.push(entries[i]!);
      i++;
    }
    while (i < entries.length && entries[i]!.kind === 'add') {
      adds.push(entries[i]!);
      i++;
    }
    const count = Math.max(dels.length, adds.length);
    for (let k = 0; k < count; k++) {
      const d = dels[k];
      const a = adds[k];
      rows.push({
        left: d ? {kind: 'del', lineNumber: d.oldLine, html: d.html} : null,
        right: a ? {kind: 'add', lineNumber: a.newLine, html: a.html} : null,
      });
    }
  }
  return rows;
}

const useFullFileMode = computed<boolean>(() => props.fullText !== undefined);
const codeLanguage = computed<string>(() => resolveCodeLang(props.fileName ?? ''));

/* ---------------- 模式 A：全文合并 + 上下文折叠 ---------------- */
const mergedLines = computed<MergedDiffLine[]>(() => {
  if (!useFullFileMode.value || props.binary) return [];
  return mergeFullFileDiff(props.fullText ?? '', props.patch ?? '');
});

const expandedDiffFolds = ref<Set<string>>(new Set());
const partialDiffReveals = ref<Map<string, DiffFoldReveal>>(new Map());

watch(mergedLines, () => {
  if (expandedDiffFolds.value.size > 0) expandedDiffFolds.value = new Set();
  if (partialDiffReveals.value.size > 0) partialDiffReveals.value = new Map();
});

const allDiffFoldIds = computed<string[]>(() =>
  useFullFileMode.value
    ? buildDiffDisplayItems(mergedLines.value)
        .filter((item): item is Extract<DiffDisplayItem, {kind: 'fold'}> => item.kind === 'fold')
        .map(item => item.id)
    : [],
);

const hasAnyDiffFold = computed<boolean>(() => allDiffFoldIds.value.length > 0);

const diffDisplayItems = computed<DiffDisplayItem[]>(() =>
  useFullFileMode.value
    ? buildDiffDisplayItems(mergedLines.value, expandedDiffFolds.value, {
        partialReveals: partialDiffReveals.value,
      })
    : [],
);

const allDiffFoldsExpanded = computed<boolean>(() =>
  hasAnyDiffFold.value && diffDisplayItems.value.every(item => item.kind !== 'fold'),
);

const expandDiffFold = (foldId: string): void => {
  const next = new Set(expandedDiffFolds.value);
  next.add(foldId);
  expandedDiffFolds.value = next;
};

const revealDiffFoldStep = (foldId: string, direction: 'up' | 'down'): void => {
  const next = new Map(partialDiffReveals.value);
  const current = next.get(foldId) ?? {};
  next.set(foldId, {
    top: (current.top ?? 0) + (direction === 'down' ? DEFAULT_DIFF_FOLD_STEP : 0),
    bottom: (current.bottom ?? 0) + (direction === 'up' ? DEFAULT_DIFF_FOLD_STEP : 0),
  });
  partialDiffReveals.value = next;
};

const toggleAllDiffFolds = (): void => {
  if (allDiffFoldsExpanded.value) {
    expandedDiffFolds.value = new Set();
    partialDiffReveals.value = new Map();
    return;
  }
  expandedDiffFolds.value = new Set(allDiffFoldIds.value);
  partialDiffReveals.value = new Map();
};

const diffFoldLabel = (item: Extract<DiffDisplayItem, {kind: 'fold'}>): string => {
  const count = String(item.lineCount);
  if (item.zone === 'head') return t('filePreview.diffFoldExpandHead', {count});
  if (item.zone === 'tail') return t('filePreview.diffFoldExpandTail', {count});
  return t('filePreview.diffFoldExpand', {count});
};

const diffFoldRange = (item: Extract<DiffDisplayItem, {kind: 'fold'}>): string => {
  if (item.startLineNumber === null || item.endLineNumber === null) return '';
  return t('filePreview.diffFoldRange', {
    start: String(item.startLineNumber),
    end: String(item.endLineNumber),
  });
};

const fullLineHtml = ref<string[]>([]);
let fullHighlightSeq = 0;

const refreshFullHighlight = async (): Promise<void> => {
  const seq = ++fullHighlightSeq;
  const lines = mergedLines.value;
  if (!lines.length) {
    fullLineHtml.value = [];
    return;
  }
  fullLineHtml.value = lines.map(line => escapeCodeHtml(line.text));
  try {
    const [newLines, oldLines] = await Promise.all([
      highlightCodeLines(lines.filter(line => line.kind !== 'del').map(line => line.text).join('\n'), codeLanguage.value, Boolean(props.isDark)),
      highlightCodeLines(lines.filter(line => line.kind !== 'add').map(line => line.text).join('\n'), codeLanguage.value, Boolean(props.isDark)),
    ]);
    if (seq !== fullHighlightSeq) return;
    let newIndex = 0;
    let oldIndex = 0;
    fullLineHtml.value = lines.map(line => {
      if (line.kind === 'add') return newLines[newIndex++] ?? escapeCodeHtml(line.text);
      if (line.kind === 'del') return oldLines[oldIndex++] ?? escapeCodeHtml(line.text);
      oldIndex++;
      return newLines[newIndex++] ?? escapeCodeHtml(line.text);
    });
  } catch {
    // 语法包缺失时保留转义纯文本。
  }
};

watch([mergedLines, codeLanguage, () => props.isDark], () => void refreshFullHighlight(), {immediate: true});

/** 全文合并结果投影为分栏序列：保留折叠条，相邻删/增块成对左右排布。 */
const fullSplitItems = computed<FullSplitItem[]>(() => {
  const items = diffDisplayItems.value;
  const htmls = fullLineHtml.value;
  const result: FullSplitItem[] = [];
  let buffer: Array<{kind: 'context' | 'add' | 'del'; oldLine: number | null; newLine: number | null; html: string}> = [];
  let pairSeq = 0;

  const flush = (): void => {
    if (!buffer.length) return;
    for (const row of pairIntoSplitRows(buffer)) {
      result.push({kind: 'pair', key: `pair-${pairSeq++}`, row});
    }
    buffer = [];
  };

  for (const item of items) {
    if (item.kind === 'fold') {
      flush();
      result.push({kind: 'fold', item});
      continue;
    }
    const ln = item.line.lineNumber;
    buffer.push({
      kind: item.line.kind,
      oldLine: item.line.kind === 'add' ? null : ln,
      newLine: item.line.kind === 'del' ? null : ln,
      html: htmls[item.index] ?? escapeCodeHtml(item.line.text),
    });
  }
  flush();
  return result;
});

type FullUnifiedChunk =
  | {kind: 'fold'; key: string; item: Extract<DiffDisplayItem, {kind: 'fold'}>}
  | {kind: 'block'; key: string; deferred: boolean; items: Array<Extract<DiffDisplayItem, {kind: 'line'}>>};

type FullSplitChunk =
  | {kind: 'fold'; key: string; item: Extract<DiffDisplayItem, {kind: 'fold'}>}
  | {kind: 'block'; key: string; deferred: boolean; rows: Array<{key: string; row: SplitRow}>};

/** 将大文件连续代码行按块切分，首屏以外的块启用 content-visibility: auto 避免离屏万级节点参与回流。 */
const DIFF_CHUNK_SIZE = 50;

const fullUnifiedChunks = computed<FullUnifiedChunk[]>(() => {
  const result: FullUnifiedChunk[] = [];
  let blockIndex = 0;
  let current: Array<Extract<DiffDisplayItem, {kind: 'line'}>> = [];
  const flush = (): void => {
    if (!current.length) return;
    result.push({
      kind: 'block',
      key: `ub-${blockIndex}`,
      deferred: blockIndex > 0,
      items: current,
    });
    blockIndex++;
    current = [];
  };
  for (const item of diffDisplayItems.value) {
    if (item.kind === 'fold') {
      flush();
      result.push({kind: 'fold', key: `fold-${item.id}`, item});
      continue;
    }
    current.push(item);
    if (current.length >= DIFF_CHUNK_SIZE) flush();
  }
  flush();
  return result;
});

const fullSplitChunks = computed<FullSplitChunk[]>(() => {
  const result: FullSplitChunk[] = [];
  let blockIndex = 0;
  let current: Array<{key: string; row: SplitRow}> = [];
  const flush = (): void => {
    if (!current.length) return;
    result.push({
      kind: 'block',
      key: `sb-${blockIndex}`,
      deferred: blockIndex > 0,
      rows: current,
    });
    blockIndex++;
    current = [];
  };
  for (const entry of fullSplitItems.value) {
    if (entry.kind === 'fold') {
      flush();
      result.push({kind: 'fold', key: `sfold-${entry.item.id}`, item: entry.item});
      continue;
    }
    current.push({key: entry.key, row: entry.row});
    if (current.length >= DIFF_CHUNK_SIZE) flush();
  }
  flush();
  return result;
});

/* ---------------- 模式 B：纯补丁 Hunk 审阅 ---------------- */
const highlightedHunks = ref<HighlightedHunk[]>([]);
let hunkHighlightSeq = 0;

const refreshHunkHighlight = async (): Promise<void> => {
  const seq = ++hunkHighlightSeq;
  if (useFullFileMode.value || props.binary) {
    highlightedHunks.value = [];
    return;
  }
  const hunks = parsePatchHunks(props.patch ?? '');
  if (!hunks.length) {
    highlightedHunks.value = [];
    return;
  }
  const allLines = hunks.flatMap(h => h.lines);
  const assemble = (htmls: string[]): HighlightedHunk[] => {
    let cursor = 0;
    return hunks.map(hunk => {
      const unified = hunk.lines.map(line => ({line, html: htmls[cursor++] ?? escapeCodeHtml(line.text)}));
      const split = pairIntoSplitRows(
        unified.map(u => ({kind: u.line.kind, oldLine: u.line.oldLine, newLine: u.line.newLine, html: u.html})),
      );
      return {header: hunk.header, unified, split};
    });
  };
  highlightedHunks.value = assemble(allLines.map(line => escapeCodeHtml(line.text)));
  try {
    const [newHtml, oldHtml] = await Promise.all([
      highlightCodeLines(allLines.filter(l => l.kind !== 'del').map(l => l.text).join('\n'), codeLanguage.value, Boolean(props.isDark)),
      highlightCodeLines(allLines.filter(l => l.kind !== 'add').map(l => l.text).join('\n'), codeLanguage.value, Boolean(props.isDark)),
    ]);
    if (seq !== hunkHighlightSeq) return;
    let newIdx = 0;
    let oldIdx = 0;
    const mergedHtml = allLines.map(line => {
      if (line.kind === 'add') return newHtml[newIdx++] ?? escapeCodeHtml(line.text);
      if (line.kind === 'del') return oldHtml[oldIdx++] ?? escapeCodeHtml(line.text);
      oldIdx++;
      return newHtml[newIdx++] ?? escapeCodeHtml(line.text);
    });
    highlightedHunks.value = assemble(mergedHtml);
  } catch {
    // 语法包缺失时保留转义纯文本。
  }
};

watch([useFullFileMode, () => props.patch, () => props.binary, codeLanguage, () => props.isDark], () => {
  void refreshHunkHighlight();
}, {immediate: true});

const hasRenderableDiff = computed<boolean>(() =>
  useFullFileMode.value ? mergedLines.value.length > 0 : highlightedHunks.value.length > 0
);

defineExpose({
  hasAnyDiffFold,
  allDiffFoldsExpanded,
  toggleAllDiffFolds,
});
</script>

<template>
  <div class="diff-wb">
    <!-- 左侧清单栏（可选） -->
    <aside v-if="showSidebar" class="diff-wb-sidebar">
      <slot name="sidebar" />
    </aside>

    <!-- 右侧 Diff 主审阅区 -->
    <section class="diff-wb-main">
      <slot name="header" />

      <div class="diff-wb-scroll" :class="mode === 'split' ? 'is-split-mode' : 'is-unified-mode'">
        <LxSkeleton
          v-if="loading"
          variant="code"
          :rows="12"
          :label="t('filePreview.diffLoading')"
          class="px-4 py-3"
        />
        <div v-else-if="error" class="diff-wb-empty">{{ error }}</div>
        <div v-else-if="binary" class="diff-wb-empty">{{ t('filePreview.diffBinary') }}</div>
        <div v-else-if="!hasRenderableDiff" class="diff-wb-empty">
          {{ emptyText || t('filePreview.noContent') }}
        </div>

        <!-- A. 全文合并 + 上下文折叠（合并 / 分栏，离屏块启用 content-visibility 降载） -->
        <template v-else-if="useFullFileMode">
          <div v-if="mode === 'unified'" class="diff-unified-track">
            <template v-for="chunk in fullUnifiedChunks" :key="chunk.key">
              <div v-if="chunk.kind === 'fold'" class="diff-fold-row font-sans" data-testid="diff-fold-row">
                <span class="diff-ln diff-fold-gutter" aria-hidden="true">⋮</span>
                <span class="diff-fold-track">
                  <span class="diff-fold-rule" aria-hidden="true" />
                  <span class="diff-fold-center">
                    <button type="button" class="diff-fold-btn" data-testid="diff-fold-toggle" @click="expandDiffFold(chunk.item.id)">
                      <HugeiconsIcon :icon="ChevronsUpDown as IconArray" :size="13" :stroke-width="1.9" />
                      <span>{{ diffFoldLabel(chunk.item) }}</span>
                      <span v-if="diffFoldRange(chunk.item)" class="diff-fold-range">{{ diffFoldRange(chunk.item) }}</span>
                    </button>
                    <template v-if="chunk.item.lineCount > DEFAULT_DIFF_FOLD_STEP">
                      <button
                        v-if="chunk.item.zone === 'head' || chunk.item.zone === 'mid'"
                        type="button"
                        class="diff-fold-step"
                        data-testid="diff-fold-reveal-up"
                        :title="t('filePreview.diffFoldRevealUp', {count: String(DEFAULT_DIFF_FOLD_STEP)})"
                        :aria-label="t('filePreview.diffFoldRevealUp', {count: String(DEFAULT_DIFF_FOLD_STEP)})"
                        @click="revealDiffFoldStep(chunk.item.id, 'up')"
                      >
                        <HugeiconsIcon :icon="ArrowUp01Icon as IconArray" :size="12" :stroke-width="2" />
                        <span>+{{ DEFAULT_DIFF_FOLD_STEP }}</span>
                      </button>
                      <button
                        v-if="chunk.item.zone === 'tail' || chunk.item.zone === 'mid'"
                        type="button"
                        class="diff-fold-step"
                        data-testid="diff-fold-reveal-down"
                        :title="t('filePreview.diffFoldRevealDown', {count: String(DEFAULT_DIFF_FOLD_STEP)})"
                        :aria-label="t('filePreview.diffFoldRevealDown', {count: String(DEFAULT_DIFF_FOLD_STEP)})"
                        @click="revealDiffFoldStep(chunk.item.id, 'down')"
                      >
                        <HugeiconsIcon :icon="ArrowDown01Icon as IconArray" :size="12" :stroke-width="2" />
                        <span>+{{ DEFAULT_DIFF_FOLD_STEP }}</span>
                      </button>
                    </template>
                  </span>
                  <span class="diff-fold-rule" aria-hidden="true" />
                </span>
              </div>
              <div v-else :class="chunk.deferred ? 'diff-chunk-deferred' : undefined">
                <div
                  v-for="item in chunk.items"
                  :key="`line-${item.index}`"
                  class="diff-u-single"
                  :class="`is-${item.line.kind}`"
                >
                  <span class="diff-ln">{{ item.line.lineNumber ?? '' }}</span>
                  <span class="diff-sign">{{ item.line.kind === 'add' ? '+' : item.line.kind === 'del' ? '-' : '' }}</span>
                  <span class="diff-code" v-html="fullLineHtml[item.index]" />
                </div>
              </div>
            </template>
          </div>

          <div v-else class="diff-split-track">
            <template v-for="chunk in fullSplitChunks" :key="chunk.key">
              <div v-if="chunk.kind === 'fold'" class="diff-fold-row is-split-fold font-sans" data-testid="diff-fold-row">
                <span class="diff-ln diff-fold-gutter" aria-hidden="true">⋮</span>
                <span class="diff-fold-track">
                  <span class="diff-fold-rule" aria-hidden="true" />
                  <span class="diff-fold-center">
                    <button type="button" class="diff-fold-btn" data-testid="diff-fold-toggle" @click="expandDiffFold(chunk.item.id)">
                      <HugeiconsIcon :icon="ChevronsUpDown as IconArray" :size="13" :stroke-width="1.9" />
                      <span>{{ diffFoldLabel(chunk.item) }}</span>
                      <span v-if="diffFoldRange(chunk.item)" class="diff-fold-range">{{ diffFoldRange(chunk.item) }}</span>
                    </button>
                  </span>
                  <span class="diff-fold-rule" aria-hidden="true" />
                </span>
              </div>
              <div v-else :class="chunk.deferred ? 'diff-chunk-deferred' : undefined">
                <div v-for="entry in chunk.rows" :key="entry.key" class="diff-s-row">
                  <span class="diff-ln" :class="entry.row.left ? `is-${entry.row.left.kind}` : 'is-empty'">
                    {{ entry.row.left?.lineNumber ?? '' }}
                  </span>
                  <span class="diff-code is-wrap" :class="entry.row.left ? `is-${entry.row.left.kind}` : 'is-empty'" v-html="entry.row.left?.html ?? ''" />
                  <span class="diff-ln diff-s-divider" :class="entry.row.right ? `is-${entry.row.right.kind}` : 'is-empty'">
                    {{ entry.row.right?.lineNumber ?? '' }}
                  </span>
                  <span class="diff-code is-wrap" :class="entry.row.right ? `is-${entry.row.right.kind}` : 'is-empty'" v-html="entry.row.right?.html ?? ''" />
                </div>
              </div>
            </template>
          </div>
        </template>

        <!-- B. 纯补丁 Hunk 审阅（合并 / 分栏） -->
        <template v-else>
          <div v-if="mode === 'unified'" class="diff-unified-track">
            <div v-for="(hunk, hi) in highlightedHunks" :key="hi" :class="hi > 0 ? 'diff-hunk-deferred' : undefined">
              <div class="diff-hunk-hdr">{{ hunk.header }}</div>
              <div
                v-for="(entry, li) in hunk.unified"
                :key="li"
                class="diff-u-dual"
                :class="`is-${entry.line.kind}`"
              >
                <span class="diff-ln">{{ entry.line.oldLine ?? '' }}</span>
                <span class="diff-ln">{{ entry.line.newLine ?? '' }}</span>
                <span class="diff-sign">{{ entry.line.kind === 'add' ? '+' : entry.line.kind === 'del' ? '-' : '' }}</span>
                <span class="diff-code" v-html="entry.html" />
              </div>
            </div>
          </div>

          <div v-else class="diff-split-track">
            <div v-for="(hunk, hi) in highlightedHunks" :key="hi" :class="hi > 0 ? 'diff-hunk-deferred' : undefined">
              <div class="diff-hunk-hdr is-wrap-hdr">{{ hunk.header }}</div>
              <div v-for="(row, ri) in hunk.split" :key="ri" class="diff-s-row">
                <span class="diff-ln" :class="row.left ? `is-${row.left.kind}` : 'is-empty'">
                  {{ row.left?.lineNumber ?? '' }}
                </span>
                <span class="diff-code is-wrap" :class="row.left ? `is-${row.left.kind}` : 'is-empty'" v-html="row.left?.html ?? ''" />
                <span class="diff-ln diff-s-divider" :class="row.right ? `is-${row.right.kind}` : 'is-empty'">
                  {{ row.right?.lineNumber ?? '' }}
                </span>
                <span class="diff-code is-wrap" :class="row.right ? `is-${row.right.kind}` : 'is-empty'" v-html="row.right?.html ?? ''" />
              </div>
            </div>
          </div>
        </template>
      </div>

      <div v-if="truncated" class="diff-wb-truncated">
        {{ t('filePreview.diffTruncated') }}
      </div>
    </section>
  </div>
</template>

<style scoped>
.diff-wb {
  display: flex;
  flex: 1 1 0%;
  height: 100%;
  min-height: 0;
  min-width: 0;
  background: var(--lx-canvas);
  color: var(--lx-text-primary);
}
.diff-wb-sidebar {
  display: flex;
  flex-direction: column;
  width: 268px;
  flex-shrink: 0;
  min-height: 0;
  border-right: 1px solid var(--lx-border-subtle);
  background: var(--lx-canvas);
  contain: layout style;
}
.diff-wb-main {
  display: flex;
  flex-direction: column;
  flex: 1 1 0%;
  min-width: 0;
  min-height: 0;
  background: var(--lx-canvas);
}
.diff-wb-scroll {
  display: flex;
  flex-direction: column;
  flex: 1 1 0%;
  min-height: 0;
  overflow: auto;
  overscroll-behavior: contain;
  background: var(--lx-canvas);
  contain: layout style;
  font-family: var(--font-lx-code, "JetBrains Mono", "Cascadia Code", Consolas, Menlo, monospace);
  font-size: 12px;
  line-height: 1.6;
}
/* 离屏代码分块跳过布局与绘制，仅对首屏之后的块生效 */
.diff-chunk-deferred {
  content-visibility: auto;
  contain-intrinsic-size: auto none auto 960px;
}
.diff-hunk-deferred {
  content-visibility: auto;
  contain-intrinsic-size: auto none auto 240px;
}
@supports not (content-visibility: auto) {
  .diff-chunk-deferred,
  .diff-hunk-deferred {
    contain: layout style paint;
  }
}
/* 分栏模式只纵向滚动，左右严格锁 50%/50%，杜绝单行超长文本撑爆左栏把右栏推飞 */
.diff-wb-scroll.is-split-mode {
  overflow-x: hidden;
  overflow-y: auto;
}
.diff-wb-empty {
  display: flex;
  flex: 1 1 0%;
  align-items: center;
  justify-content: center;
  padding: 24px;
  font-family: inherit;
  font-size: var(--lx-font-size-md);
  color: var(--lx-text-muted);
  text-align: center;
}
.diff-unified-track {
  min-width: max-content;
}
.diff-split-track {
  width: 100%;
  min-width: 0;
}
.diff-hunk-hdr {
  padding: 4px 12px;
  border-top: 1px solid var(--lx-border-subtle);
  border-bottom: 1px solid var(--lx-border-subtle);
  background: var(--lx-canvas-subtle);
  color: var(--lx-text-muted);
  font-size: 11px;
  white-space: pre;
}
.diff-hunk-hdr.is-wrap-hdr {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.diff-unified-track > div:first-child > .diff-hunk-hdr,
.diff-split-track > div:first-child > .diff-hunk-hdr {
  border-top: 0;
}
.diff-u-single {
  display: grid;
  grid-template-columns: 44px 18px minmax(0, 1fr);
  min-width: 100%;
}
.diff-u-dual {
  display: grid;
  grid-template-columns: 44px 44px 18px minmax(0, 1fr);
  min-width: 100%;
}
.diff-u-single.is-add,
.diff-u-dual.is-add { background: var(--lx-diff-add-bg); }
.diff-u-single.is-del,
.diff-u-dual.is-del { background: var(--lx-diff-del-bg); }
.diff-ln {
  padding: 0 8px;
  text-align: right;
  color: var(--lx-text-faint);
  border-right: 1px solid var(--lx-border-subtle);
  user-select: none;
  font-variant-numeric: tabular-nums;
}
.diff-u-single.is-add .diff-ln,
.diff-u-dual.is-add .diff-ln { color: var(--lx-diff-add-ink); }
.diff-u-single.is-del .diff-ln,
.diff-u-dual.is-del .diff-ln { color: var(--lx-diff-del-ink); }
.diff-sign {
  text-align: center;
  user-select: none;
  font-weight: 600;
}
.diff-u-single.is-add .diff-sign,
.diff-u-dual.is-add .diff-sign { color: var(--lx-diff-add-ink); }
.diff-u-single.is-del .diff-sign,
.diff-u-dual.is-del .diff-sign { color: var(--lx-diff-del-ink); }
.diff-code {
  min-width: 0;
  padding: 0 10px;
  white-space: pre;
  color: var(--lx-code-text);
}
.diff-code.is-wrap {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.diff-s-row {
  display: grid;
  grid-template-columns: 44px minmax(0, 1fr) 44px minmax(0, 1fr);
  width: 100%;
  min-width: 0;
}
.diff-s-divider {
  border-left: 1px solid var(--lx-border-default);
}
.diff-s-row .is-add { background: var(--lx-diff-add-bg); }
.diff-s-row .is-del { background: var(--lx-diff-del-bg); }
.diff-s-row .diff-ln.is-add { color: var(--lx-diff-add-ink); }
.diff-s-row .diff-ln.is-del { color: var(--lx-diff-del-ink); }
.diff-s-row .is-empty {
  background: color-mix(in srgb, var(--lx-text-primary) 2.5%, transparent);
}
/*
 * 上下文折叠行：与差异画布同底色、不描边，折叠条读作「代码中间的一行提示」而非独立色块。
 * 字体族由模板上的 font-sans 指定 —— 本容器继承代码等宽族，中文会退到宋体衬线且数字与文案混排。
 */
.diff-fold-row {
  display: grid;
  grid-template-columns: 44px minmax(0, 1fr);
  min-width: 100%;
  background: var(--lx-canvas);
}
.diff-fold-gutter {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  color: var(--lx-text-faint);
}
.diff-fold-track {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 3px 10px;
}
.diff-fold-rule {
  flex: 1 1 0%;
  height: 1px;
  background: var(--lx-border-subtle);
}
.diff-fold-center {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.diff-fold-btn,
.diff-fold-step {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 7px;
  border-radius: 6px;
  border: 0;
  background: transparent;
  color: var(--lx-text-muted);
  font-family: inherit;
  font-size: 11px;
  cursor: pointer;
  transition: background-color 120ms ease, color 120ms ease;
}
.diff-fold-btn:hover,
.diff-fold-step:hover {
  background: var(--lx-surface-hover);
  color: var(--lx-text-primary);
}
.diff-fold-range {
  color: var(--lx-text-faint);
}
.diff-wb-truncated {
  flex-shrink: 0;
  border-top: 1px solid var(--lx-border-subtle);
  background: var(--lx-canvas);
  padding: 6px 12px;
  font-size: var(--lx-font-size-xs);
  color: var(--lx-text-muted);
}
</style>
