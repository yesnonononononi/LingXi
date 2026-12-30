<script setup lang="ts">
import {
  computed,
  getCurrentInstance,
  h,
  nextTick,
  onBeforeUnmount,
  onMounted,
  ref,
  render,
  watch,
  type AppContext,
} from 'vue';
import {
  Compartment,
  EditorSelection,
  EditorState,
  RangeSetBuilder,
  StateEffect,
  StateField,
  type Range,
} from '@codemirror/state';
import {
  Decoration,
  EditorView,
  GutterMarker,
  WidgetType,
  gutter,
  gutterLineClass,
  keymap,
  lineNumbers,
  type DecorationSet,
  type Panel,
  type ViewUpdate,
} from '@codemirror/view';
import {bracketMatching, foldGutter, foldKeymap} from '@codemirror/language';
import {
  SearchQuery,
  closeSearchPanel,
  findNext,
  findPrevious,
  getSearchQuery,
  highlightSelectionMatches,
  openSearchPanel,
  search,
  searchKeymap,
  setSearchQuery,
} from '@codemirror/search';
import {defaultKeymap} from '@codemirror/commands';
import {t} from '../../i18n';
import {buildCodeMirrorTheme, loadCodeMirrorLanguage} from '../../utils/codeMirrorLang';
import InlineLineCommentEditor from './InlineLineCommentEditor.vue';
import type {FilePreviewTab} from '../../types/filePreview';
import type {LineCommentRange} from '../../types/lineReview';

/**
 * 代码文本视图：预览面板「源码」档（基于 CodeMirror 6）。
 *
 * <p>采用 CodeMirror 6 只读视口引擎：内置视口虚拟滚动（大文件仅渲染可见行）、
 * 页内搜索（Ctrl/⌘+F）、代码折叠、括号匹配与选中词高亮，同时通过原生 Decoration / Gutter /
 * Block Widget 承载行区间常亮、单行定位闪烁、行评论标记与内联评论卡片。</p>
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

const appContext = getCurrentInstance()?.appContext ?? null;
const hostRef = ref<HTMLElement | null>(null);

const active = computed(() => props.tabs.find(tab => tab.id === props.activeId));
const content = computed(() => {
  const data = active.value?.data;
  return data?.kind === 'text' ? data.content : '';
});
/** 归一化为 LF 换行，与 CodeMirror `doc.toString()` 口径保持一致。 */
const docContent = computed(() => (
  content.value.includes('\r') ? content.value.replace(/\r\n?/g, '\n') : content.value
));
/** 统计已归一化文本的总行数：空内容返回 0，与 CodeMirror 行号对齐且保持 Vue 响应式追踪。 */
const totalLines = computed(() => {
  const text = docContent.value;
  if (!text) return 0;
  let lines = 1;
  for (let i = 0; i < text.length; i++) {
    if (text.charCodeAt(i) === 10) lines++;
  }
  return lines;
});
const fileName = computed(() => active.value?.name ?? '');
/** 文档身份：审查标签动态切文件时 activeId 不变，需连同文件路径一并区分是否换了文档。 */
const activeDocKey = computed(() => `${props.activeId}::${active.value?.request.path ?? ''}`);

/** 被任何评论区间覆盖的行号集合（用于点亮行号）。 */
const commentedLineSet = computed(() => {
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

/** 正在短暂闪烁的目标行（单行跳转或非区间跳转时使用）。 */
const flashRange = ref<LineCommentRange | null>(null);

/**
 * 常亮行区间：来自跳转链接 / 行评论的带区间锚点（`endLine > line`）。
 *
 * <p>直接由当前标签的 `lineAnchor` 与响应式 `totalLines` 派生：异步读盘完成后、切标签、
 * 重开无行号文件或跳到新位置时自动更新/清除。</p>
 */
const persistentRange = computed<LineCommentRange | null>(() => {
  const anchor = active.value?.lineAnchor;
  if (!anchor || !anchor.source || !anchor.endLine || anchor.endLine <= anchor.line) return null;
  const total = totalLines.value;
  if (!total || anchor.line > total) return null;
  return {
    start: anchor.line,
    end: Math.min(anchor.endLine, total),
  };
});

// ==================== CodeMirror 状态与装饰器 ====================

interface PreviewVisualState {
  persistentRange: LineCommentRange | null;
  flashRange: LineCommentRange | null;
  commentedLines: Set<number>;
  rangeByStart: Map<number, LineCommentRange>;
  editingComment: { range: LineCommentRange; initial: string } | null;
}

const setVisualStateEffect = StateEffect.define<PreviewVisualState>();

const visualStateField = StateField.define<PreviewVisualState>({
  create: () => ({
    persistentRange: null,
    flashRange: null,
    commentedLines: new Set<number>(),
    rangeByStart: new Map<number, LineCommentRange>(),
    editingComment: null,
  }),
  update(value, tr) {
    for (const effect of tr.effects) {
      if (effect.is(setVisualStateEffect)) return effect.value;
    }
    return value;
  },
});

const anchorRangeLineDeco = Decoration.line({class: 'cm-anchor-range-line'});
const flashLineDeco = Decoration.line({class: 'cm-flash-line'});
const editingLineDeco = Decoration.line({class: 'cm-editing-line'});

class LineClassGutterMarker extends GutterMarker {
  readonly elementClass: string;
  constructor(elementClass: string) {
    super();
    this.elementClass = elementClass;
  }
}

const commentedGutterMarker = new LineClassGutterMarker('cm-gutter-commented');
const anchorGutterMarker = new LineClassGutterMarker('cm-gutter-anchor-range');

interface InlineWidgetHandlers {
  onSave: (payload: { range: LineCommentRange; comment: string }) => void;
  onRemove: () => void;
  onCancel: () => void;
}

class InlineCommentWidget extends WidgetType {
  readonly range: LineCommentRange;
  readonly initial: string;
  readonly ctx: AppContext | null;
  readonly handlers: InlineWidgetHandlers;
  constructor(
    range: LineCommentRange,
    initial: string,
    ctx: AppContext | null,
    handlers: InlineWidgetHandlers,
  ) {
    super();
    this.range = range;
    this.initial = initial;
    this.ctx = ctx;
    this.handlers = handlers;
  }

  eq(other: InlineCommentWidget): boolean {
    return (
      this.range.start === other.range.start
      && this.range.end === other.range.end
      && this.initial === other.initial
    );
  }

  toDOM(): HTMLElement {
    const container = document.createElement('div');
    container.className = 'cm-inline-comment-widget';
    const vnode = h(InlineLineCommentEditor, {
      range: this.range,
      initial: this.initial,
      onSave: (comment: string) => this.handlers.onSave({range: this.range, comment}),
      onRemove: () => this.handlers.onRemove(),
      onCancel: () => this.handlers.onCancel(),
    });
    vnode.appContext = this.ctx;
    render(vnode, container);
    return container;
  }

  destroy(dom: HTMLElement): void {
    render(null, dom);
  }

  ignoreEvent(): boolean {
    return true;
  }
}

const widgetHandlers: InlineWidgetHandlers = {
  onSave: payload => emit('save-comment', payload),
  onRemove: () => emit('remove-comment'),
  onCancel: () => emit('cancel-comment'),
};

/** 汇总所有行背景装饰与内联评论块 Widget（块级 Widget 必须由 StateField 提供）。 */
const previewDecorationsField = StateField.define<DecorationSet>({
  create: () => Decoration.none,
  update(decorations, tr) {
    const updated = tr.effects.some(effect => effect.is(setVisualStateEffect));
    if (!tr.docChanged && !updated) return decorations;

    const state = tr.state.field(visualStateField);
    const doc = tr.state.doc;
    const total = doc.lines;
    const ranges: Range<Decoration>[] = [];

    const addLineRange = (range: LineCommentRange | null, deco: Decoration) => {
      if (!range) return;
      const start = Math.max(1, Math.min(range.start, total));
      const end = Math.max(start, Math.min(range.end, total));
      for (let lineNo = start; lineNo <= end; lineNo++) {
        ranges.push(deco.range(doc.line(lineNo).from));
      }
    };

    addLineRange(state.persistentRange, anchorRangeLineDeco);
    addLineRange(state.flashRange, flashLineDeco);
    addLineRange(state.editingComment?.range ?? null, editingLineDeco);

    if (state.editingComment) {
      const endLineNo = Math.max(1, Math.min(state.editingComment.range.end, total));
      const endLine = doc.line(endLineNo);
      const widget = new InlineCommentWidget(
        state.editingComment.range,
        state.editingComment.initial,
        appContext,
        widgetHandlers,
      );
      ranges.push(Decoration.widget({widget, block: true, side: 1}).range(endLine.to));
    }

    return Decoration.set(ranges, true);
  },
  provide: field => EditorView.decorations.from(field),
});

/** 行号沟槽高亮类（已评论行点亮行号、常亮区间略微提亮行号）。 */
const gutterLineClassExtension = gutterLineClass.compute(['doc', visualStateField], state => {
  const visual = state.field(visualStateField);
  const doc = state.doc;
  const total = doc.lines;
  const builder = new RangeSetBuilder<GutterMarker>();
  const startAnchor = visual.persistentRange?.start ?? 0;
  const endAnchor = visual.persistentRange?.end ?? 0;

  for (let lineNo = 1; lineNo <= total; lineNo++) {
    const pos = doc.line(lineNo).from;
    if (visual.commentedLines.has(lineNo)) {
      builder.add(pos, pos, commentedGutterMarker);
    } else if (startAnchor && lineNo >= startAnchor && lineNo <= endAnchor) {
      builder.add(pos, pos, anchorGutterMarker);
    }
  }
  return builder.finish();
});

const COMMENT_BUBBLE_SVG =
  '<svg viewBox="0 0 1024 1024" aria-hidden="true" focusable="false">'
  + '<path d="M511.402 962.766c-29.68 0-57.568-11.561-78.549-32.543L327.52 824.889H142.769C98.238 824.889 62 788.65 62 744.119V144.12c0-44.531 36.238-80.769 80.769-80.769H881.23c44.531 0 80.77 36.238 80.77 80.769v599.999c0 44.531-36.238 80.77-80.77 80.77H695.285L589.952 930.223c-20.981 20.982-48.869 32.543-78.55 32.543zM142.769 132.582c-6.366 0-11.538 5.172-11.538 11.538v599.999c0 6.367 5.172 11.539 11.538 11.539h217.304l13.736 17.623 107.993 107.994c15.82 15.797 43.382 15.797 59.202 0l111.34-112.32 10.389-13.297H881.23c6.367 0 11.539-5.172 11.539-11.539V144.12c0-6.366-5.172-11.538-11.539-11.538H142.769z" fill="currentColor" />'
  + '<path d="M696.615 378.45H304.308c-19.122 0-34.615-15.494-34.615-34.615 0-19.122 15.494-34.616 34.615-34.616h392.308c19.122 0 34.615 15.494 34.615 34.616-0.001 19.122-15.494 34.615-34.616 34.615zM558.154 571.043H304.308c-19.122 0-34.615-15.494-34.615-34.615s15.494-34.615 34.615-34.615h253.847c19.121 0 34.615 15.494 34.615 34.615s-15.495 34.615-34.616 34.615z" fill="currentColor" />'
  + '</svg>';

class CommentActionMarker extends GutterMarker {
  readonly lineNo: number;
  readonly existingRange: LineCommentRange | null;
  constructor(
    lineNo: number,
    existingRange: LineCommentRange | null,
  ) {
    super();
    this.lineNo = lineNo;
    this.existingRange = existingRange;
  }

  eq(other: CommentActionMarker): boolean {
    return (
      this.lineNo === other.lineNo
      && this.existingRange?.start === other.existingRange?.start
      && this.existingRange?.end === other.existingRange?.end
    );
  }

  toDOM(): HTMLElement {
    const button = document.createElement('button');
    button.type = 'button';
    if (this.existingRange) {
      const targetRange = this.existingRange;
      button.className = 'code-comment-mark';
      button.dataset.testid = 'code-comment-mark';
      button.title = t('filePreview.lineCommentOpen');
      button.setAttribute('aria-label', t('filePreview.lineCommentOpen'));
      button.innerHTML = COMMENT_BUBBLE_SVG;
      button.addEventListener('click', event => {
        event.stopPropagation();
        emit('line-comment', targetRange);
      });
    } else {
      button.className = 'code-line-add';
      button.dataset.testid = 'code-line-add';
      const label = t('filePreview.lineCommentAddTrigger', {line: this.lineNo});
      button.title = label;
      button.setAttribute('aria-label', label);
      button.textContent = '+';
      button.addEventListener('mousedown', event => event.preventDefault());
      button.addEventListener('click', event => {
        event.stopPropagation();
        openCommentAtLine(this.lineNo);
      });
    }
    return button;
  }
}

const commentGutterExtension = gutter({
  class: 'cm-comment-gutter',
  lineMarker(view, line) {
    const lineNo = view.state.doc.lineAt(line.from).number;
    const existing = view.state.field(visualStateField).rangeByStart.get(lineNo) ?? null;
    return new CommentActionMarker(lineNo, existing);
  },
  lineMarkerChange(update) {
    return update.docChanged || update.transactions.some(tr => tr.effects.some(e => e.is(setVisualStateEffect)));
  },
});

// ==================== 页内搜索面板（Ctrl/⌘+F） ====================

const MAX_SEARCH_COUNT = 999;

const countSearchMatches = (state: EditorState, query: SearchQuery): { current: number; total: number; capped: boolean } => {
  if (!query.valid || !query.search) return {current: 0, total: 0, capped: false};
  const {from, to} = state.selection.main;
  const cursor = query.getCursor(state.doc);
  let total = 0;
  let current = 0;
  let capped = false;
  for (let next = cursor.next(); !next.done; next = cursor.next()) {
    total++;
    if (next.value.from === from && next.value.to === to) current = total;
    if (total > MAX_SEARCH_COUNT) {
      capped = true;
      break;
    }
  }
  return {current, total: capped ? MAX_SEARCH_COUNT : total, capped};
};

/** 输入关键字时自动跳到距当前位置最近的匹配项，同时保持搜索框焦点不丢失。 */
const jumpToNearestMatch = (view: EditorView, query: SearchQuery): void => {
  if (!query.valid || !query.search) return;
  const doc = view.state.doc;
  const anchor = view.state.selection.main.from;
  let cursor = query.getCursor(doc, anchor);
  let hit = cursor.next();
  if (hit.done && anchor > 0) {
    cursor = query.getCursor(doc, 0, anchor);
    hit = cursor.next();
  }
  if (hit.done) return;
  const sel = EditorSelection.single(hit.value.from, hit.value.to);
  view.dispatch({
    selection: sel,
    effects: EditorView.scrollIntoView(sel.main, {y: 'center'}),
    userEvent: 'select.search',
  });
};

const createCodeSearchPanel = (view: EditorView): Panel => {
  let currentQuery = getSearchQuery(view.state);

  const input = document.createElement('input');
  input.type = 'text';
  input.className = 'cm-textfield';
  input.name = 'search';
  input.value = currentQuery.search;
  input.placeholder = t('filePreview.searchPlaceholder');
  input.setAttribute('aria-label', t('filePreview.searchPlaceholder'));
  input.setAttribute('main-field', 'true');

  const countEl = document.createElement('span');
  countEl.className = 'cm-search-count';

  const makeBtn = (name: string, text: string, title: string, onClick: () => void): HTMLButtonElement => {
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'cm-button';
    btn.name = name;
    btn.textContent = text;
    btn.title = title;
    btn.setAttribute('aria-label', title);
    btn.addEventListener('click', onClick);
    return btn;
  };

  let caseSensitive = currentQuery.caseSensitive;
  let wholeWord = currentQuery.wholeWord;
  let regexp = currentQuery.regexp;

  const prevBtn = makeBtn('prev', '↑', t('filePreview.searchPrev'), () => {
    findPrevious(view);
  });
  const nextBtn = makeBtn('next', '↓', t('filePreview.searchNext'), () => {
    findNext(view);
  });

  const commit = (jump: boolean): void => {
    const nextQuery = new SearchQuery({
      search: input.value,
      caseSensitive,
      wholeWord,
      regexp,
    });
    if (!nextQuery.eq(currentQuery)) {
      currentQuery = nextQuery;
      view.dispatch({effects: setSearchQuery.of(nextQuery)});
      if (jump) jumpToNearestMatch(view, nextQuery);
    }
  };

  const caseBtn = makeBtn('case', 'Aa', t('filePreview.searchCase'), () => {
    caseSensitive = !caseSensitive;
    syncToggleStates();
    commit(true);
  });
  const wordBtn = makeBtn('word', 'ab', t('filePreview.searchWord'), () => {
    wholeWord = !wholeWord;
    syncToggleStates();
    commit(true);
  });
  const regexBtn = makeBtn('regexp', '.*', t('filePreview.searchRegex'), () => {
    regexp = !regexp;
    syncToggleStates();
    commit(true);
  });
  const closeBtn = makeBtn('close', '×', t('filePreview.searchClose'), () => {
    closeSearchPanel(view);
    view.focus();
  });

  const syncToggleStates = (): void => {
    caseBtn.classList.toggle('is-active', caseSensitive);
    caseBtn.setAttribute('aria-pressed', String(caseSensitive));
    wordBtn.classList.toggle('is-active', wholeWord);
    wordBtn.setAttribute('aria-pressed', String(wholeWord));
    regexBtn.classList.toggle('is-active', regexp);
    regexBtn.setAttribute('aria-pressed', String(regexp));
  };

  const syncCount = (state: EditorState): void => {
    const q = getSearchQuery(state);
    if (!q.search) {
      countEl.textContent = '';
      countEl.classList.remove('is-empty');
      prevBtn.disabled = true;
      nextBtn.disabled = true;
      return;
    }
    const {current, total, capped} = countSearchMatches(state, q);
    const totalText = capped ? `${MAX_SEARCH_COUNT}+` : String(total);
    countEl.textContent = total === 0 ? t('filePreview.searchNoMatch') : `${current || 1} / ${totalText}`;
    countEl.classList.toggle('is-empty', total === 0);
    prevBtn.disabled = total === 0;
    nextBtn.disabled = total === 0;
  };

  input.addEventListener('input', () => commit(true));
  input.addEventListener('keydown', event => {
    if (event.key === 'Enter') {
      event.preventDefault();
      if (event.shiftKey) findPrevious(view);
      else findNext(view);
    } else if (event.key === 'Escape') {
      event.preventDefault();
      closeSearchPanel(view);
      view.focus();
    } else if (event.key === 'F3') {
      event.preventDefault();
      if (event.shiftKey) findPrevious(view);
      else findNext(view);
    }
  });

  const dom = document.createElement('div');
  dom.className = 'cm-search';
  dom.append(input, countEl, prevBtn, nextBtn, caseBtn, wordBtn, regexBtn, closeBtn);

  syncToggleStates();
  syncCount(view.state);

  return {
    dom,
    top: true,
    mount() {
      input.focus();
      input.select();
    },
    update(update: ViewUpdate) {
      const q = getSearchQuery(update.state);
      if (!q.eq(currentQuery)) {
        currentQuery = q;
        if (input.value !== q.search) input.value = q.search;
        caseSensitive = q.caseSensitive;
        wholeWord = q.wholeWord;
        regexp = q.regexp;
        syncToggleStates();
      }
      if (update.docChanged || update.selectionSet || update.transactions.some(tr => tr.effects.some(e => e.is(setSearchQuery)))) {
        syncCount(update.state);
      }
    },
  };
};

// ==================== EditorView 生命周期与交互 ====================

const themeCompartment = new Compartment();
const languageCompartment = new Compartment();

let viewRef: EditorView | null = null;
let languageLoadSeq = 0;
let lastActiveId = '';
/** 已经定位过的请求序号：后台刷新换掉内容，不能把用户又拽回那一行。 */
let revealedSeq = 0;
let flashTimer: ReturnType<typeof setTimeout> | undefined;

const resolveRangeForLine = (line: number): { range: LineCommentRange; selectionText: string } => {
  const view = viewRef;
  if (!view) return {range: {start: line, end: line}, selectionText: ''};
  const sel = view.state.selection.main;
  if (!sel.empty) {
    const doc = view.state.doc;
    const start = doc.lineAt(sel.from).number;
    // 选区正好停在某行行首（列 0）时，不含该空尾行。
    const endLineObj = doc.lineAt(sel.to);
    const end = sel.to === endLineObj.from && endLineObj.number > start
      ? endLineObj.number - 1
      : endLineObj.number;
    if (line >= start && line <= end) {
      return {
        range: {start, end},
        selectionText: view.state.sliceDoc(sel.from, sel.to),
      };
    }
  }
  return {range: {start: line, end: line}, selectionText: ''};
};

const openCommentAtLine = (line: number): void => {
  emit('line-comment', resolveRangeForLine(line).range);
};

const handleLineContextMenu = (line: number, event: MouseEvent): void => {
  // 选区原文一并抛出：行菜单的「问 AI」要解释选中的那一段，而不是整行。
  const {range, selectionText} = resolveRangeForLine(line);
  emit('line-menu', {
    line,
    range,
    x: event.clientX,
    y: event.clientY,
    selectionText,
  });
};

const dispatchVisualState = (): void => {
  if (!viewRef) return;
  viewRef.dispatch({
    effects: setVisualStateEffect.of({
      persistentRange: persistentRange.value,
      flashRange: flashRange.value,
      commentedLines: commentedLineSet.value,
      rangeByStart: rangeByStart.value,
      editingComment: props.editingComment,
    }),
  });
};

/**
 * 把视图滚到 anchor 指定的行或行区间：带区间的来源跳转保持浅色常亮，其余短暂闪烁提示。
 */
const revealAnchorLine = (attempt = 0): void => {
  const anchor = active.value?.lineAnchor;
  const view = viewRef;
  if (!anchor || !view) return;
  const scroller = view.scrollDOM;
  if (scroller.clientHeight <= 0 && attempt < 10) {
    requestAnimationFrame(() => revealAnchorLine(attempt + 1));
    return;
  }
  const total = view.state.doc.lines;
  if (anchor.line < 1 || anchor.line > total) return;

  const start = anchor.line;
  const end = anchor.endLine && anchor.endLine >= start ? Math.min(anchor.endLine, total) : start;
  const startLine = view.state.doc.line(start);
  const endLine = view.state.doc.line(end);
  const estRangeHeight = (end - start + 1) * (view.defaultLineHeight || 21);
  // 交由 CodeMirror 原生 scrollIntoView 测量并滚动，避免虚拟滚动未测量行的高度估算偏移。
  const scrollEffect = estRangeHeight <= scroller.clientHeight * 0.75
    ? EditorView.scrollIntoView(EditorSelection.range(startLine.from, endLine.to), {y: 'center'})
    : EditorView.scrollIntoView(startLine.from, {y: 'start', yMargin: Math.round(scroller.clientHeight / 4)});
  view.dispatch({effects: scrollEffect});

  clearTimeout(flashTimer);
  flashTimer = undefined;
  if (anchor.source && end > start) {
    // 带区间的来源跳转已由 persistentRange 常亮指示，不再叠加短暂闪烁。
    flashRange.value = null;
    dispatchVisualState();
    return;
  }
  flashRange.value = {start, end};
  dispatchVisualState();
  flashTimer = setTimeout(() => {
    flashTimer = undefined;
    flashRange.value = null;
    dispatchVisualState();
  }, 1800);
};

const revealIfReady = (): void => {
  const anchor = active.value?.lineAnchor;
  const seq = anchor?.seq;
  if (!anchor || !seq || seq === revealedSeq || !viewRef || !docContent.value) return;
  // 仅当文档已同步为当前文件内容且目标行在有效范围内时才消费本次定位序号，防止旧文档或未刷新完的旧缓存吞掉跳转。
  if (viewRef.state.doc.length === 0 || viewRef.state.doc.toString() !== docContent.value) return;
  if (anchor.line < 1 || anchor.line > viewRef.state.doc.lines) return;
  revealedSeq = seq;
  revealAnchorLine();
};

const syncLanguage = async (name: string): Promise<void> => {
  const seq = ++languageLoadSeq;
  const lang = name ? await loadCodeMirrorLanguage(name) : null;
  if (seq !== languageLoadSeq || !viewRef) return;
  viewRef.dispatch({
    effects: languageCompartment.reconfigure(lang ?? []),
  });
};

const syncDocument = (): void => {
  if (!viewRef) return;
  const text = docContent.value;
  const currentKey = activeDocKey.value;
  const sameDoc = currentKey === lastActiveId;
  lastActiveId = currentKey;

  const keepScrollTop = sameDoc ? viewRef.scrollDOM.scrollTop : 0;
  const currentDoc = viewRef.state.doc.toString();
  if (currentDoc !== text) {
    viewRef.dispatch({
      changes: {from: 0, to: currentDoc.length, insert: text},
    });
  }
  if (!sameDoc) {
    clearTimeout(flashTimer);
    flashTimer = undefined;
    flashRange.value = null;
  }
  dispatchVisualState();
  void nextTick(() => {
    if (viewRef && sameDoc && !active.value?.lineAnchor) {
      viewRef.scrollDOM.scrollTop = keepScrollTop;
    } else if (viewRef && !sameDoc && !active.value?.lineAnchor) {
      viewRef.scrollDOM.scrollTop = 0;
    }
    revealIfReady();
  });
};

const handleGlobalKeydown = (event: KeyboardEvent): void => {
  const view = viewRef;
  const host = hostRef.value;
  if (!view || !host || host.offsetParent === null) return;
  const target = event.target instanceof Element ? event.target : null;
  const inPreviewPanel = !!target?.closest('.file-preview-panel') || target === document.body;
  if (!inPreviewPanel) return;

  if ((event.ctrlKey || event.metaKey) && !event.altKey && event.key.toLowerCase() === 'f') {
    event.preventDefault();
    openSearchPanel(view);
    return;
  }
  if (event.key === 'F3') {
    event.preventDefault();
    if (event.shiftKey) findPrevious(view);
    else findNext(view);
  }
};

onMounted(() => {
  if (!hostRef.value) return;
  const state = EditorState.create({
    doc: docContent.value,
    extensions: [
      EditorState.readOnly.of(true),
      EditorState.tabSize.of(4),
      lineNumbers(),
      foldGutter({openText: '▾', closedText: '▸'}),
      commentGutterExtension,
      gutterLineClassExtension,
      bracketMatching(),
      highlightSelectionMatches({highlightWordAroundCursor: true}),
      search({
        top: true,
        createPanel: createCodeSearchPanel,
        scrollToMatch: range => EditorView.scrollIntoView(range, {y: 'center'}),
      }),
      keymap.of([...searchKeymap, ...foldKeymap, ...defaultKeymap]),
      visualStateField,
      previewDecorationsField,
      themeCompartment.of(buildCodeMirrorTheme(props.isDark)),
      languageCompartment.of([]),
      EditorView.domEventHandlers({
        contextmenu(event, view) {
          const target = event.target instanceof Element ? event.target : null;
          if (target?.closest('.cm-inline-comment-widget') || target?.closest('.cm-search')) {
            return false;
          }
          const pos = view.posAtCoords({x: event.clientX, y: event.clientY});
          if (pos == null) return false;
          event.preventDefault();
          event.stopPropagation();
          const lineNo = view.state.doc.lineAt(pos).number;
          handleLineContextMenu(lineNo, event);
          return true;
        },
      }),
    ],
  });

  viewRef = new EditorView({
    state,
    parent: hostRef.value,
  });

  window.addEventListener('keydown', handleGlobalKeydown);
  lastActiveId = activeDocKey.value;
  dispatchVisualState();
  void syncLanguage(fileName.value);
  void nextTick(() => revealIfReady());
});

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleGlobalKeydown);
  clearTimeout(flashTimer);
  viewRef?.destroy();
  viewRef = null;
});

watch([docContent, activeDocKey], () => syncDocument());
watch(fileName, name => void syncLanguage(name));
watch(() => props.isDark, dark => {
  viewRef?.dispatch({
    effects: themeCompartment.reconfigure(buildCodeMirrorTheme(dark)),
  });
});
watch([persistentRange, commentedLineSet, rangeByStart, () => props.editingComment], () => {
  dispatchVisualState();
}, {deep: true});
watch(() => active.value?.lineAnchor?.seq, () => revealIfReady(), {flush: 'post'});
</script>

<template>
  <div class="code-preview-root" role="tabpanel" :aria-label="t('filePreview.codeAria')">
    <div v-show="!!content" ref="hostRef" class="code-cm-host" />
    <div v-if="!content" class="code-empty" role="status">{{ t('filePreview.noContent') }}</div>
  </div>
</template>

<style scoped>
.code-preview-root {
  height: 100%;
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}
.code-cm-host {
  flex: 1 1 0%;
  min-height: 0;
  overflow: hidden;
}
.code-empty {
  padding: 16px;
  font-size: 13px;
  color: var(--lx-preview-muted);
  opacity: .75;
}

/* 评论标记沟槽：每行占位一致，已有评论出气泡，其余行悬停出 `+` */
.code-cm-host :deep(.cm-comment-gutter) {
  width: 22px;
}
.code-cm-host :deep(.cm-comment-gutter .cm-gutterElement) {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 0;
}
.code-cm-host :deep(.code-comment-mark) {
  display: inline-flex;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--lx-info);
  line-height: 0;
  cursor: pointer;
  transition: opacity 150ms;
}
.code-cm-host :deep(.code-comment-mark:hover) { opacity: .72; }
.code-cm-host :deep(.code-comment-mark:focus-visible) {
  outline: 2px solid var(--lx-info);
  outline-offset: 1px;
  border-radius: 3px;
}
.code-cm-host :deep(.code-comment-mark svg) { width: 13px; height: 13px; }
.code-cm-host :deep(.code-line-add) {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  padding: 0;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--lx-preview-muted);
  font-family: system-ui, -apple-system, sans-serif;
  font-size: 14px;
  font-weight: 500;
  line-height: 1;
  opacity: 0;
  cursor: pointer;
}
.code-cm-host :deep(.cm-comment-gutter .cm-gutterElement:hover .code-line-add),
.code-cm-host :deep(.code-line-add:focus-visible) {
  opacity: 1;
}
.code-cm-host :deep(.code-line-add:hover) {
  background: var(--lx-preview-tab);
  color: var(--lx-preview-ink);
}
.code-cm-host :deep(.code-line-add:focus-visible) {
  outline: 2px solid var(--lx-preview-focus);
  outline-offset: 1px;
}

/* 链接/评论区间跳转常亮：浅色下只比纯白略微凸显，深色下同步轻提底色，不干扰语法着色。 */
.code-cm-host :deep(.cm-anchor-range-line) {
  background-color: color-mix(in srgb, var(--lx-preview-tab) 80%, transparent);
}
.code-cm-host :deep(.cm-lineNumbers .cm-gutterElement.cm-gutter-anchor-range) {
  opacity: .75;
}
/* 单行定位短暂提示 */
.code-cm-host :deep(.cm-flash-line) {
  background-color: color-mix(in srgb, var(--lx-info) 18%, transparent);
}
/* 正在编辑评论的行区间 */
.code-cm-host :deep(.cm-editing-line) {
  background-color: color-mix(in srgb, var(--lx-info) 12%, transparent);
}
/* 有评论的行点亮行号 */
.code-cm-host :deep(.cm-lineNumbers .cm-gutterElement.cm-gutter-commented) {
  color: var(--lx-info);
  opacity: 1;
  font-weight: 600;
}

/* 内联评论卡片容器：覆盖原粘性左偏，贴合 CodeMirror 正文左缘 */
.code-cm-host :deep(.cm-inline-comment-widget) {
  white-space: normal;
}
.code-cm-host :deep(.cm-inline-comment-widget .code-inline-comment-slot) {
  padding: 6px 16px 10px 8px;
}
</style>
