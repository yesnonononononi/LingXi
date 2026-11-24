<script setup lang="ts">
import {computed, nextTick, onBeforeUnmount, onMounted, ref, useCssModule, watch} from 'vue';
import Moveable from 'moveable';
import {t} from './i18n';
import LxSelect from './lxSelect';
import type {SelectOption} from './uiTypes';
import {
  applyDesignTweakToDocument,
  buildDesignAiPrompt,
  buildDesignAnimationCss,
  buildDesignCommentsAiPrompt,
  buildDesignHandoffPrompt,
  buildDesignVariantPaths,
  buildDesignVariantsPrompt,
  DESIGN_AI_SUGGESTIONS,
  DESIGN_ANIMATION_PRESETS,
  DESIGN_ANIMATION_STYLE_ID,
  DESIGN_QUICK_BLOCKS,
  DESIGN_STARTER_TEMPLATES,
  type DesignAnimationPreset,
  type DesignBreadcrumbNode,
  type DesignOutlineNode,
  type DesignQuickBlock,
  type DesignStarterTemplate,
  type DesignTweakVar,
  collectDesignOutlineNodes,
  extractDesignSystemTokens,
  extractElementStyleSummary,
  parseDesignTweakVars,
  resolveAnimationCssValue,
  resolveElementBreadcrumb,
  resolveElementLabel,
  resolveElementSelector,
} from './designCanvasHelpers';
import {buildDesignDocumentPath, useDesignDocument} from './useDesignDocument';
import {type DesignVersionEntry, useDesignVersions} from './useDesignVersions';
import {useDesignComments} from './useDesignComments';
import DesignVersionPanel from './DesignVersionPanel.vue';
import DesignCommentLayer from './DesignCommentLayer.vue';
import DesignTweakPanel from './DesignTweakPanel.vue';
import DesignVariantsModal from './DesignVariantsModal.vue';
import DesignOutlinePanel from './DesignOutlinePanel.vue';
import {hostContext} from '../host';

/** 项目设计令牌 CSS 原文：渲染算法与令牌都归宿主唯一一份，插件只取文本，不 import 宿主源码。 */
let projectTokensCache = '';

function projectTokensRaw(): string {
  // 模块加载期还不能取：ctx 在 activate 时才绑定，这里必须惰性读取
  if (!projectTokensCache) projectTokensCache = hostContext().theme.getTokensCss();
  return projectTokensCache;
}

/**
 * 设计画布：在 iframe 里渲染用户的设计稿，并提供选中 / 拖动 / 改样式等编辑能力。
 *
 * 组件里出现的字面色值分两类，都不能换成 --lx-* 令牌：
 * 1) `applyStyle(...)` / `fillStyle` 这类写进设计稿的真实值 —— 那是用户文件的内容；
 * 2) 画布选择框、标注虚线这类"编辑器自身绘制"的颜色 —— 画在 iframe 文档上，那里没有
 *    应用主题的作用域（`--lx-*` 在 iframe 内解析不到）。
 */
const props = defineProps<{
  active?: boolean;
  initialContent?: string;
  initialFileName?: string;
  /** 原型落盘所在会话；未传入时由 ensureSession 按需创建真实会话。 */
  sessionId?: string | number | null;
  /** 按需创建并绑定持久化会话（不构建本地临时 ID）。 */
  ensureSession?: (titleSeed?: string) => Promise<string | null | undefined>;
}>();

const emit = defineEmits<{
  (e: 'sendToChat', payload: { prompt: string; files?: File[]; autoSend?: boolean }): void;
}>();

const containerRef = ref<HTMLElement | null>(null);
const insertTriggerRef = ref<HTMLButtonElement | null>(null);
const exportTriggerRef = ref<HTMLButtonElement | null>(null);
const insertMenuRef = ref<HTMLElement | null>(null);
const exportMenuRef = ref<HTMLElement | null>(null);
const insertMenuStyle = ref<Record<string, string>>({});
const exportMenuStyle = ref<Record<string, string>>({});
const iframeRef = ref<HTMLIFrameElement | null>(null);
const fileInputRef = ref<HTMLInputElement | null>(null);

let moveableInstance: Moveable | null = null;
let hoverBoxEl: HTMLElement | null = null;
let breadcrumbNodes: HTMLElement[] = [];

export type CanvasMode = 'design' | 'interactive';
const canvasMode = ref<CanvasMode>('design');
const isCodeView = ref(false);
const codeDraft = ref('');

const selectedInfo = ref<string>('未选中元素（点击 iframe 内任意组件进行设计）');
const isSelected = ref(false);
const selectedElement = ref<HTMLElement | null>(null);
const isEditingText = ref(false);
const breadcrumb = ref<DesignBreadcrumbNode[]>([]);

const loadedFileName = ref<string>('');
const isFileLoaded = ref(false);
const isDraggingOver = ref(false);
const currentViewportWidth = ref<string>('100%');
const isCompareViewports = ref(false);
const compareHtmlSnapshot = ref('');
const canvasZoom = ref<number>(1);

const showPasteModal = ref(false);
const pasteHtmlDraft = ref('');
const showInsertMenu = ref(false);
const aiInstruction = ref('');
const attachCanvasSnapshot = ref(true);
const copyFeedback = ref(false);

// 撤销 / 重做快照栈
const undoStack = ref<string[]>([]);
const redoStack = ref<string[]>([]);
const MAX_HISTORY = 30;

/** Agent 改写后按选择器恢复选中，避免每轮都要重新点选。 */
let pendingReselector = '';
const agentUpdatedFlash = ref(false);
const activeDrawer = ref<'none' | 'outline' | 'versions' | 'comments' | 'tweaks'>('none');
const outlineNodes = ref<DesignOutlineNode[]>([]);
let outlineElements: HTMLElement[] = [];
const tweakVars = ref<DesignTweakVar[]>([]);
const tweakValues = ref<Record<string, string>>({});
const injectProjectTokens = ref(false);
const customTokens = ref('');
const showVariantsModal = ref(false);
const showExportMenu = ref(false);

const canEditDesign = computed(() => isFileLoaded.value && !isCodeView.value && canvasMode.value === 'design');
const canInspectElement = computed(() => canEditDesign.value && !!selectedElement.value);
const isFlexDisplay = computed(() => currentStyles.value.display.includes('flex'));
const isFlexOrGridDisplay = computed(() => isFlexDisplay.value || currentStyles.value.display.includes('grid'));

const canvasToast = ref<{ kind: 'info' | 'error'; message: string } | null>(null);
let canvasToastTimer: number | undefined;

/** `.is-*` 状态类名在 CSS Modules 下是哈希的：拼字符串拿不到，必须按 key 现查。 */
const css = useCssModule();

function resolveStateClass(state: string): string {
  return (css as Record<string, string>)[`is${state.charAt(0).toUpperCase()}${state.slice(1)}`] ?? '';
}

const docStatusStateClass = computed(() => resolveStateClass(agentUpdatedFlash.value ? 'agent' : designDoc.status.value));
const canvasToastStateClass = computed(() => resolveStateClass(canvasToast.value?.kind ?? ''));


const clearCanvasToast = (): void => {
  if (canvasToastTimer !== undefined) {
    window.clearTimeout(canvasToastTimer);
    canvasToastTimer = undefined;
  }
  canvasToast.value = null;
};

const showCanvasToast = (message: string, kind: 'info' | 'error' = 'info', durationMs = 3200): void => {
  clearCanvasToast();
  canvasToast.value = { kind, message };
  canvasToastTimer = window.setTimeout(() => {
    canvasToastTimer = undefined;
    canvasToast.value = null;
  }, durationMs);
};

const FLOATING_THEME_VARS = [
  '--file-bg',
  '--file-muted',
  '--file-line',
  '--file-tab',
  '--file-ink',
  '--file-ink-hover',
  '--file-ink-contrast',
  '--file-focus',
] as const;

const readFloatingThemeVars = (): Record<string, string> => {
  const el = containerRef.value;
  if (!el) return {};
  const computedStyle = window.getComputedStyle(el);
  const vars: Record<string, string> = {
    color: computedStyle.color,
  };
  for (const token of FLOATING_THEME_VARS) {
    const value = computedStyle.getPropertyValue(token).trim();
    if (value) vars[token] = value;
  }
  return vars;
};

const closeFloatingMenus = (): void => {
  showInsertMenu.value = false;
  showExportMenu.value = false;
};

const toggleInsertMenu = (): void => {
  if (!canEditDesign.value) return;
  if (showInsertMenu.value) {
    showInsertMenu.value = false;
    return;
  }
  showExportMenu.value = false;
  const rect = insertTriggerRef.value?.getBoundingClientRect();
  if (!rect) return;
  const menuWidth = 140;
  const left = Math.max(8, Math.min(rect.left, window.innerWidth - menuWidth - 8));
  insertMenuStyle.value = {
    ...readFloatingThemeVars(),
    position: 'fixed',
    top: `${Math.round(rect.bottom + 4)}px`,
    left: `${Math.round(left)}px`,
    minWidth: `${menuWidth}px`,
    maxHeight: `${Math.max(120, Math.round(window.innerHeight - rect.bottom - 12))}px`,
    zIndex: '950',
  };
  showInsertMenu.value = true;
};

const toggleExportMenu = (): void => {
  if (!isFileLoaded.value) return;
  if (showExportMenu.value) {
    showExportMenu.value = false;
    return;
  }
  showInsertMenu.value = false;
  const rect = exportTriggerRef.value?.getBoundingClientRect();
  if (!rect) return;
  const menuWidth = 176;
  const maxLeft = Math.max(8, window.innerWidth - menuWidth - 8);
  const alignedLeft = Math.max(8, Math.min(rect.right - menuWidth, maxLeft));
  exportMenuStyle.value = {
    ...readFloatingThemeVars(),
    position: 'fixed',
    top: `${Math.round(rect.bottom + 4)}px`,
    left: `${Math.round(alignedLeft)}px`,
    minWidth: `${menuWidth}px`,
    maxHeight: `${Math.max(120, Math.round(window.innerHeight - rect.bottom - 12))}px`,
    zIndex: '950',
  };
  showExportMenu.value = true;
};

const handleGlobalPointerDown = (e: PointerEvent): void => {
  if (!showInsertMenu.value && !showExportMenu.value) return;
  const target = e.target as Node | null;
  if (!target) {
    closeFloatingMenus();
    return;
  }
  if (
    insertTriggerRef.value?.contains(target) ||
    exportTriggerRef.value?.contains(target) ||
    insertMenuRef.value?.contains(target) ||
    exportMenuRef.value?.contains(target)
  ) {
    return;
  }
  closeFloatingMenus();
};

const versionMgr = useDesignVersions();
const commentMgr = useDesignComments();

const refreshOutline = (): void => {
  const body = iframeRef.value?.contentDocument?.body;
  if (!body) {
    outlineNodes.value = [];
    outlineElements = [];
    return;
  }
  const collected = collectDesignOutlineNodes(body);
  outlineNodes.value = collected.nodes;
  outlineElements = collected.elements as HTMLElement[];
};

const syncCompareSnapshot = (): void => {
  if (!isCompareViewports.value || !isFileLoaded.value) return;
  compareHtmlSnapshot.value = isCodeView.value ? codeDraft.value : serializeDocumentHtml();
};

const toggleCompareViewports = (): void => {
  isCompareViewports.value = !isCompareViewports.value;
  if (isCompareViewports.value) {
    syncCompareSnapshot();
  }
};

const selectViewportWidth = (width: string): void => {
  isCompareViewports.value = false;
  currentViewportWidth.value = width;
};

const toggleDrawer = (drawer: 'outline' | 'versions' | 'comments' | 'tweaks'): void => {
  if (activeDrawer.value === drawer) {
    activeDrawer.value = 'none';
    commentMgr.commentMode.value = false;
    return;
  }
  activeDrawer.value = drawer;
  commentMgr.commentMode.value = drawer === 'comments';
  if (drawer === 'outline') {
    refreshOutline();
  }
};

const designDoc = useDesignDocument({
  sessionId: computed(() => props.sessionId),
  ensureSession: props.ensureSession,
  onExternalChange: content => {
    pendingReselector = selectedElement.value ? resolveElementSelector(selectedElement.value) : '';
    parseAndMountHtml(content, loadedFileName.value || 'design-prototype.html', true);
    versionMgr.recordVersion(content, 'ai');
    if (activeDrawer.value === 'outline') nextTick(refreshOutline);
    if (isCompareViewports.value) compareHtmlSnapshot.value = content;
    agentUpdatedFlash.value = true;
    setTimeout(() => { agentUpdatedFlash.value = false; }, 2400);
  },
});

const effectiveSessionId = computed(() => props.sessionId || designDoc.activeSessionId.value || null);

const docStatusLabel = computed(() => {
  if (agentUpdatedFlash.value) return 'AI 已更新';
  switch (designDoc.status.value) {
    case 'saving':
      return '保存中…';
    case 'dirty':
      return '未保存';
    case 'error':
      return '保存失败';
    case 'saved':
      return '已同步';
    default:
      return '未落盘';
  }
});

const docStatusTitle = computed(() => {
  if (designDoc.error.value) return designDoc.error.value;
  if (designDoc.boundPath.value) return designDoc.boundPath.value;
  return '尚未保存到工作区 .lingxi/design/';
});

const liveStatusText = computed(() => {
  if (canvasToast.value) return canvasToast.value.message;
  if (agentUpdatedFlash.value) return 'AI 已更新画布';
  return '';
});

const cleanCloneBody = (doc: Document): HTMLElement => {
  const cloned = doc.body.cloneNode(true) as HTMLElement;
  cloned.querySelectorAll('.moveable-control-box, [data-lx-hover-box]').forEach(el => el.remove());
  return cloned;
};

const serializeDocumentHtml = (): string => {
  const doc = iframeRef.value?.contentDocument;
  if (!doc) return '';
  const cloned = doc.documentElement.cloneNode(true) as HTMLElement;
  cloned.querySelectorAll('.moveable-control-box, [data-lx-hover-box]').forEach(el => el.remove());
  return `<!DOCTYPE html>\n${cloned.outerHTML}`;
};

const recordSnapshot = (): void => {
  const doc = iframeRef.value?.contentDocument;
  if (!doc?.body) return;
  const cloned = cleanCloneBody(doc);
  undoStack.value.push(cloned.innerHTML);
  if (undoStack.value.length > MAX_HISTORY) {
    undoStack.value.shift();
  }
  redoStack.value = [];
  designDoc.markDirty();
  if (activeDrawer.value === 'outline') nextTick(refreshOutline);
  if (isCompareViewports.value) nextTick(syncCompareSnapshot);
};

const clearSelectionState = (hint?: string): void => {
  selectedElement.value = null;
  isSelected.value = false;
  breadcrumb.value = [];
  breadcrumbNodes = [];
  selectedInfo.value = hint || t('designPreview.modeDesignHint') || '点击组件可选中拖拽、调整尺寸、改样式与删除';
  if (moveableInstance) {
    moveableInstance.target = [];
    moveableInstance.updateRect();
  }
};

const undo = (): void => {
  if (undoStack.value.length === 0) return;
  const doc = iframeRef.value?.contentDocument;
  if (!doc?.body) return;

  const currentCloned = cleanCloneBody(doc);
  redoStack.value.push(currentCloned.innerHTML);

  const previousHtml = undoStack.value.pop()!;
  doc.body.innerHTML = previousHtml;
  clearSelectionState();
  syncMoveableGuidelines(doc);
};

const redo = (): void => {
  if (redoStack.value.length === 0) return;
  const doc = iframeRef.value?.contentDocument;
  if (!doc?.body) return;

  const currentCloned = cleanCloneBody(doc);
  undoStack.value.push(currentCloned.innerHTML);

  const nextHtml = redoStack.value.pop()!;
  doc.body.innerHTML = nextHtml;
  clearSelectionState();
  syncMoveableGuidelines(doc);
};

// 模式手动切换：设计模式 ⇄ 交互模式
const setCanvasMode = (mode: CanvasMode): void => {
  closeFloatingMenus();
  isCodeView.value = false;
  if (canvasMode.value === mode) return;
  canvasMode.value = mode;

  if (mode === 'interactive') {
    hideHoverBox();
    clearSelectionState(t('designPreview.modeInteractiveHint') || '交互模式：支持正常点击、输入与网页原生交互');
  } else {
    selectedInfo.value = isFileLoaded.value
      ? (t('designPreview.modeDesignHint') || '点击组件可选中拖拽、调整尺寸、改样式与删除')
      : '请先选择 HTML 文件';
  }
};

const toggleCodeView = (): void => {
  if (!isFileLoaded.value) return;
  closeFloatingMenus();
  if (!isCodeView.value) {
    codeDraft.value = serializeDocumentHtml();
    isCodeView.value = true;
  } else {
    isCodeView.value = false;
  }
};

const applyCodeDraft = (): void => {
  if (!codeDraft.value.trim()) return;
  parseAndMountHtml(codeDraft.value, loadedFileName.value || 'design-prototype.html', true);
  designDoc.markDirty();
  isCodeView.value = false;
};

// 提取当前选中元素的实际计算样式
const currentStyles = ref({
  color: '#000000',
  backgroundColor: '#ffffff',
  borderRadius: 0,
  fontSize: 14,
  fontWeight: '400',
  textAlign: 'left',
  padding: 0,
  opacity: 1,
  boxShadow: 'none',
  display: 'block',
  flexDirection: 'row',
  justifyContent: 'flex-start',
  alignItems: 'stretch',
  gap: 0,
  animationPreset: 'none' as DesignAnimationPreset['id'],
  animationDuration: 400,
});

// rgb/rgba 转 hex 辅助函数
const rgbToHex = (color: string): string => {
  if (!color || color === 'transparent' || color.startsWith('rgba(0, 0, 0, 0)')) return '#ffffff';
  if (color.startsWith('#')) return color;
  const match = color.match(/\d+/g);
  if (!match || match.length < 3) return '#ffffff';
  const r = parseInt(match[0]!, 10).toString(16).padStart(2, '0');
  const g = parseInt(match[1]!, 10).toString(16).padStart(2, '0');
  const b = parseInt(match[2]!, 10).toString(16).padStart(2, '0');
  return `#${r}${g}${b}`;
};

const syncElementStyles = (el: HTMLElement) => {
  selectedElement.value = el;
  const iframeDoc = iframeRef.value?.contentDocument;
  const win = iframeDoc?.defaultView || window;
  const computed = win.getComputedStyle(el);

  const rawAnim = el.getAttribute('data-lx-animation') as DesignAnimationPreset['id'] | null;
  const rawDuration = Number(el.getAttribute('data-lx-animation-duration'));

  currentStyles.value = {
    color: rgbToHex(computed.color),
    backgroundColor: rgbToHex(computed.backgroundColor),
    borderRadius: parseInt(computed.borderRadius, 10) || 0,
    fontSize: parseInt(computed.fontSize, 10) || 14,
    fontWeight: computed.fontWeight || '400',
    textAlign: computed.textAlign || 'left',
    padding: parseInt(computed.paddingTop, 10) || 0,
    opacity: Number(parseFloat(computed.opacity || '1').toFixed(2)),
    boxShadow: computed.boxShadow && computed.boxShadow !== 'none' ? computed.boxShadow : 'none',
    display: computed.display || 'block',
    flexDirection: computed.flexDirection || 'row',
    justifyContent: computed.justifyContent || 'flex-start',
    alignItems: computed.alignItems || 'stretch',
    gap: parseInt(computed.gap || computed.rowGap || '0', 10) || 0,
    animationPreset: rawAnim || 'none',
    animationDuration: Number.isFinite(rawDuration) && rawDuration >= 100 ? rawDuration : 400,
  };
};

const ensureAnimationStylesheet = (doc: Document): void => {
  if (!doc.head) return;
  let styleEl = doc.getElementById(DESIGN_ANIMATION_STYLE_ID) as HTMLStyleElement | null;
  if (!styleEl) {
    styleEl = doc.createElement('style');
    styleEl.id = DESIGN_ANIMATION_STYLE_ID;
    styleEl.textContent = buildDesignAnimationCss();
    doc.head.appendChild(styleEl);
  }
};

const applyAnimationPreset = (
  presetId: DesignAnimationPreset['id'],
  durationMs: number = currentStyles.value.animationDuration
): void => {
  const el = selectedElement.value;
  const doc = iframeRef.value?.contentDocument;
  if (!el || !doc) return;

  recordSnapshot();
  currentStyles.value.animationPreset = presetId;
  currentStyles.value.animationDuration = durationMs;

  if (presetId === 'none') {
    el.removeAttribute('data-lx-animation');
    el.removeAttribute('data-lx-animation-duration');
    el.style.removeProperty('animation');
    nextTick(() => moveableInstance?.updateRect());
    return;
  }

  ensureAnimationStylesheet(doc);
  const cssValue = resolveAnimationCssValue(presetId, durationMs);
  el.setAttribute('data-lx-animation', presetId);
  el.setAttribute('data-lx-animation-duration', String(durationMs));
  el.style.setProperty('animation', 'none', 'important');
  void el.offsetWidth;
  el.style.setProperty('animation', cssValue, 'important');
  nextTick(() => moveableInstance?.updateRect());
};

const replaySelectedAnimation = (): void => {
  const el = selectedElement.value;
  const doc = iframeRef.value?.contentDocument;
  if (!el || !doc || currentStyles.value.animationPreset === 'none') return;

  ensureAnimationStylesheet(doc);
  const cssValue = resolveAnimationCssValue(
    currentStyles.value.animationPreset,
    currentStyles.value.animationDuration
  );
  el.style.setProperty('animation', 'none', 'important');
  void el.offsetWidth;
  el.style.setProperty('animation', cssValue, 'important');
};

type StyleKey =
  | 'color'
  | 'backgroundColor'
  | 'borderRadius'
  | 'fontSize'
  | 'fontWeight'
  | 'textAlign'
  | 'padding'
  | 'opacity'
  | 'boxShadow'
  | 'display'
  | 'flexDirection'
  | 'justifyContent'
  | 'alignItems'
  | 'gap';

const applyStyle = (key: StyleKey, val: string | number) => {
  if (!selectedElement.value) return;
  const el = selectedElement.value;
  recordSnapshot();

  if (key === 'borderRadius') {
    el.style.setProperty('border-radius', `${val}px`, 'important');
    currentStyles.value.borderRadius = Number(val);
  } else if (key === 'fontSize') {
    el.style.setProperty('font-size', `${val}px`, 'important');
    el.querySelectorAll<HTMLElement>('h1,h2,h3,h4,h5,h6,p,span,a,button,label,li').forEach(child => {
      child.style.setProperty('font-size', `${val}px`, 'important');
    });
    currentStyles.value.fontSize = Number(val);
  } else if (key === 'fontWeight') {
    el.style.setProperty('font-weight', String(val), 'important');
    currentStyles.value.fontWeight = String(val);
  } else if (key === 'textAlign') {
    el.style.setProperty('text-align', String(val), 'important');
    currentStyles.value.textAlign = String(val);
  } else if (key === 'padding') {
    el.style.setProperty('padding', `${val}px`, 'important');
    currentStyles.value.padding = Number(val);
  } else if (key === 'opacity') {
    el.style.setProperty('opacity', String(val), 'important');
    currentStyles.value.opacity = Number(val);
  } else if (key === 'boxShadow') {
    el.style.setProperty('box-shadow', String(val), 'important');
    currentStyles.value.boxShadow = String(val);
  } else if (key === 'backgroundColor') {
    el.style.setProperty('background-color', String(val), 'important');
    currentStyles.value.backgroundColor = String(val);
  } else if (key === 'color') {
    el.style.setProperty('color', String(val), 'important');
    el.querySelectorAll<HTMLElement>('h1,h2,h3,h4,h5,h6,p,span,a,button,label,li').forEach(child => {
      child.style.setProperty('color', String(val), 'important');
    });
    currentStyles.value.color = String(val);
  } else if (key === 'display') {
    el.style.setProperty('display', String(val), 'important');
    currentStyles.value.display = String(val);
  } else if (key === 'flexDirection') {
    el.style.setProperty('flex-direction', String(val), 'important');
    currentStyles.value.flexDirection = String(val);
  } else if (key === 'justifyContent') {
    el.style.setProperty('justify-content', String(val), 'important');
    currentStyles.value.justifyContent = String(val);
  } else if (key === 'alignItems') {
    el.style.setProperty('align-items', String(val), 'important');
    currentStyles.value.alignItems = String(val);
  } else if (key === 'gap') {
    el.style.setProperty('gap', `${val}px`, 'important');
    currentStyles.value.gap = Number(val);
  }

  nextTick(() => {
    moveableInstance?.updateRect();
  });
};

const isProtectedNode = (el: HTMLElement): boolean => {
  const tag = el.tagName?.toUpperCase();
  if (['HTML', 'BODY', 'HEAD', 'STYLE', 'SCRIPT', 'TITLE', 'META', 'LINK'].includes(tag)) {
    return true;
  }
  return Boolean(
    el.hasAttribute('data-lx-hover-box') ||
    el.closest('.moveable-control-box') ||
    moveableInstance?.isMoveableElement(el)
  );
};

/** 删除当前选中的元素（避开根节点，记录快照，并清理选中状态）。 */
const deleteSelectedElement = (): void => {
  if (canvasMode.value !== 'design') return;
  const el = selectedElement.value;
  if (!el) return;
  if (isProtectedNode(el)) return;

  recordSnapshot();
  el.remove();
  clearSelectionState(t('designPreview.deletedFeedback') || '已删除选中元素');
  const doc = iframeRef.value?.contentDocument;
  if (doc) syncMoveableGuidelines(doc);
};

const duplicateSelectedElement = (): void => {
  if (canvasMode.value !== 'design') return;
  const el = selectedElement.value;
  if (!el || isProtectedNode(el) || !el.parentElement) return;

  recordSnapshot();
  const clone = el.cloneNode(true) as HTMLElement;
  el.parentElement.insertBefore(clone, el.nextSibling);
  const doc = iframeRef.value?.contentDocument;
  if (doc) syncMoveableGuidelines(doc);
  selectElement(clone);
  selectedInfo.value = t('designPreview.duplicatedFeedback') || '已复制选中组件';
};

const isHtmlElementNode = (node: unknown): node is HTMLElement => {
  if (!node || typeof node !== 'object') return false;
  const candidate = node as { nodeType?: number; tagName?: unknown; style?: unknown };
  return candidate.nodeType === 1 && typeof candidate.tagName === 'string' && typeof candidate.style === 'object';
};

const moveSelectedLayer = (direction: 'up' | 'down'): void => {
  if (canvasMode.value !== 'design') return;
  const el = selectedElement.value;
  if (!el || isProtectedNode(el) || !el.parentElement) return;

  const parent = el.parentElement;
  const sibling = direction === 'up' ? el.previousElementSibling : el.nextElementSibling;
  if (!sibling || (isHtmlElementNode(sibling) && isProtectedNode(sibling))) return;

  recordSnapshot();
  if (direction === 'up') {
    parent.insertBefore(el, sibling);
  } else {
    parent.insertBefore(sibling, el);
  }
  nextTick(() => moveableInstance?.updateRect());
};

const insertQuickBlock = (block: DesignQuickBlock): void => {
  const doc = iframeRef.value?.contentDocument;
  if (!doc?.body) return;
  if (canvasMode.value !== 'design') {
    setCanvasMode('design');
  }
  recordSnapshot();

  const temp = doc.createElement('div');
  temp.innerHTML = block.html.trim();
  const inserted = temp.firstElementChild as HTMLElement | null;
  if (!inserted) return;

  const targetContainer =
    selectedElement.value && !['IMG', 'INPUT', 'HR', 'BR', 'BUTTON'].includes(selectedElement.value.tagName)
      ? selectedElement.value
      : doc.body;
  targetContainer.appendChild(inserted);
  showInsertMenu.value = false;
  syncMoveableGuidelines(doc);
  selectElement(inserted);
};

const handleCanvasKeyDown = (e: KeyboardEvent): void => {
  if (e.key === 'Escape' && (showInsertMenu.value || showExportMenu.value)) {
    e.preventDefault();
    closeFloatingMenus();
    return;
  }
  if (isEditingText.value || isCodeView.value) return;

  const target = e.target as HTMLElement | null;
  if (target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.isContentEditable)) {
    return;
  }

  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'z') {
    e.preventDefault();
    if (e.shiftKey) {
      redo();
    } else {
      undo();
    }
    return;
  }

  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'y') {
    e.preventDefault();
    redo();
    return;
  }

  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'd') {
    if (canvasMode.value === 'design' && selectedElement.value) {
      e.preventDefault();
      duplicateSelectedElement();
    }
    return;
  }

  if (canvasMode.value === 'design' && selectedElement.value) {
    if (e.key === 'Delete' || e.key === 'Backspace') {
      e.preventDefault();
      deleteSelectedElement();
      return;
    }
  }

  if (!e.ctrlKey && !e.metaKey && !e.altKey && e.key.toLowerCase() === 'c') {
    if (isFileLoaded.value && canvasMode.value === 'design') {
      e.preventDefault();
      toggleDrawer('comments');
    }
  }
};

const triggerFileInput = () => {
  fileInputRef.value?.click();
};

const syncMoveableGuidelines = (doc: Document) => {
  if (!moveableInstance || !doc.body) return;
  moveableInstance.elementGuidelines = Array.from(doc.body.querySelectorAll('*')).filter(
    node => !(isHtmlElementNode(node) && node.hasAttribute('data-lx-hover-box'))
  );
};

const ensureHoverBox = (doc: Document): HTMLElement => {
  if (hoverBoxEl && doc.body.contains(hoverBoxEl)) {
    return hoverBoxEl;
  }
  const box = doc.createElement('div');
  box.setAttribute('data-lx-hover-box', 'true');
  box.style.position = 'fixed';
  box.style.pointerEvents = 'none';
  box.style.zIndex = '2147483640';
  box.style.border = '1.5px dashed #71717a';
  box.style.background = 'rgba(24, 24, 27, 0.03)';
  box.style.borderRadius = '3px';
  box.style.display = 'none';
  doc.body.appendChild(box);
  hoverBoxEl = box;
  return box;
};

const hideHoverBox = () => {
  if (hoverBoxEl) {
    hoverBoxEl.style.display = 'none';
  }
};

const setupIframeInteraction = (doc: Document) => {
  if (!doc.body) return;

  if (moveableInstance) {
    moveableInstance.destroy();
    moveableInstance = null;
  }
  hoverBoxEl = null;

  moveableInstance = new Moveable(doc.body, {
    target: [],
    container: doc.body,
    draggable: true,
    resizable: true,
    rotatable: true,
    scalable: false,
    warpable: false,
    pinchable: false,
    keepRatio: false,
    origin: true,
    edge: true,
    throttleDrag: 0,
    throttleResize: 0,
    throttleRotate: 0,
    snappable: true,
    snapThreshold: 5,
    isDisplaySnapDigit: true,
    snapGap: true,
    snapDirections: { top: true, left: true, bottom: true, right: true, center: true, middle: true },
    elementSnapDirections: { top: true, left: true, bottom: true, right: true, center: true, middle: true },
    snapContainer: doc.body,
    elementGuidelines: Array.from(doc.body.querySelectorAll('*')),
  });

  moveableInstance.on('dragStart', () => recordSnapshot());
  moveableInstance.on('resizeStart', () => recordSnapshot());
  moveableInstance.on('rotateStart', () => recordSnapshot());

  moveableInstance.on('drag', ({ target, transform }) => {
    target.style.transform = transform;
    updateSelectionInfo(target);
  });

  moveableInstance.on('resize', ({ target, width, height, drag }) => {
    target.style.width = `${width}px`;
    target.style.height = `${height}px`;
    target.style.transform = drag.transform;
    updateSelectionInfo(target);
  });

  moveableInstance.on('rotate', ({ target, transform }) => {
    target.style.transform = transform;
    updateSelectionInfo(target);
  });

  doc.addEventListener('mousemove', (e: MouseEvent) => {
    if (canvasMode.value !== 'design' || isEditingText.value) {
      hideHoverBox();
      return;
    }
    const target = e.target as HTMLElement | null;
    if (
      !target ||
      target === doc.body ||
      target === doc.documentElement ||
      target === selectedElement.value ||
      isProtectedNode(target)
    ) {
      hideHoverBox();
      return;
    }
    const rect = target.getBoundingClientRect();
    if (rect.width <= 0 || rect.height <= 0) {
      hideHoverBox();
      return;
    }
    const box = ensureHoverBox(doc);
    box.style.display = 'block';
    box.style.left = `${rect.left}px`;
    box.style.top = `${rect.top}px`;
    box.style.width = `${rect.width}px`;
    box.style.height = `${rect.height}px`;
  });

  doc.addEventListener('mouseleave', hideHoverBox);

  doc.addEventListener('pointerdown', closeFloatingMenus);

  // 2. 监听点击以选中任意目标元素（交互模式下直接放行原生点击）
  doc.addEventListener('click', (e: MouseEvent) => {
    if (canvasMode.value !== 'design') return;
    if (isEditingText.value) return;
    const target = e.target as HTMLElement;
    if (!target || target === doc.body || target === doc.documentElement) return;
    if (target.closest('.moveable-control-box') || moveableInstance?.isMoveableElement(target)) return;

    e.preventDefault();
    e.stopPropagation();

    hideHoverBox();
    selectElement(target);
  }, true);

  // 3. 监听双击就地文字编辑（交互模式下直接放行）
  doc.addEventListener('dblclick', (e: MouseEvent) => {
    if (canvasMode.value !== 'design') return;
    const target = e.target as HTMLElement;
    if (!target || target === doc.body || target === doc.documentElement) return;
    e.preventDefault();
    e.stopPropagation();
    hideHoverBox();
    startInlineEdit(target);
  }, true);

  // 4. 监听键盘快捷键（删除元素、撤销重做、复制组件）
  doc.addEventListener('keydown', handleCanvasKeyDown);
};

const rebuildBreadcrumbChain = (target: HTMLElement) => {
  const nodes: HTMLElement[] = [];
  let cursor: HTMLElement | null = target;
  let guard = 0;
  while (cursor && guard < 16) {
    guard += 1;
    const tag = cursor.tagName.toLowerCase();
    if (tag === 'html') break;
    nodes.unshift(cursor);
    if (tag === 'body') break;
    cursor = cursor.parentElement;
  }
  breadcrumbNodes = nodes;
  breadcrumb.value = resolveElementBreadcrumb(target);
};

const selectBreadcrumbAt = (index: number): void => {
  const node = breadcrumbNodes[index];
  if (!node) return;
  if (node.tagName.toLowerCase() === 'body') {
    clearSelectionState();
    return;
  }
  selectElement(node);
};

const selectElement = (target: HTMLElement) => {
  if (!moveableInstance) return;
  moveableInstance.target = [target];
  moveableInstance.updateRect();
  updateSelectionInfo(target);
  rebuildBreadcrumbChain(target);
};

const startInlineEdit = (target: HTMLElement) => {
  isEditingText.value = true;
  recordSnapshot();
  target.contentEditable = 'true';
  target.focus();

  const iframeDoc = iframeRef.value?.contentDocument;
  const win = iframeDoc?.defaultView || window;
  const range = docRange(iframeDoc || document, target);
  const sel = win.getSelection();
  sel?.removeAllRanges();
  if (range) sel?.addRange(range);

  if (moveableInstance) {
    moveableInstance.target = [];
  }

  const finishEdit = () => {
    target.contentEditable = 'false';
    isEditingText.value = false;
    target.removeEventListener('blur', finishEdit);
    target.removeEventListener('keydown', onKey);

    if (moveableInstance) {
      moveableInstance.target = [target];
      moveableInstance.updateRect();
      updateSelectionInfo(target);
    }
  };

  const onKey = (ev: KeyboardEvent) => {
    if (ev.key === 'Escape' || (ev.key === 'Enter' && !ev.shiftKey && target.tagName !== 'P')) {
      ev.preventDefault();
      target.blur();
    }
  };

  target.addEventListener('blur', finishEdit);
  target.addEventListener('keydown', onKey);
};

const docRange = (doc: Document, el: HTMLElement) => {
  try {
    const range = doc.createRange();
    range.selectNodeContents(el);
    return range;
  } catch {
    return null;
  }
};

/**
 * 挂载 HTML 到画布。keepHistory 用于同一份原型的重载（源码编辑、Agent 改写）：
 * 保留撤销栈与文件绑定，并把重载前的 body 压栈，让用户能撤回 AI 的改动。
 */
const parseAndMountHtml = (content: string, name: string, keepHistory = false) => {
  if (keepHistory) {
    recordSnapshot();
  } else {
    undoStack.value = [];
    redoStack.value = [];
    designDoc.unbind();
    versionMgr.clearVersions();
    versionMgr.recordVersion(content, 'initial');
    commentMgr.clearComments();
    activeDrawer.value = 'none';
  }
  loadedFileName.value = name;
  isFileLoaded.value = true;
  isCodeView.value = false;
  refreshTweakVars(content);
  selectedElement.value = null;
  isSelected.value = false;
  breadcrumb.value = [];
  breadcrumbNodes = [];
  canvasMode.value = 'design';
  selectedInfo.value = t('designPreview.modeDesignHint') || '点击组件可选中拖拽、调整尺寸、改样式与删除';

  nextTick(() => {
    const iframe = iframeRef.value;
    if (!iframe) return;

    if (moveableInstance) {
      moveableInstance.target = [];
    }

    const doc = iframe.contentDocument || iframe.contentWindow?.document;
    if (!doc) return;

    doc.open();
    doc.write(content);
    doc.close();

    setTimeout(() => {
      setupIframeInteraction(doc);
      if (pendingReselector) {
        let target: HTMLElement | null = null;
        // 选择器由画布生成，Agent 可能改掉对应结构；找不到或不合法都只是不恢复选中。
        try {
          target = doc.querySelector<HTMLElement>(pendingReselector);
        } catch {
          target = null;
        }
        pendingReselector = '';
        if (target) selectElement(target);
      }
    }, 150);
  });
};

const loadTemplate = (tpl: DesignStarterTemplate) => {
  parseAndMountHtml(tpl.html, tpl.fileName);
};

const confirmPasteHtml = () => {
  const raw = pasteHtmlDraft.value.trim();
  if (!raw) return;
  const normalized = /<html[\s>]/i.test(raw)
    ? raw
    : `<!DOCTYPE html><html lang="zh-CN"><head><meta charset="UTF-8"><style>body{font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;margin:0;padding:24px;}</style></head><body>${raw}</body></html>`;
  parseAndMountHtml(normalized, 'pasted-prototype.html');
  pasteHtmlDraft.value = '';
  showPasteModal.value = false;
};

const handleFileChange = (e: Event) => {
  const input = e.target as HTMLInputElement;
  const file = input.files?.[0];
  if (!file) return;

  const reader = new FileReader();
  reader.onload = ev => {
    const content = String(ev.target?.result || '');
    parseAndMountHtml(content, file.name);
  };
  reader.readAsText(file);
  input.value = '';
};

const handleDrop = (e: DragEvent) => {
  isDraggingOver.value = false;
  const file = e.dataTransfer?.files?.[0];
  if (!file) return;
  if (!file.name.endsWith('.html') && !file.name.endsWith('.htm')) return;

  const reader = new FileReader();
  reader.onload = ev => {
    const content = String(ev.target?.result || '');
    parseAndMountHtml(content, file.name);
  };
  reader.readAsText(file);
};

const clearLoadedHtml = () => {
  closeFloatingMenus();
  clearCanvasToast();
  designDoc.unbind();
  versionMgr.clearVersions();
  commentMgr.clearComments();
  activeDrawer.value = 'none';
  isFileLoaded.value = false;
  isCodeView.value = false;
  loadedFileName.value = '';
  clearSelectionState('未加载 HTML 文件');
  undoStack.value = [];
  redoStack.value = [];
  canvasMode.value = 'design';

  if (moveableInstance) {
    moveableInstance.destroy();
    moveableInstance = null;
  }
  hoverBoxEl = null;

  const iframe = iframeRef.value;
  if (iframe) {
    const doc = iframe.contentDocument || iframe.contentWindow?.document;
    if (doc) {
      doc.open();
      doc.write('<html><body></body></html>');
      doc.close();
    }
  }
};

const updateSelectionInfo = (target: HTMLElement | SVGElement | undefined) => {
  if (!isHtmlElementNode(target)) {
    isSelected.value = false;
    selectedElement.value = null;
    breadcrumb.value = [];
    breadcrumbNodes = [];
    if (canvasMode.value === 'interactive') {
      selectedInfo.value = t('designPreview.modeInteractiveHint') || '交互模式：支持正常点击、输入与网页原生交互';
    } else {
      selectedInfo.value = isFileLoaded.value
        ? (t('designPreview.modeDesignHint') || '点击组件可选中拖拽、调整尺寸、改样式与删除')
        : '请先选择 HTML 文件';
    }
    return;
  }
  isSelected.value = true;
  syncElementStyles(target);
  const label = resolveElementLabel(target);
  const rect = target.getBoundingClientRect();
  selectedInfo.value = `<${label}> · ${Math.round(rect.width)} × ${Math.round(rect.height)}`;
};

const copyFullHtml = async () => {
  showExportMenu.value = false;
  const fullHtml = isCodeView.value ? codeDraft.value : serializeDocumentHtml();
  if (!fullHtml) return;
  try {
    await navigator.clipboard.writeText(fullHtml);
    copyFeedback.value = true;
    showCanvasToast(t('designPreview.copiedHtml') || '已复制 HTML', 'info', 2000);
    setTimeout(() => {
      copyFeedback.value = false;
    }, 1600);
  } catch {
    showCanvasToast('复制 HTML 失败，请检查剪贴板权限', 'error', 3000);
  }
};

// 导出调整后的完整 HTML
const exportHtml = () => {
  showExportMenu.value = false;
  const fullHtml = isCodeView.value ? codeDraft.value : serializeDocumentHtml();
  if (!fullHtml) return;
  const blob = new Blob([fullHtml], { type: 'text/html;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = loadedFileName.value ? `modified-${loadedFileName.value}` : 'modified-page.html';
  a.click();
  URL.revokeObjectURL(url);
};

const animationPresetOptions = computed<SelectOption<DesignAnimationPreset['id']>[]>(() =>
  DESIGN_ANIMATION_PRESETS.map(preset => ({
    value: preset.id,
    label: t(preset.labelKey) || preset.id,
  }))
);

const animationDurationOptions: SelectOption<number>[] = [
  { value: 200, label: '0.2s' },
  { value: 400, label: '0.4s' },
  { value: 700, label: '0.7s' },
  { value: 1200, label: '1.2s' },
];

const aiTargetLabel = computed(() => {
  if (selectedElement.value) {
    return `<${resolveElementLabel(selectedElement.value)}>`;
  }
  return loadedFileName.value || '当前画布';
});

/** 把画布写回工作区文件；失败原因显示在浮层提示，不破坏顶部布局与当前选中信息。 */
const saveDesignDocument = async (): Promise<string | null> => {
  const html = isCodeView.value ? codeDraft.value : serializeDocumentHtml();
  if (!html) return null;
  try {
    const savedPath = await designDoc.save(html, loadedFileName.value);
    versionMgr.recordVersion(html, 'manual');
    return savedPath;
  } catch (err) {
    const message = err instanceof Error ? err.message : '保存设计原型失败';
    showCanvasToast(message, 'error', 4500);
    return null;
  }
};

const currentCanvasHtml = computed(() => {
  if (!isFileLoaded.value) return '';
  return isCodeView.value ? codeDraft.value : serializeDocumentHtml();
});

const selectedSelector = computed(() =>
  selectedElement.value ? resolveElementSelector(selectedElement.value) : ''
);

const selectedCommentLabel = computed(() =>
  selectedElement.value ? resolveElementLabel(selectedElement.value) : ''
);

const restoreVersion = (entry: DesignVersionEntry): void => {
  parseAndMountHtml(entry.html, loadedFileName.value || 'design-prototype.html', true);
  versionMgr.recordVersion(entry.html, 'restore');
  designDoc.markDirty();
};

const focusCommentSelector = (selector: string): void => {
  const doc = iframeRef.value?.contentDocument;
  if (!doc) return;
  let target: HTMLElement | null = null;
  try {
    target = doc.querySelector<HTMLElement>(selector);
  } catch {
    target = null;
  }
  if (!target) {
    showCanvasToast('原元素已变更，无法在当前画布定位', 'info', 3000);
    return;
  }
  if (canvasMode.value !== 'design') setCanvasMode('design');
  target.scrollIntoView({ behavior: 'smooth', block: 'center' });
  selectElement(target);
};

const selectOutlineAt = (index: number): void => {
  const target = outlineElements[index];
  if (!target || !target.isConnected) return;
  if (canvasMode.value !== 'design') setCanvasMode('design');
  target.scrollIntoView({ behavior: 'smooth', block: 'center' });
  selectElement(target);
};

const moveOutlineAt = ({ index, direction }: { index: number; direction: 'up' | 'down' }): void => {
  const target = outlineElements[index];
  const parent = target?.parentElement;
  if (!target || !parent || isProtectedNode(target)) return;
  const siblings = Array.from(parent.children).filter(node => !isProtectedNode(node as HTMLElement)) as HTMLElement[];
  const pos = siblings.indexOf(target);
  if (pos < 0) return;
  if (direction === 'up' && pos > 0) {
    recordSnapshot();
    parent.insertBefore(target, siblings[pos - 1]!);
  } else if (direction === 'down' && pos < siblings.length - 1) {
    recordSnapshot();
    const afterNext = siblings[pos + 1]!.nextSibling;
    parent.insertBefore(target, afterNext);
  } else {
    return;
  }
  refreshOutline();
  nextTick(() => moveableInstance?.updateRect());
};

const toggleOutlineVisibilityAt = (index: number): void => {
  const target = outlineElements[index];
  if (!target || isProtectedNode(target)) return;
  recordSnapshot();
  if (target.style.display === 'none') {
    target.style.removeProperty('display');
  } else {
    target.style.setProperty('display', 'none', 'important');
  }
  refreshOutline();
  nextTick(() => moveableInstance?.updateRect());
};

const removeOutlineAt = (index: number): void => {
  const target = outlineElements[index];
  if (!target || isProtectedNode(target)) return;
  recordSnapshot();
  if (selectedElement.value === target) {
    clearSelectionState();
  }
  target.remove();
  refreshOutline();
};

const addSelectedComment = (text: string): void => {
  if (!selectedElement.value) return;
  commentMgr.addComment(selectedSelector.value, selectedCommentLabel.value, text);
};

const activeDesignTokens = computed(() => {
  const parts: string[] = [];
  if (injectProjectTokens.value) {
    const extracted = extractDesignSystemTokens(projectTokensRaw());
    if (extracted) parts.push(extracted);
  }
  if (customTokens.value.trim()) parts.push(customTokens.value.trim());
  return parts.join('\n\n');
});

const variantPaths = computed(() =>
  buildDesignVariantPaths(designDoc.boundPath.value || buildDesignDocumentPath(loadedFileName.value || 'design-prototype.html'))
);

const refreshTweakVars = (html: string): void => {
  const parsed = parseDesignTweakVars(html);
  tweakVars.value = parsed;
  const next: Record<string, string> = {};
  for (const item of parsed) next[item.name] = item.value;
  tweakValues.value = next;
};

const handleUpdateTweak = (name: string, value: string): void => {
  tweakValues.value = { ...tweakValues.value, [name]: value };
  const doc = iframeRef.value?.contentDocument;
  if (doc) {
    applyDesignTweakToDocument(doc, tweakValues.value);
    designDoc.markDirty();
  }
};

const askAiExposeTweaks = (): void => {
  void sendDesignPrompt('请在 :root 中声明 --lx-tweak-primary、--lx-tweak-radius、--lx-tweak-spacing、--lx-tweak-font-size 等 CSS 变量并让页面核心样式消费它们，方便我在画布里实时调参');
};

const generateDesignVariants = async (): Promise<void> => {
  showExportMenu.value = false;
  const filePath = await saveDesignDocument();
  if (!filePath) return;
  const prompt = buildDesignVariantsPrompt({
    fileName: loadedFileName.value,
    filePath,
    variantPaths: buildDesignVariantPaths(filePath),
    instruction: aiInstruction.value.trim() || undefined,
    designTokens: activeDesignTokens.value || undefined,
  });
  emit('sendToChat', { prompt, autoSend: true });
  showCanvasToast('已发送给 AI，处理完成后画布将自动刷新', 'info', 2800);
  showVariantsModal.value = true;
};

const applyPickedVariant = async (payload: { html: string; label: string }): Promise<void> => {
  showVariantsModal.value = false;
  parseAndMountHtml(payload.html, loadedFileName.value || 'design-prototype.html', true);
  versionMgr.recordVersion(payload.html, 'manual', `采用${payload.label}`);
  await saveDesignDocument();
};

const handoffToCode = async (framework: 'vue' | 'react'): Promise<void> => {
  showExportMenu.value = false;
  const filePath = await saveDesignDocument();
  if (!filePath) return;
  const prompt = buildDesignHandoffPrompt({
    fileName: loadedFileName.value,
    filePath,
    framework,
  });
  emit('sendToChat', { prompt, autoSend: true });
  showCanvasToast('已发送给 AI，处理完成后画布将自动刷新', 'info', 2800);
};

const exportPdf = (): void => {
  showExportMenu.value = false;
  iframeRef.value?.contentWindow?.print();
};

const exportPng = async (): Promise<void> => {
  showExportMenu.value = false;
  const iframe = iframeRef.value;
  const doc = iframe?.contentDocument;
  const fullHtml = isCodeView.value ? codeDraft.value : serializeDocumentHtml();
  if (!iframe || !doc || !fullHtml) return;

  const width = Math.max(390, Math.round(iframe.clientWidth || 1200));
  const height = Math.max(480, Math.round(doc.documentElement.scrollHeight || iframe.clientHeight || 800));
  const xhtml = new XMLSerializer().serializeToString(doc.documentElement);
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}"><foreignObject width="100%" height="100%">${xhtml}</foreignObject></svg>`;
  const svgUrl = `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;

  try {
    const img = new Image();
    await new Promise<void>((resolve, reject) => {
      img.onload = () => resolve();
      img.onerror = () => reject(new Error('PNG 渲染失败'));
      img.src = svgUrl;
    });
    const canvas = document.createElement('canvas');
    canvas.width = width * 2;
    canvas.height = height * 2;
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('画布上下文不可用');
    ctx.scale(2, 2);
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, width, height);
    ctx.drawImage(img, 0, 0, width, height);
    const pngUrl = canvas.toDataURL('image/png');
    const a = document.createElement('a');
    a.href = pngUrl;
    a.download = (loadedFileName.value ? loadedFileName.value.replace(/\.html?$/i, '') : 'design-prototype') + '.png';
    a.click();
  } catch {
    showCanvasToast('当前页面含外部受限资源，请使用「打印 / 导出 PDF」', 'error', 4000);
  }
};

/** 将当前画布导出为 PNG File，供发给 AI 时一并附带视觉上下文；受限资源失败时静默返回 null。 */
const renderCanvasSnapshotFile = async (): Promise<File | null> => {
  const iframe = iframeRef.value;
  const doc = iframe?.contentDocument;
  if (!iframe || !doc?.documentElement || isCodeView.value) return null;

  const width = Math.max(390, Math.min(1440, Math.round(iframe.clientWidth || 1200)));
  const height = Math.max(480, Math.min(2000, Math.round(doc.documentElement.scrollHeight || iframe.clientHeight || 800)));
  const cloned = doc.documentElement.cloneNode(true) as HTMLElement;
  cloned.querySelectorAll('.moveable-control-box, [data-lx-hover-box]').forEach(el => el.remove());
  const xhtml = new XMLSerializer().serializeToString(cloned);
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}"><foreignObject width="100%" height="100%">${xhtml}</foreignObject></svg>`;
  const svgUrl = `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;

  try {
    const img = new Image();
    await new Promise<void>((resolve, reject) => {
      img.onload = () => resolve();
      img.onerror = () => reject(new Error('画布截图渲染失败'));
      img.src = svgUrl;
    });
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d');
    if (!ctx) return null;
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, width, height);
    ctx.drawImage(img, 0, 0, width, height);
    const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/png'));
    if (!blob) return null;
    const baseName = (loadedFileName.value ? loadedFileName.value.replace(/\.html?$/i, '') : 'design-prototype');
    return new File([blob], `${baseName}-snapshot.png`, { type: 'image/png' });
  } catch {
    return null;
  }
};

const submitAllCommentsToAi = async (): Promise<void> => {
  const pending = commentMgr.unresolvedComments.value;
  if (pending.length === 0) return;

  const filePath = await saveDesignDocument();
  if (!filePath) return;

  const prompt = buildDesignCommentsAiPrompt({
    fileName: loadedFileName.value,
    filePath,
    comments: pending.map(item => ({
      selector: item.selector,
      elementLabel: item.elementLabel,
      text: item.text,
    })),
    designTokens: activeDesignTokens.value || undefined,
  });
  const snapshot = attachCanvasSnapshot.value ? await renderCanvasSnapshotFile() : null;
  emit('sendToChat', { prompt, files: snapshot ? [snapshot] : undefined, autoSend: true });
  showCanvasToast('已发送给 AI，处理完成后画布将自动刷新', 'info', 2800);
};

const sendDesignPrompt = async (presetText?: string) => {
  const text = (presetText ?? aiInstruction.value).trim();
  if (!text) return;

  // 先落盘再发指令：Agent 改的是文件，画布未保存的手工改动必须先进文件，否则会被覆盖。
  const filePath = await saveDesignDocument();
  if (!filePath) return;

  const selected = selectedElement.value;
  const iframeWin = iframeRef.value?.contentDocument?.defaultView || window;
  const styleSummary = selected
    ? extractElementStyleSummary(selected.getBoundingClientRect(), iframeWin.getComputedStyle(selected))
    : undefined;
  const prompt = buildDesignAiPrompt({
    instruction: text,
    fileName: loadedFileName.value,
    filePath,
    selector: selected ? resolveElementSelector(selected) : undefined,
    elementHtml: selected ? selected.outerHTML : undefined,
    styleSummary,
    designTokens: activeDesignTokens.value || undefined,
  });

  const snapshot = attachCanvasSnapshot.value ? await renderCanvasSnapshotFile() : null;
  emit('sendToChat', { prompt, files: snapshot ? [snapshot] : undefined, autoSend: true });
  showCanvasToast('已发送给 AI，处理完成后画布将自动刷新', 'info', 2800);
  if (!presetText) {
    aiInstruction.value = '';
  }
};

let offDesignMcpRequest: (() => void) | undefined;

const handleDesignMcpRequest = (req: { requestId: string; action: string; payload?: Record<string, unknown> }) => {
  // 多开时只由激活标签的画布应答：多个实例都登记了订阅，不判 active 就会双应答
  if (!props.active) return;
  const designCanvas = hostContext().designCanvas;
  if (!designCanvas) return;
  const respond = designCanvas.respond;

  try {
    if (req.action === 'get_state') {
      const selected = selectedElement.value;
      const iframeWin = iframeRef.value?.contentDocument?.defaultView || window;
      const selectedInfoObj = selected
        ? {
            selector: resolveElementSelector(selected),
            label: resolveElementLabel(selected),
            styleSummary: extractElementStyleSummary(selected.getBoundingClientRect(), iframeWin.getComputedStyle(selected)),
          }
        : null;
      const includeHtml = Boolean(req.payload?.includeHtml);
      respond({
        requestId: req.requestId,
        ok: true,
        data: {
          active: isFileLoaded.value,
          fileName: loadedFileName.value,
          boundPath: designDoc.boundPath.value,
          viewportWidth: currentViewportWidth.value,
          selected: selectedInfoObj,
          tweakVars: tweakVars.value.map(v => ({ name: v.name, value: tweakValues.value[v.name] ?? v.value })),
          comments: commentMgr.comments.value.map(c => ({
            id: c.id,
            selector: c.selector,
            elementLabel: c.elementLabel,
            text: c.text,
            resolved: c.resolved,
          })),
          html: includeHtml ? (isCodeView.value ? codeDraft.value : serializeDocumentHtml()) : undefined,
        },
      });
      return;
    }

    if (req.action === 'resolve_comment') {
      const resolveAllFlag = Boolean(req.payload?.all);
      const commentId = typeof req.payload?.commentId === 'string' ? req.payload.commentId : '';
      let resolvedCount = 0;
      if (resolveAllFlag) {
        resolvedCount = commentMgr.unresolvedComments.value.length;
        commentMgr.resolveAll();
      } else if (commentId) {
        const target = commentMgr.comments.value.find(item => item.id === commentId);
        if (!target) {
          // code 让上层给模型一个可分支的错误码：批注不存在 ≠ 画布不可用
          respond({ requestId: req.requestId, ok: false, code: 'TARGET_NOT_FOUND', error: `未找到批注: ${commentId}` });
          return;
        }
        if (!target.resolved) {
          commentMgr.toggleResolve(commentId);
          resolvedCount = 1;
        }
      }
      respond({
        requestId: req.requestId,
        ok: true,
        data: {
          resolvedCount,
          remainingCount: commentMgr.unresolvedComments.value.length,
        },
      });
      return;
    }

    respond({ requestId: req.requestId, ok: false, error: `不支持的 Design MCP 动作: ${req.action}` });
  } catch (err) {
    respond({
      requestId: req.requestId,
      ok: false,
      error: err instanceof Error ? err.message : 'Design 画布处理 MCP 请求失败',
    });
  }
};

onMounted(async () => {
  window.addEventListener('keydown', handleCanvasKeyDown);
  window.addEventListener('pointerdown', handleGlobalPointerDown);
  window.addEventListener('resize', closeFloatingMenus);
  // MCP 通道来自插件 ctx：宿主按下发的订阅表回收，停用插件即自动摘掉，不会留下抢答者
  offDesignMcpRequest = hostContext().designCanvas?.onRequest(handleDesignMcpRequest);
  await nextTick();
  if (props.initialContent) {
    parseAndMountHtml(props.initialContent, props.initialFileName || 'preview.html');
  }
});

watch(() => [props.initialContent, props.initialFileName] as const, ([newContent, newName]) => {
  if (newContent && (!isFileLoaded.value || newName !== loadedFileName.value)) {
    parseAndMountHtml(newContent, newName || 'preview.html');
  }
});

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleCanvasKeyDown);
  window.removeEventListener('pointerdown', handleGlobalPointerDown);
  window.removeEventListener('resize', closeFloatingMenus);
  clearCanvasToast();
  offDesignMcpRequest?.();
  offDesignMcpRequest = undefined;
  moveableInstance?.destroy();
  moveableInstance = null;
  hoverBoxEl = null;
});
</script>

<template>
  <div ref="containerRef" :class="[$style.designCanvasContainer]">
    <p class="sr-only" role="status">{{ liveStatusText }}</p>
    <input
      ref="fileInputRef"
      type="file"
      accept=".html,.htm"
      class="hidden"
      style="display: none;"
      @change="handleFileChange"
    />

    <!-- 顶部主控制栏（固定单行结构 + 定宽槽位，不随模式/状态变化重排） -->
    <div :class="[$style.designTopBar]" role="toolbar" aria-label="设计画布工具栏">
      <div :class="[$style.selectionStatus, { [$style.isActive]: isSelected }]">
        <span :class="[$style.statusDot]"></span>
        <span :class="[$style.statusText]" :title="selectedInfo">{{ selectedInfo }}</span>
      </div>

      <div
        :class="[$style.designActions, { [$style.isEmptyActions]: !isFileLoaded }]"
       
        @scroll="closeFloatingMenus"
      >
        <template v-if="isFileLoaded">
          <!-- 模式切换：设计模式 vs 交互模式 vs 源码 -->
          <div :class="[$style.modeSwitch]" role="group" aria-label="画布模式">
            <button
              type="button"
              :class="{ [$style.isSelected]: !isCodeView && canvasMode === 'design' }"
              :aria-pressed="!isCodeView && canvasMode === 'design'"
              @click="setCanvasMode('design')"
              :title="t('designPreview.modeDesignHint') || '设计模式：可点击选中组件、调整尺寸样式与删除'"
            >
              {{ t('designPreview.modeDesign') || '设计模式' }}
            </button>
            <button
              type="button"
              :class="{ [$style.isSelected]: !isCodeView && canvasMode === 'interactive' }"
              :aria-pressed="!isCodeView && canvasMode === 'interactive'"
              @click="setCanvasMode('interactive')"
              :title="t('designPreview.modeInteractiveHint') || '交互模式：支持正常点击、输入与网页原生交互'"
            >
              {{ t('designPreview.modeInteractive') || '交互模式' }}
            </button>
            <button
              type="button"
              :class="{ [$style.isSelected]: isCodeView }"
              :aria-pressed="isCodeView"
              @click="toggleCodeView"
              :title="t('designPreview.modeCodeHint') || '查看并编辑当前画布 HTML 源码'"
            >
              {{ t('designPreview.modeCode') || '源码' }}
            </button>
          </div>

          <!-- 撤销 / 重做操作（常驻占位，非设计模式时置灰） -->
          <div :class="[$style.undoRedoGroup]" role="group" aria-label="历史操作">
            <button
              type="button"
              :class="[$style.undoRedoBtn]"
              :disabled="!canEditDesign || undoStack.length === 0"
              @click="undo"
              :title="`${t('designPreview.undo') || '撤销'} (Ctrl+Z)`"
              :aria-label="t('designPreview.undo') || '撤销'"
            >
              <svg class="w-3.5 h-3.5" fill="none" viewBox="0 0 24 24" stroke="currentColor" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M3 10h10a5 5 0 015 5v2m0 0l-4-4m4 4l4-4M3 10l4-4m-4 4l4 4" />
              </svg>
            </button>
            <button
              type="button"
              :class="[$style.undoRedoBtn]"
              :disabled="!canEditDesign || redoStack.length === 0"
              @click="redo"
              :title="`${t('designPreview.redo') || '重做'} (Ctrl+Shift+Z / Ctrl+Y)`"
              :aria-label="t('designPreview.redo') || '重做'"
            >
              <svg class="w-3.5 h-3.5" fill="none" viewBox="0 0 24 24" stroke="currentColor" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M21 10H11a5 5 0 00-5 5v2m0 0l4-4m-4 4l-4-4m14-6l-4-4m4 4l-4 4" />
              </svg>
            </button>
          </div>

          <!-- 快速插入组件（常驻占位） -->
          <button
            ref="insertTriggerRef"
            type="button"
            :class="[$style.btnSecondaryAction]"
            aria-haspopup="menu"
            :aria-expanded="showInsertMenu"
            :disabled="!canEditDesign"
            @click="toggleInsertMenu"
          >
            + {{ t('designPreview.insertBlock') || '插入组件' }}
          </button>

          <span :class="[$style.toolbarDivider]" role="separator" aria-orientation="vertical"></span>

          <!-- 视口尺寸切换器（常驻占位） -->
          <div :class="[$style.deviceSwitch]" role="group" aria-label="视口尺寸">
            <button type="button" :disabled="isCodeView" :class="{ [$style.isSelected]: !isCompareViewports && currentViewportWidth === '100%' }" :aria-pressed="!isCompareViewports && currentViewportWidth === '100%'" @click="selectViewportWidth('100%')" title="桌面自适应">桌面</button>
            <button type="button" :disabled="isCodeView" :class="{ [$style.isSelected]: !isCompareViewports && currentViewportWidth === '768px' }" :aria-pressed="!isCompareViewports && currentViewportWidth === '768px'" @click="selectViewportWidth('768px')" title="平板 768px">平板</button>
            <button type="button" :disabled="isCodeView" :class="{ [$style.isSelected]: !isCompareViewports && currentViewportWidth === '390px' }" :aria-pressed="!isCompareViewports && currentViewportWidth === '390px'" @click="selectViewportWidth('390px')" title="手机 390px">手机</button>
            <button type="button" :disabled="isCodeView" :class="{ [$style.isSelected]: isCompareViewports }" :aria-pressed="isCompareViewports" @click="toggleCompareViewports" title="并排对比桌面与手机视口">双端对比</button>
          </div>

          <!-- 缩放倍率（常驻占位） -->
          <div :class="[$style.deviceSwitch, $style.zoomSwitch]" role="group" aria-label="缩放倍率" :title="t('designPreview.zoomLabel') || '缩放'">
            <button type="button" :disabled="isCodeView" :class="{ [$style.isSelected]: canvasZoom === 0.75 }" :aria-pressed="canvasZoom === 0.75" @click="canvasZoom = 0.75">75%</button>
            <button type="button" :disabled="isCodeView" :class="{ [$style.isSelected]: canvasZoom === 1 }" :aria-pressed="canvasZoom === 1" @click="canvasZoom = 1">100%</button>
            <button type="button" :disabled="isCodeView" :class="{ [$style.isSelected]: canvasZoom === 1.25 }" :aria-pressed="canvasZoom === 1.25" @click="canvasZoom = 1.25">125%</button>
          </div>

          <span :class="[$style.toolbarDivider]" role="separator" aria-orientation="vertical"></span>

          <!-- 文件与保存（定宽状态胶囊，不挤压按钮） -->
          <div :class="[$style.toolbarInlineGroup]" role="group" aria-label="文件与保存">
            <button
              type="button"
              :class="[$style.btnPrimaryAction]"
              @click="triggerFileInput"
              title="选择本地 HTML 文件并渲染到画布"
            >
              {{ t('designPreview.replaceFile') || '更换文件' }}
            </button>

            <button
              type="button"
              :class="[$style.btnSecondaryAction]"
              :disabled="designDoc.status.value === 'saving'"
              title="保存到工作区 .lingxi/design/，Agent 改写该文件后画布自动刷新"
              @click="saveDesignDocument"
            >
              保存
            </button>

            <span
              :class="[$style.designDocStatus, docStatusStateClass]"
             
              :title="docStatusTitle"
            >
              {{ docStatusLabel }}
            </span>
          </div>

          <span :class="[$style.toolbarDivider]" role="separator" aria-orientation="vertical"></span>

          <!-- 辅助抽屉（计数按钮定宽） -->
          <div :class="[$style.toolbarInlineGroup]" role="group" aria-label="辅助面板">
            <button
              type="button"
              :class="[$style.btnSecondaryAction, { [$style.isDrawerActive]: activeDrawer === 'outline' }]"
             
              :aria-pressed="activeDrawer === 'outline'"
              title="DOM 层级树：查看结构、调序与显隐"
              @click="toggleDrawer('outline')"
            >
              层级
            </button>

            <button
              type="button"
              :class="[$style.btnSecondaryAction, $style.btnCounterAction, { [$style.isDrawerActive]: activeDrawer === 'comments' }]"
             
              :aria-pressed="activeDrawer === 'comments'"
              title="元素评论与批量批注 (快捷键 C)"
              @click="toggleDrawer('comments')"
            >
              <span>评论</span>
              <span :class="[$style.actionCountBadge]">{{ commentMgr.unresolvedComments.value.length }}</span>
            </button>

            <button
              type="button"
              :class="[$style.btnSecondaryAction, $style.btnCounterAction, { [$style.isDrawerActive]: activeDrawer === 'versions' }]"
             
              :aria-pressed="activeDrawer === 'versions'"
              title="查看版本历史、对比差异与回退"
              @click="toggleDrawer('versions')"
            >
              <span>版本</span>
              <span :class="[$style.actionCountBadge]">{{ versionMgr.versions.value.length }}</span>
            </button>

            <button
              type="button"
              :class="[$style.btnSecondaryAction, { [$style.isDrawerActive]: activeDrawer === 'tweaks' }]"
             
              :aria-pressed="activeDrawer === 'tweaks'"
              title="实时调参 (--lx-tweak-*) 与设计系统注入"
              @click="toggleDrawer('tweaks')"
            >
              调参
            </button>
          </div>

          <!-- 方案、导出与清空菜单（合并低频操作，固定靠右） -->
          <div :class="[$style.exportMenuGroup]" role="group" aria-label="方案与导出">
            <button
              ref="exportTriggerRef"
              type="button"
              :class="[$style.btnSecondaryAction]"
              aria-haspopup="menu"
              :aria-expanded="showExportMenu"
              @click="toggleExportMenu"
            >
              方案与导出 ▾
            </button>
          </div>
        </template>

        <button
          v-else
          type="button"
          :class="[$style.btnPrimaryAction]"
          @click="triggerFileInput"
          title="选择本地 HTML 文件并渲染到画布"
        >
          {{ t('designPreview.openFile') || '选择 HTML 文件' }}
        </button>
      </div>
    </div>

    <!-- 样式属性栏（固定两行高度：未选中或交互模式置灰占位，彻底消除画布跳动） -->
    <div
      v-if="isFileLoaded && !isCodeView"
      :class="[$style.designInspectorBar, { [$style.isInspectorDisabled]: !canInspectElement }]"
     
      role="toolbar"
      aria-label="元素样式属性栏"
    >
      <!-- 第 1 行：视觉样式与文字排版 -->
      <div :class="[$style.inspectorRow]">
        <!-- 背景色调节 -->
        <div :class="[$style.inspectorGroup]" role="group" aria-label="背景色">
          <span :class="[$style.inspectorLabel]">背景</span>
          <div class="flex items-center gap-1.5">
            <input
              type="color"
              :class="[$style.colorPicker]"
              :disabled="!canInspectElement"
              :value="currentStyles.backgroundColor"
              @input="applyStyle('backgroundColor', ($event.target as HTMLInputElement).value)"
              title="选择自定义背景色"
              aria-label="自定义背景色"
            />
            <div :class="[$style.colorPresets]">
              <button type="button" :class="[$style.optionPill]" :disabled="!canInspectElement" @click="applyStyle('backgroundColor', 'transparent')" :title="t('designPreview.transparentBg') || '透明'">
                {{ t('designPreview.transparentBg') || '透明' }}
              </button>
              <button type="button" :class="[$style.presetBtn, 'bg-lx-surface']" :disabled="!canInspectElement" @click="applyStyle('backgroundColor', '#ffffff')" title="纯白" aria-label="纯白背景"></button>
              <button type="button" :class="[$style.presetBtn, 'bg-lx-surface']" :disabled="!canInspectElement" @click="applyStyle('backgroundColor', '#0f172a')" title="暗黑" aria-label="暗黑背景"></button>
              <button type="button" :class="[$style.presetBtn, 'bg-lx-accent']" :disabled="!canInspectElement" @click="applyStyle('backgroundColor', '#2563eb')" title="蓝色" aria-label="蓝色背景"></button>
              <button type="button" :class="[$style.presetBtn, 'bg-lx-success']" :disabled="!canInspectElement" @click="applyStyle('backgroundColor', '#059669')" title="翠绿" aria-label="翠绿背景"></button>
              <button type="button" :class="[$style.presetBtn, 'bg-lx-danger']" :disabled="!canInspectElement" @click="applyStyle('backgroundColor', '#f43f5e')" title="粉红" aria-label="粉红背景"></button>
              <button type="button" :class="[$style.presetBtn, 'bg-lx-warning']" :disabled="!canInspectElement" @click="applyStyle('backgroundColor', '#f59e0b')" title="琥珀" aria-label="琥珀背景"></button>
            </div>
          </div>
        </div>

        <span :class="[$style.inspectorDivider]" role="separator" aria-orientation="vertical"></span>

        <!-- 文字色调节 -->
        <div :class="[$style.inspectorGroup]" role="group" aria-label="文字颜色">
          <span :class="[$style.inspectorLabel]">文字</span>
          <div class="flex items-center gap-1.5">
            <input
              type="color"
              :class="[$style.colorPicker]"
              :disabled="!canInspectElement"
              :value="currentStyles.color"
              @input="applyStyle('color', ($event.target as HTMLInputElement).value)"
              title="选择自定义文字色"
              aria-label="自定义文字色"
            />
            <div :class="[$style.colorPresets]">
              <button type="button" :class="[$style.presetBtn, 'bg-lx-surface', 'border', 'border-lx-border-strong']" :disabled="!canInspectElement" @click="applyStyle('color', '#0f172a')" title="深色字" aria-label="深色文字"></button>
              <button type="button" :class="[$style.presetBtn, 'bg-lx-surface', 'border', 'border-lx-border-strong']" :disabled="!canInspectElement" @click="applyStyle('color', '#ffffff')" title="白色字" aria-label="白色文字"></button>
              <button type="button" :class="[$style.presetBtn, 'bg-lx-accent']" :disabled="!canInspectElement" @click="applyStyle('color', '#2563eb')" title="蓝色字" aria-label="蓝色文字"></button>
            </div>
          </div>
        </div>

        <span :class="[$style.inspectorDivider]" role="separator" aria-orientation="vertical"></span>

        <!-- 圆角调节 -->
        <div :class="[$style.inspectorGroup]" role="group" aria-label="圆角">
          <span :class="[$style.inspectorLabel]">圆角</span>
          <div class="flex items-center gap-1">
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.borderRadius === 0 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.borderRadius === 0" @click="applyStyle('borderRadius', 0)">0</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.borderRadius === 8 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.borderRadius === 8" @click="applyStyle('borderRadius', 8)">8</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.borderRadius === 16 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.borderRadius === 16" @click="applyStyle('borderRadius', 16)">16</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.borderRadius >= 999 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.borderRadius >= 999" @click="applyStyle('borderRadius', 9999)">全圆</button>
          </div>
        </div>

        <span :class="[$style.inspectorDivider]" role="separator" aria-orientation="vertical"></span>

        <!-- 内边距调节 -->
        <div :class="[$style.inspectorGroup]" role="group" aria-label="边距">
          <span :class="[$style.inspectorLabel]">边距</span>
          <div class="flex items-center gap-1">
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.padding === 0 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.padding === 0" @click="applyStyle('padding', 0)">0</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.padding === 8 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.padding === 8" @click="applyStyle('padding', 8)">8</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.padding === 16 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.padding === 16" @click="applyStyle('padding', 16)">16</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.padding === 24 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.padding === 24" @click="applyStyle('padding', 24)">24</button>
          </div>
        </div>

        <span :class="[$style.inspectorDivider]" role="separator" aria-orientation="vertical"></span>

        <!-- 字号与对齐 -->
        <div :class="[$style.inspectorGroup]" role="group" aria-label="字号与对齐">
          <span :class="[$style.inspectorLabel]">字号</span>
          <div class="flex items-center gap-1">
            <button type="button" :class="[$style.optionPill]" :disabled="!canInspectElement" title="减小字号 2px" @click="applyStyle('fontSize', Math.max(8, currentStyles.fontSize - 2))">A-</button>
            <input
              type="number"
              min="8"
              max="144"
              :class="[$style.fontSizeInput]"
              :disabled="!canInspectElement"
              :value="currentStyles.fontSize"
              :title="t('designPreview.fontSizeInput') || '自定义字号 (px)'"
              aria-label="自定义字号"
              @change="applyStyle('fontSize', Math.max(8, Math.min(144, Number(($event.target as HTMLInputElement).value) || 14)))"
            />
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.fontSize === 14 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.fontSize === 14" @click="applyStyle('fontSize', 14)">14</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.fontSize === 18 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.fontSize === 18" @click="applyStyle('fontSize', 18)">18</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.fontSize === 24 }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.fontSize === 24" @click="applyStyle('fontSize', 24)">24</button>
            <button type="button" :class="[$style.optionPill]" :disabled="!canInspectElement" title="增大字号 2px" @click="applyStyle('fontSize', Math.min(144, currentStyles.fontSize + 2))">A+</button>
          </div>
          <button
            type="button"
            :class="[$style.optionPill, 'font-bold', 'ml-1', { [$style.isSelected]: canInspectElement && (Number(currentStyles.fontWeight) >= 600 || currentStyles.fontWeight === 'bold') }]"
            :disabled="!canInspectElement"
           
            :aria-pressed="canInspectElement && (Number(currentStyles.fontWeight) >= 600 || currentStyles.fontWeight === 'bold')"
            @click="applyStyle('fontWeight', (Number(currentStyles.fontWeight) >= 600 || currentStyles.fontWeight === 'bold') ? '400' : '700')"
            title="切换粗体"
          >
            B
          </button>
          <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.textAlign === 'left' }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.textAlign === 'left'" @click="applyStyle('textAlign', 'left')" :title="t('designPreview.alignLeft') || '左对齐'">左</button>
          <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.textAlign === 'center' }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.textAlign === 'center'" @click="applyStyle('textAlign', 'center')" :title="t('designPreview.alignCenter') || '居中对齐'">中</button>
          <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.textAlign === 'right' }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.textAlign === 'right'" @click="applyStyle('textAlign', 'right')" :title="t('designPreview.alignRight') || '右对齐'">右</button>
        </div>

        <span :class="[$style.inspectorDivider]" role="separator" aria-orientation="vertical"></span>

        <!-- 阴影调节 -->
        <div :class="[$style.inspectorGroup]" role="group" aria-label="阴影">
          <span :class="[$style.inspectorLabel]">阴影</span>
          <div class="flex items-center gap-1">
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.boxShadow === 'none' }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.boxShadow === 'none'" @click="applyStyle('boxShadow', 'none')">无</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.boxShadow.includes('0.08') }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.boxShadow.includes('0.08')" @click="applyStyle('boxShadow', '0 4px 12px rgba(0, 0, 0, 0.08)')">轻</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.boxShadow.includes('0.14') }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.boxShadow.includes('0.14')" @click="applyStyle('boxShadow', '0 14px 32px rgba(0, 0, 0, 0.14)')">强</button>
          </div>
        </div>
      </div>

      <!-- 第 2 行：布局（常驻占位） + 过渡动画（定宽常驻占位） + 右侧固定图层元素操作 -->
      <div :class="[$style.inspectorRow]">
        <!-- 流式布局调节（Flex / Grid），子按钮常驻避免展开挤走后方控件 -->
        <div :class="[$style.inspectorGroup]" role="group" aria-label="布局">
          <span :class="[$style.inspectorLabel]">布局</span>
          <div class="flex items-center gap-1">
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.display === 'block' }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.display === 'block'" @click="applyStyle('display', 'block')">块</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && isFlexDisplay }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && isFlexDisplay" @click="applyStyle('display', 'flex')">Flex</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && currentStyles.display.includes('grid') }]" :disabled="!canInspectElement" :aria-pressed="canInspectElement && currentStyles.display.includes('grid')" @click="applyStyle('display', 'grid')">Grid</button>
          </div>
          <div class="flex items-center gap-1 ml-1">
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && isFlexDisplay && currentStyles.flexDirection === 'row' }]" :disabled="!canInspectElement || !isFlexDisplay" :aria-pressed="canInspectElement && isFlexDisplay && currentStyles.flexDirection === 'row'" @click="applyStyle('flexDirection', 'row')" title="横向排列">横</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && isFlexDisplay && currentStyles.flexDirection === 'column' }]" :disabled="!canInspectElement || !isFlexDisplay" :aria-pressed="canInspectElement && isFlexDisplay && currentStyles.flexDirection === 'column'" @click="applyStyle('flexDirection', 'column')" title="纵向排列">纵</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && isFlexDisplay && currentStyles.justifyContent === 'center' }]" :disabled="!canInspectElement || !isFlexDisplay" :aria-pressed="canInspectElement && isFlexDisplay && currentStyles.justifyContent === 'center'" @click="applyStyle('justifyContent', 'center')" title="主轴居中">居中</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && isFlexDisplay && currentStyles.justifyContent === 'space-between' }]" :disabled="!canInspectElement || !isFlexDisplay" :aria-pressed="canInspectElement && isFlexDisplay && currentStyles.justifyContent === 'space-between'" @click="applyStyle('justifyContent', 'space-between')" title="两端对齐">两端</button>
          </div>
          <div class="flex items-center gap-1 ml-1" title="子元素间距 gap">
            <span :class="[$style.inspectorLabel]">间距</span>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && isFlexOrGridDisplay && currentStyles.gap === 0 }]" :disabled="!canInspectElement || !isFlexOrGridDisplay" :aria-pressed="canInspectElement && isFlexOrGridDisplay && currentStyles.gap === 0" @click="applyStyle('gap', 0)">0</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && isFlexOrGridDisplay && currentStyles.gap === 8 }]" :disabled="!canInspectElement || !isFlexOrGridDisplay" :aria-pressed="canInspectElement && isFlexOrGridDisplay && currentStyles.gap === 8" @click="applyStyle('gap', 8)">8</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && isFlexOrGridDisplay && currentStyles.gap === 16 }]" :disabled="!canInspectElement || !isFlexOrGridDisplay" :aria-pressed="canInspectElement && isFlexOrGridDisplay && currentStyles.gap === 16" @click="applyStyle('gap', 16)">16</button>
            <button type="button" :class="[$style.optionPill, { [$style.isSelected]: canInspectElement && isFlexOrGridDisplay && currentStyles.gap === 24 }]" :disabled="!canInspectElement || !isFlexOrGridDisplay" :aria-pressed="canInspectElement && isFlexOrGridDisplay && currentStyles.gap === 24" @click="applyStyle('gap', 24)">24</button>
          </div>
        </div>

        <span :class="[$style.inspectorDivider]" role="separator" aria-orientation="vertical"></span>

        <!-- 内置过渡动画样式选择框（定宽常驻占位） -->
        <div :class="[$style.inspectorGroup, 'animation-picker-group']" role="group" aria-label="过渡动画">
          <span :class="[$style.inspectorLabel]">{{ t('designPreview.animation') || '过渡动画' }}</span>
          <LxSelect
            :modelValue="currentStyles.animationPreset"
            :options="animationPresetOptions"
            :disabled="!canInspectElement"
            variant="popup"
            size="sm"
            panelWidth="content"
            triggerClass="h-6 w-[144px] px-2 text-[11px] shrink-0 overflow-hidden border border-[var(--file-line,var(--lx-border-subtle))] bg-[var(--file-bg,var(--lx-surface))]"
            :label="t('designPreview.animation') || '过渡动画'"
            @update:modelValue="applyAnimationPreset($event)"
          />
          <LxSelect
            :modelValue="currentStyles.animationDuration"
            :options="animationDurationOptions"
            :disabled="!canInspectElement || currentStyles.animationPreset === 'none'"
            variant="popup"
            size="sm"
            panelWidth="content"
            triggerClass="h-6 w-[62px] px-2 text-[11px] shrink-0 overflow-hidden border border-[var(--file-line,var(--lx-border-subtle))] bg-[var(--file-bg,var(--lx-surface))]"
            :label="t('designPreview.animDuration') || '动画时长'"
            @update:modelValue="applyAnimationPreset(currentStyles.animationPreset, Number($event))"
          />
          <button
            type="button"
            :class="[$style.optionPill]"
            :disabled="!canInspectElement || currentStyles.animationPreset === 'none'"
            @click="replaySelectedAnimation"
          >
            {{ t('designPreview.animReplay') || '预览动画' }}
          </button>
        </div>

        <!-- 图层与元素操作（固定靠右） -->
        <div :class="[$style.inspectorGroup, $style.inspectorActionsEnd]" role="group" aria-label="元素图层操作">
          <button type="button" :class="[$style.optionPill]" :disabled="!canInspectElement" @click="moveSelectedLayer('up')" :title="t('designPreview.moveLayerUp') || '上移一层'" aria-label="上移一层">↑</button>
          <button type="button" :class="[$style.optionPill]" :disabled="!canInspectElement" @click="moveSelectedLayer('down')" :title="t('designPreview.moveLayerDown') || '下移一层'" aria-label="下移一层">↓</button>
          <button type="button" :class="[$style.optionPill]" :disabled="!canInspectElement" @click="duplicateSelectedElement" :title="`${t('designPreview.duplicateElement') || '复制组件'} (Ctrl+D)`">
            {{ t('designPreview.duplicateElement') || '复制' }}
          </button>
          <button
            type="button"
            :class="[$style.btnDeleteElement]"
            :disabled="!canInspectElement"
            @click="deleteSelectedElement"
            :title="`${t('designPreview.deleteElement') || '删除元素'} (Del / Backspace)`"
          >
            {{ t('designPreview.deleteElement') || '删除元素' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 源码视图 -->
    <div v-if="isFileLoaded && isCodeView" :class="[$style.codeEditorPane]">
      <textarea
        v-model="codeDraft"
        :class="[$style.codeEditorTextarea]"
        spellcheck="false"
      ></textarea>
      <div :class="[$style.codeEditorFooter]">
        <button type="button" :class="[$style.btnSecondaryAction]" @click="isCodeView = false">
          {{ t('designPreview.cancel') || '取消' }}
        </button>
        <button type="button" :class="[$style.btnPrimaryAction]" @click="applyCodeDraft">
          {{ t('designPreview.applyCode') || '应用到画布' }}
        </button>
      </div>
    </div>

    <!-- 可视化设计画布主区域 + 右侧版本/评论抽屉 -->
    <div v-show="!isCodeView" :class="[$style.canvasSplitBody]">
      <div
        :class="[$style.canvasViewport, { [$style.isDraggingOver]: isDraggingOver }]"
       
        @dragover.prevent="isDraggingOver = true"
        @dragleave.prevent="isDraggingOver = false"
        @drop.prevent="handleDrop"
      >
      <div
        v-if="canvasToast"
        :class="[$style.canvasToast, canvasToastStateClass]"
       
      >
        <span :class="[$style.canvasToastText]">{{ canvasToast.message }}</span>
        <button
          type="button"
          :class="[$style.canvasToastClose]"
          aria-label="关闭提示"
          @click="clearCanvasToast"
        >
          ×
        </button>
      </div>
      <!-- 空状态：文件选择 + 预设模板 + 粘贴 HTML -->
      <div v-show="!isFileLoaded" :class="[$style.emptyWorkspace]">
        <div :class="[$style.emptyUploadCard]" @click="triggerFileInput">
          <div :class="[$style.uploadIconCircle]">
            <svg class="w-7 h-7" fill="none" viewBox="0 0 24 24" stroke="currentColor">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M9 13h6m-3-3v6m5 5H7a2 2 0 01-2-2V5a2 2 0 012-2h5.586a1 1 0 01.707.293l5.414 5.414a1 1 0 01.293.707V19a2 2 0 01-2 2z" />
            </svg>
          </div>
          <h3 class="text-base font-bold mt-3">{{ t('designPreview.emptyTitle') || '开始你的可视化设计原型' }}</h3>
          <p class="text-xs opacity-70 mt-1.5 text-center max-w-sm leading-relaxed">
            {{ t('designPreview.emptyDesc') || '拖入或选择本地 .html 文件，或直接从下方预设模板 / 粘贴代码起步' }}
          </p>
          <div class="flex items-center gap-2 mt-4">
            <button type="button" :class="[$style.uploadCtaBtn]">
              {{ t('designPreview.openFile') || '选择 HTML 文件' }}
            </button>
            <button type="button" :class="[$style.btnSecondaryAction]" @click.stop="showPasteModal = true">
              {{ t('designPreview.pasteHtml') || '粘贴 HTML' }}
            </button>
          </div>
        </div>

        <div :class="[$style.starterTemplatesSection]">
          <div :class="[$style.starterTemplatesTitle]">{{ t('designPreview.startFromTemplate') || '从预设模板起步' }}</div>
          <div :class="[$style.starterTemplatesGrid]">
            <button
              v-for="tpl in DESIGN_STARTER_TEMPLATES"
              :key="tpl.id"
              type="button"
              :class="[$style.starterTemplateCard]"
              @click="loadTemplate(tpl)"
            >
              <span :class="[$style.starterTemplateName]">{{ t(tpl.titleKey) || tpl.id }}</span>
              <span :class="[$style.starterTemplateDesc]">{{ t(tpl.descKey) || '' }}</span>
            </button>
          </div>
        </div>
      </div>

      <!-- Iframe 沙箱画板 -->
      <div
        v-show="isFileLoaded && !isCompareViewports"
        :class="[$style.artboardIframeWrapper]"
        :style="{
          width: currentViewportWidth,
          transform: canvasZoom !== 1 ? `scale(${canvasZoom})` : undefined,
          transformOrigin: 'top center',
        }"
      >
        <iframe
          ref="iframeRef"
          :class="[$style.artboardIframe]"
          title="Design Artboard"
          sandbox="allow-scripts allow-same-origin allow-modals"
        />
      </div>

      <!-- 双端并排对比画板 -->
      <div v-if="isFileLoaded && isCompareViewports" :class="[$style.compareViewportsGrid]">
        <div :class="[$style.comparePane, $style.comparePaneDesktop]">
          <div :class="[$style.comparePaneHeader]">桌面端 · 1280px</div>
          <iframe
            :class="[$style.compareIframe]"
            title="Desktop Compare Preview"
            sandbox="allow-scripts allow-same-origin"
            :srcdoc="compareHtmlSnapshot"
          />
        </div>
        <div :class="[$style.comparePane, $style.comparePaneMobile]">
          <div :class="[$style.comparePaneHeader]">移动端 · 390px</div>
          <iframe
            :class="[$style.compareIframe]"
            title="Mobile Compare Preview"
            sandbox="allow-scripts allow-same-origin"
            :srcdoc="compareHtmlSnapshot"
          />
        </div>
      </div>
      </div>

      <DesignOutlinePanel
        v-if="isFileLoaded && activeDrawer === 'outline'"
        :nodes="outlineNodes"
        :selectedSelector="selectedSelector"
        @select="selectOutlineAt"
        @move="moveOutlineAt"
        @toggleVisibility="toggleOutlineVisibilityAt"
        @remove="removeOutlineAt"
        @close="activeDrawer = 'none'"
      />

      <DesignVersionPanel
        v-if="isFileLoaded && activeDrawer === 'versions'"
        :versions="versionMgr.versions.value"
        :currentHtml="currentCanvasHtml"
        @close="activeDrawer = 'none'"
        @restore="restoreVersion"
      />

      <DesignCommentLayer
        v-if="isFileLoaded && activeDrawer === 'comments'"
        :comments="commentMgr.comments.value"
        :selectedLabel="selectedCommentLabel"
        :selectedSelector="selectedSelector"
        :commentMode="commentMgr.commentMode.value"
        @close="toggleDrawer('comments')"
        @toggleMode="commentMgr.commentMode.value = !commentMgr.commentMode.value"
        @addComment="addSelectedComment"
        @focusSelector="focusCommentSelector"
        @toggleResolve="commentMgr.toggleResolve"
        @removeComment="commentMgr.removeComment"
        @resolveAll="commentMgr.resolveAll"
        @submitAll="submitAllCommentsToAi"
      />

      <DesignTweakPanel
        v-if="isFileLoaded && activeDrawer === 'tweaks'"
        :tweakVars="tweakVars"
        :tweakValues="tweakValues"
        :injectProjectTokens="injectProjectTokens"
        :customTokens="customTokens"
        @close="activeDrawer = 'none'"
        @updateTweak="handleUpdateTweak"
        @update:injectProjectTokens="injectProjectTokens = $event"
        @update:customTokens="customTokens = $event"
        @askAiExposeTweaks="askAiExposeTweaks"
      />
    </div>

    <DesignVariantsModal
      :visible="showVariantsModal"
      :variantPaths="variantPaths"
      :sessionId="effectiveSessionId"
      @close="showVariantsModal = false"
      @pick="applyPickedVariant"
      @generate="generateDesignVariants"
    />

    <!-- 底部 DOM 面包屑与 AI 协同设计指令栏 -->
    <div v-if="isFileLoaded && !isCodeView" :class="[$style.designBottomDock]">
      <div v-if="breadcrumb.length > 0" :class="[$style.breadcrumbBar]">
        <template v-for="(node, idx) in breadcrumb" :key="`${node.label}-${idx}`">
          <span v-if="idx > 0" :class="[$style.breadcrumbSep]">›</span>
          <button
            type="button"
            :class="[$style.breadcrumbNode, { [$style.isCurrent]: idx === breadcrumb.length - 1 }]"
           
            @click="selectBreadcrumbAt(idx)"
          >
            {{ node.label }}
          </button>
        </template>
      </div>

      <div :class="[$style.aiPromptBar]">
        <span :class="[$style.aiTargetBadge]">{{ aiTargetLabel }}</span>
        <input
          v-model="aiInstruction"
          type="text"
          :class="[$style.aiPromptInput]"
          :placeholder="t('designPreview.aiPromptPlaceholder') || '向 AI 描述设计修改...'"
          @keydown.enter.prevent="sendDesignPrompt()"
        />
        <label :class="[$style.aiSnapshotToggle]" :title="'发送指令时自动附带当前画布截图给 AI'">
          <input v-model="attachCanvasSnapshot" type="checkbox" />
          <span>附图</span>
        </label>
        <button
          type="button"
          :class="[$style.btnPrimaryAction]"
          :disabled="!aiInstruction.trim()"
          @click="sendDesignPrompt()"
        >
          {{ t('designPreview.aiSendToChat') || '发送到对话' }}
        </button>
      </div>

      <div :class="[$style.aiSuggestionRow]">
        <button
          v-for="chip in DESIGN_AI_SUGGESTIONS"
          :key="chip"
          type="button"
          :class="[$style.aiSuggestionChip]"
          @click="sendDesignPrompt(chip)"
        >
          {{ chip }}
        </button>
      </div>
    </div>

    <!-- 粘贴 HTML 弹窗 -->
    <div v-if="showPasteModal" :class="[$style.pasteModalBackdrop]" @click.self="showPasteModal = false">
      <div :class="[$style.pasteModalCard]">
        <div :class="[$style.pasteModalHeader]">{{ t('designPreview.pasteHtml') || '粘贴 HTML' }}</div>
        <textarea
          v-model="pasteHtmlDraft"
          :class="[$style.pasteModalTextarea]"
          :placeholder="t('designPreview.pasteHtmlPlaceholder') || '在此粘贴完整 HTML 或页面片段...'"
        ></textarea>
        <div :class="[$style.pasteModalActions]">
          <button type="button" :class="[$style.btnSecondaryAction]" @click="showPasteModal = false">
            {{ t('designPreview.cancel') || '取消' }}
          </button>
          <button type="button" :class="[$style.btnPrimaryAction]" :disabled="!pasteHtmlDraft.trim()" @click="confirmPasteHtml">
            {{ t('designPreview.applyCode') || '应用到画布' }}
          </button>
        </div>
      </div>
    </div>
    <Teleport to="body">
      <div
        v-if="showInsertMenu"
        ref="insertMenuRef"
        :class="[$style.designFloatingMenu]"
        role="menu"
        aria-label="插入组件"
        :style="insertMenuStyle"
      >
        <button
          v-for="block in DESIGN_QUICK_BLOCKS"
          :key="block.id"
          type="button"
          role="menuitem"
          :class="[$style.insertMenuItem]"
          @click="insertQuickBlock(block)"
        >
          {{ t(block.labelKey) || block.id }}
        </button>
      </div>

      <div
        v-if="showExportMenu"
        ref="exportMenuRef"
        :class="[$style.designFloatingMenu]"
        role="menu"
        aria-label="方案与导出"
        :style="exportMenuStyle"
      >
        <button type="button" role="menuitem" :class="[$style.insertMenuItem]" @click="generateDesignVariants">生成 3 个对比方案</button>
        <button type="button" role="menuitem" :class="[$style.insertMenuItem]" @click="showExportMenu = false; showVariantsModal = true">打开方案对比</button>
        <div :class="[$style.floatingMenuDivider]" role="separator"></div>
        <button type="button" role="menuitem" :class="[$style.insertMenuItem]" @click="copyFullHtml">
          {{ copyFeedback ? (t('designPreview.copiedHtml') || '已复制 HTML') : (t('designPreview.copyHtml') || '复制 HTML') }}
        </button>
        <button type="button" role="menuitem" :class="[$style.insertMenuItem]" @click="exportHtml">
          {{ t('designPreview.exportHtml') || '导出 HTML' }}
        </button>
        <button type="button" role="menuitem" :class="[$style.insertMenuItem]" @click="exportPng">导出 PNG 图片</button>
        <button type="button" role="menuitem" :class="[$style.insertMenuItem]" @click="exportPdf">打印 / 导出 PDF</button>
        <div :class="[$style.floatingMenuDivider]" role="separator"></div>
        <button type="button" role="menuitem" :class="[$style.insertMenuItem]" @click="handoffToCode('vue')">交接为 Vue 组件</button>
        <button type="button" role="menuitem" :class="[$style.insertMenuItem]" @click="handoffToCode('react')">交接为 React 组件</button>
        <div :class="[$style.floatingMenuDivider]" role="separator"></div>
        <button type="button" role="menuitem" :class="[$style.insertMenuItem, $style.isDanger]" @click="clearLoadedHtml">
          {{ t('designPreview.clearCanvas') || '清空画布' }}
        </button>
      </div>
    </Teleport>
  </div>
</template>

<style module>
.design-canvas-container {
  position: relative;
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  overflow: hidden;
  background: var(--file-bg, #ffffff);
}

.design-top-bar {
  display: flex;
  align-items: center;
  flex-wrap: nowrap;
  height: 40px;
  min-height: 40px;
  gap: 8px;
  padding: 0 10px;
  font-size: 12px;
  border-bottom: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-bg, #ffffff);
}

.design-inspector-bar {
  display: flex;
  flex-direction: column;
  font-size: 12px;
  border-bottom: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-tab, #f4f4f5);
}

.design-inspector-bar.is-inspector-disabled .inspector-label {
  opacity: 0.55;
}

.inspector-row {
  display: flex;
  align-items: center;
  flex-wrap: nowrap;
  width: 100%;
  height: 34px;
  min-height: 34px;
  gap: 8px;
  padding: 0 12px;
  overflow-x: auto;
  scrollbar-width: none;
}

.inspector-row::-webkit-scrollbar {
  display: none;
}

.inspector-row + .inspector-row {
  border-top: 1px solid var(--file-line, #e4e4e7);
}

.inspector-group {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-shrink: 0;
}

.inspector-actions-end {
  margin-left: auto;
}

.inspector-label {
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
  color: var(--file-muted, #71717a);
}

.color-picker {
  width: 20px;
  height: 20px;
  border: 0;
  padding: 0;
  border-radius: 4px;
  cursor: pointer;
  background: transparent;
}

.color-picker:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}

.color-presets {
  display: flex;
  align-items: center;
  gap: 3px;
}

.preset-btn {
  width: 14px;
  height: 14px;
  flex-shrink: 0;
  border-radius: 9999px;
  border: 1px solid rgba(0, 0, 0, 0.15);
  cursor: pointer;
  transition: transform 0.1s;
}

@media (hover: hover) {
  .preset-btn:hover:not(:disabled) {
    transform: scale(1.2);
  }
}

.preset-btn:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}

.option-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-block-size: 24px;
  font-size: 11px;
  font-weight: 500;
  line-height: 1;
  padding: 3px 6px;
  border-radius: 6px;
  background: var(--file-bg, #ffffff);
  color: var(--file-muted, #71717a);
  border: 1px solid var(--file-line, #e4e4e7);
  white-space: nowrap;
  flex-shrink: 0;
  cursor: pointer;
  transition: background-color 0.1s, color 0.1s, border-color 0.1s;
}

@media (hover: hover) {
  .option-pill:hover:not(:disabled) {
    background: var(--file-line, #e4e4e7);
    color: var(--file-ink, #18181b);
  }
}

.option-pill:disabled {
  opacity: 0.38;
  cursor: not-allowed;
}

.option-pill.is-selected {
  background: var(--file-ink, #18181b);
  border-color: var(--file-ink, #18181b);
  color: var(--file-ink-contrast, #ffffff);
}

.font-size-input {
  width: 44px;
  height: 24px;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  padding: 2px 4px;
  border-radius: 6px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-bg, #ffffff);
  color: inherit;
  text-align: center;
  outline: none;
}

.font-size-input:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.font-size-input:focus-visible {
  border-color: var(--file-focus, #a1a1aa);
}

.inspector-divider,
.toolbar-divider {
  width: 0;
  height: 14px;
  flex-shrink: 0;
  border-inline-start: 1px solid var(--file-line, #e4e4e7);
}

.selection-status {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: 0 0 180px;
  width: 180px;
  min-width: 180px;
  max-width: 180px;
  color: var(--file-muted, #71717a);
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
}

.status-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.selection-status.is-active {
  color: var(--file-ink, #18181b);
  font-weight: 600;
}

.status-dot {
  width: 6px;
  height: 6px;
  flex-shrink: 0;
  border-radius: 9999px;
  background: #cbd5e1;
}

.selection-status.is-active .status-dot {
  background: var(--file-ink, #18181b);
}

.design-actions {
  display: flex;
  align-items: center;
  flex: 1 1 auto;
  min-width: 0;
  flex-wrap: nowrap;
  gap: 6px;
  overflow-x: auto;
  scrollbar-width: none;
}

.design-actions::-webkit-scrollbar {
  display: none;
}

.design-actions.is-empty-actions {
  justify-content: flex-end;
}

.toolbar-inline-group,
.export-menu-group {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-shrink: 0;
}

.export-menu-group {
  margin-left: auto;
}

.mode-switch {
  display: flex;
  align-items: center;
  flex-shrink: 0;
  border: 1px solid var(--file-line, #e4e4e7);
  border-radius: 6px;
  padding: 1px;
  background: var(--file-tab, #f4f4f5);
}

.mode-switch button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-block-size: 22px;
  padding: 2px 7px;
  font-size: 11px;
  font-weight: 500;
  white-space: nowrap;
  border: 0;
  background: transparent;
  color: var(--file-muted, #71717a);
  border-radius: 4px;
  cursor: pointer;
}

.mode-switch button.is-selected {
  background: var(--file-bg, #ffffff);
  color: var(--file-ink, #18181b);
}

.undo-redo-group {
  display: flex;
  align-items: center;
  flex-shrink: 0;
  gap: 2px;
}

.undo-redo-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-inline-size: 24px;
  min-block-size: 24px;
  width: 24px;
  height: 24px;
  border-radius: 4px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-bg, #ffffff);
  color: var(--file-muted, #71717a);
  cursor: pointer;
}

@media (hover: hover) {
  .undo-redo-btn:hover:not(:disabled) {
    color: var(--file-ink, #18181b);
    border-color: var(--file-focus, #a1a1aa);
  }
}

.undo-redo-btn:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}

.design-floating-menu {
  padding: 4px;
  border-radius: 8px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-bg, #ffffff);
  box-shadow: 0 10px 24px rgba(0, 0, 0, 0.14);
  display: flex;
  flex-direction: column;
  gap: 2px;
  overflow-y: auto;
}

.floating-menu-divider {
  height: 0;
  margin: 2px 4px;
  border-top: 1px solid var(--file-line, #e4e4e7);
}

.insert-menu-item {
  text-align: left;
  font-size: 11px;
  padding: 5px 8px;
  border-radius: 5px;
  border: 0;
  background: transparent;
  color: inherit;
  white-space: nowrap;
  cursor: pointer;
}

@media (hover: hover) {
  .insert-menu-item:hover {
    background: var(--file-tab, #f4f4f5);
  }
}

.insert-menu-item.is-danger {
  color: #ef4444;
}

.btn-delete-element {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-block-size: 24px;
  font-size: 11px;
  font-weight: 500;
  white-space: nowrap;
  flex-shrink: 0;
  padding: 3px 8px;
  border-radius: 6px;
  border: 1px solid rgba(239, 68, 68, 0.3);
  background: rgba(239, 68, 68, 0.08);
  color: #ef4444;
  cursor: pointer;
}

@media (hover: hover) {
  .btn-delete-element:hover:not(:disabled) {
    background: rgba(239, 68, 68, 0.18);
  }
}

.btn-delete-element:disabled {
  opacity: 0.38;
  cursor: not-allowed;
}

.device-switch {
  display: flex;
  flex-shrink: 0;
  border: 1px solid var(--file-line, #e4e4e7);
  border-radius: 6px;
  padding: 1px;
  background: var(--file-tab, #f4f4f5);
}

.device-switch button {
  min-block-size: 22px;
  padding: 2px 6px;
  font-size: 11px;
  font-weight: 500;
  white-space: nowrap;
  border: 0;
  background: transparent;
  color: var(--file-muted, #71717a);
  border-radius: 4px;
  cursor: pointer;
}

.zoom-switch button {
  font-variant-numeric: tabular-nums;
}

.device-switch button:disabled {
  opacity: 0.38;
  cursor: not-allowed;
}

.device-switch button.is-selected {
  background: var(--file-bg, #ffffff);
  color: var(--file-ink, #18181b);
}

.btn-primary-action {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-block-size: 24px;
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
  flex-shrink: 0;
  padding: 4px 10px;
  border-radius: 6px;
  border: 0;
  background: var(--file-ink, #18181b);
  color: var(--file-ink-contrast, #ffffff);
  cursor: pointer;
}

@media (hover: hover) {
  .btn-primary-action:hover:not(:disabled) {
    background: var(--file-ink-hover, #27272a);
  }
}

.btn-primary-action:disabled {
  opacity: 0.4;
  cursor: default;
}

.btn-secondary-action {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-block-size: 24px;
  font-size: 11px;
  font-weight: 500;
  white-space: nowrap;
  flex-shrink: 0;
  padding: 4px 8px;
  border-radius: 6px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-tab, #f4f4f5);
  color: inherit;
  cursor: pointer;
}

.btn-secondary-action:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.btn-secondary-action.is-drawer-active {
  background: var(--file-ink, #18181b);
  border-color: var(--file-ink, #18181b);
  color: var(--file-ink-contrast, #ffffff);
}

.btn-counter-action {
  width: 64px;
  flex: 0 0 64px;
  gap: 4px;
}

.action-count-badge {
  font-size: 10px;
  line-height: 1;
  font-variant-numeric: tabular-nums;
  opacity: 0.78;
}

.design-top-bar button:focus-visible,
.design-inspector-bar button:focus-visible,
.design-floating-menu button:focus-visible {
  outline: 2px solid var(--file-focus, #a1a1aa);
  outline-offset: 1px;
}

.canvas-split-body {
  flex: 1;
  min-height: 0;
  display: flex;
  overflow: hidden;
}

.design-doc-status {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 72px;
  width: 72px;
  height: 22px;
  font-size: 11px;
  font-weight: 500;
  padding: 0 6px;
  border-radius: 999px;
  border: 1px solid var(--file-line, #e4e4e7);
  color: var(--file-muted, #71717a);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.design-doc-status.is-dirty {
  color: #b45309;
  border-color: #fde68a;
  background: #fef3c7;
}

.design-doc-status.is-saved,
.design-doc-status.is-agent {
  color: #047857;
  border-color: #a7f3d0;
  background: #ecfdf5;
}

.design-doc-status.is-error {
  color: #b91c1c;
  border-color: #fecaca;
  background: #fef2f2;
}

.canvas-toast {
  position: absolute;
  top: 10px;
  left: 50%;
  transform: translateX(-50%);
  z-index: 35;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  max-width: min(460px, calc(100% - 24px));
  padding: 6px 10px;
  border-radius: 8px;
  font-size: 12px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-bg, #ffffff);
  color: var(--file-ink, #18181b);
  box-shadow: 0 8px 20px rgba(0, 0, 0, 0.12);
}

.canvas-toast.is-error {
  border-color: #fecaca;
  background: #fef2f2;
  color: #b91c1c;
}

.canvas-toast-text {
  line-height: 1.4;
}

.canvas-toast-close {
  border: 0;
  background: transparent;
  color: inherit;
  opacity: 0.7;
  font-size: 14px;
  line-height: 1;
  padding: 0 2px;
  cursor: pointer;
}

@media (prefers-reduced-motion: reduce) {
  .preset-btn,
  .option-pill {
    transition: none;
  }
}

.canvas-viewport {
  position: relative;
  flex: 1;
  width: 100%;
  min-height: 0;
  overflow: auto;
  padding: 16px;
  display: flex;
  justify-content: center;
  align-items: flex-start;
  background-color: var(--file-tab, #f8fafc);
  background-image: radial-gradient(var(--file-line, #cbd5e1) 1px, transparent 1px);
  background-size: 18px 18px;
  user-select: none;
}

.canvas-viewport.is-dragging-over {
  background-color: var(--file-line, #e4e4e7);
}

.empty-workspace {
  width: 100%;
  max-width: 460px;
  margin: auto;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.empty-upload-card {
  width: 100%;
  border-radius: 16px;
  border: 1.5px dashed var(--file-focus, #cbd5e1);
  background: var(--file-bg, #ffffff);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 26px 20px;
  cursor: pointer;
}

.upload-icon-circle {
  width: 48px;
  height: 48px;
  border-radius: 9999px;
  background: var(--file-tab, #f4f4f5);
  color: var(--file-muted, #71717a);
  display: flex;
  align-items: center;
  justify-content: center;
}

.upload-cta-btn {
  font-size: 12px;
  font-weight: 600;
  padding: 6px 14px;
  border-radius: 8px;
  border: 0;
  background: var(--file-ink, #18181b);
  color: var(--file-ink-contrast, #ffffff);
  cursor: pointer;
}

.upload-cta-btn:hover {
  background: var(--file-ink-hover, #27272a);
}

.starter-templates-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.starter-templates-title {
  font-size: 11px;
  font-weight: 600;
  color: var(--file-muted, #71717a);
}

.starter-templates-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.starter-template-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 3px;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-bg, #ffffff);
  text-align: left;
  cursor: pointer;
  transition: border-color 0.15s;
}

.starter-template-card:hover {
  border-color: var(--file-focus, #a1a1aa);
}

.starter-template-name {
  font-size: 12px;
  font-weight: 600;
}

.starter-template-desc {
  font-size: 11px;
  color: var(--file-muted, #71717a);
}

.artboard-iframe-wrapper {
  position: relative;
  height: 100%;
  min-height: 540px;
  border-radius: 12px;
  background: #ffffff;
  border: 1px solid var(--file-line, #e2e8f0);
  box-shadow: 0 12px 32px -8px rgba(0, 0, 0, 0.1);
  overflow: hidden;
  transition: width 0.25s cubic-bezier(0.16, 1, 0.3, 1);
}

.artboard-iframe {
  width: 100%;
  height: 100%;
  border: 0;
  display: block;
  background: #ffffff;
}

.code-editor-pane {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--file-bg, #ffffff);
}

.code-editor-textarea {
  flex: 1;
  width: 100%;
  border: 0;
  padding: 12px 14px;
  resize: none;
  outline: none;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12px;
  line-height: 1.55;
  background: transparent;
  color: inherit;
}

.code-editor-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  padding: 8px 12px;
  border-top: 1px solid var(--file-line, #e4e4e7);
}

.design-bottom-dock {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px 12px;
  border-top: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-bg, #ffffff);
}

.breadcrumb-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
  font-size: 11px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
}

.breadcrumb-sep {
  color: var(--file-muted, #71717a);
}

.breadcrumb-node {
  border: 0;
  padding: 1px 5px;
  border-radius: 4px;
  background: transparent;
  color: var(--file-muted, #71717a);
  cursor: pointer;
}

.breadcrumb-node:hover {
  background: var(--file-tab, #f4f4f5);
  color: var(--file-ink, #18181b);
}

.breadcrumb-node.is-current {
  background: var(--file-tab, #f4f4f5);
  color: var(--file-ink, #18181b);
  font-weight: 600;
}

.ai-prompt-bar {
  display: flex;
  align-items: center;
  gap: 6px;
}

.ai-target-badge {
  flex-shrink: 0;
  max-width: 130px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 11px;
  font-weight: 600;
  padding: 3px 7px;
  border-radius: 6px;
  background: var(--file-tab, #f4f4f5);
  color: var(--file-ink, #18181b);
  border: 1px solid var(--file-line, #e4e4e7);
}

.ai-prompt-input {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  padding: 5px 9px;
  border-radius: 6px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-tab, #f4f4f5);
  color: inherit;
  outline: none;
}

.ai-prompt-input:focus-visible {
  border-color: var(--file-focus, #a1a1aa);
}

.ai-snapshot-toggle {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  color: var(--file-muted, #71717a);
  cursor: pointer;
  user-select: none;
  flex-shrink: 0;
}

.ai-snapshot-toggle input {
  margin: 0;
  cursor: pointer;
}

.ai-suggestion-row {
  display: flex;
  align-items: center;
  gap: 5px;
  overflow-x: auto;
}

.ai-suggestion-chip {
  flex-shrink: 0;
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 9999px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: transparent;
  color: var(--file-muted, #71717a);
  cursor: pointer;
}

.ai-suggestion-chip:hover {
  background: var(--file-tab, #f4f4f5);
  color: var(--file-ink, #18181b);
}

.paste-modal-backdrop {
  position: absolute;
  inset: 0;
  z-index: 50;
  background: rgba(0, 0, 0, 0.35);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
}

.paste-modal-card {
  width: 100%;
  max-width: 440px;
  border-radius: 12px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-bg, #ffffff);
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.paste-modal-header {
  font-size: 13px;
  font-weight: 600;
}

.paste-modal-textarea {
  width: 100%;
  min-height: 180px;
  padding: 8px 10px;
  border-radius: 8px;
  border: 1px solid var(--file-line, #e4e4e7);
  background: var(--file-tab, #f4f4f5);
  color: inherit;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12px;
  resize: vertical;
  outline: none;
}

.paste-modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.compare-viewports-grid {
  display: flex;
  align-items: stretch;
  gap: 16px;
  width: 100%;
  height: 100%;
  min-height: 520px;
  overflow-x: auto;
  padding: 4px;
}

.compare-pane {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--file-line, #e4e4e7);
  border-radius: 10px;
  background: #ffffff;
  overflow: hidden;
  box-shadow: 0 4px 16px rgba(0, 0, 0, 0.06);
}

.compare-pane-desktop {
  flex: 1 1 560px;
  min-width: 480px;
}

.compare-pane-mobile {
  flex: 0 0 390px;
  width: 390px;
}

.compare-pane-header {
  padding: 6px 10px;
  font-size: 11px;
  font-weight: 600;
  color: var(--file-muted, #71717a);
  background: var(--file-tab, #f4f4f5);
  border-bottom: 1px solid var(--file-line, #e4e4e7);
}

.compare-iframe {
  flex: 1;
  width: 100%;
  border: 0;
  background: #ffffff;
}
</style>
