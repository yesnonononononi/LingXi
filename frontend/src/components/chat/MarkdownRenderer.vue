<script setup lang="ts">
import {computed, inject, onMounted, ref, watch} from 'vue';
import type {MarkdownDocument} from '../../utils/markdown';
import {renderMarkdownDocument} from '../../utils/markdown';
import {preloadCodeLang} from '../../utils/codeHighlight';
import {
  LOCAL_FILE_DIR_ATTR,
  LOCAL_FILE_LINE_ATTR,
  LOCAL_FILE_LINE_END_ATTR,
  LOCAL_FILE_PATH_ATTR,
  LOCAL_IMAGE_FRAME_CLASS,
} from '../../utils/localFileLink';
import {revealFileInFolder} from '../../utils/platform';
import {getCachedLocalImageUrl, resolveLocalImageUrl} from '../../utils/localImageThumb';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import {useCopyFeedback} from '../../composables/useCopyFeedback';
import {useStreamingHeightFloor} from '../../composables/useStreamingHeightFloor';
import {useTheme} from '../../composables/useTheme';
import {useThinkingText} from '../../composables/useThinkingText';
import {t} from '../../i18n';
import MarkdownContent from './MarkdownContent';

const props = withDefaults(
  defineProps<{
    content?: string;
    /** 当前文档的本机绝对路径：传入后文档内的相对图片 / 链接按它所在目录解析。 */
    basePath?: string;
    isDark?: boolean;
    isThinking?: boolean;
    /** 过程文字只需要显现动画，不应复用正文的空内容占位。 */
    streaming?: boolean;
    /** 过程文本需要独立样式，避免影响最终正文。 */
    processText?: boolean;
    /** 思考内容独立弱化，正文与过程叙述保持各自样式。 */
    thinkingText?: boolean;
    /** 启用平滑流式吐字调度（正文与思考通用），按 32ms 逐帧平滑释放以避免网络突发分片顿挫。 */
    smoothStreaming?: boolean;
    /** 首帧携带首个未完结流式分片挂载时显式开启首包渐显；未传时按挂载是否为空判定。 */
    revealInitial?: boolean;
    /**
     * 空正文时的「正在等待模型响应」占位是否展示。
     *
     * <p>未传 = 沿用 isThinking（正文还在流式就是它）；调用方另有状态提示在场时显式关掉，
     * 保证同一时刻只有一条提示在说话（目前唯一场景：模型重试中的 ModelRetryNotice）。</p>
     */
    statusPlaceholder?: boolean;
  }>(),
  {
    content: '',
    basePath: undefined,
    isDark: undefined,
    isThinking: false,
    streaming: undefined,
    processText: false,
    thinkingText: false,
    smoothStreaming: false,
    revealInitial: undefined,
    statusPlaceholder: undefined
  }
);
const emit = defineEmits<{ 'content-rendered': [] }>();

const { isDark: globalIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? globalIsDark.value);
// 初次挂载时已有内容属于快照；只有从空正文开始接收的首批文字需要显现。
const revealInitial = props.revealInitial ?? !props.content;
const streaming = computed(() => props.streaming ?? props.isThinking);
const isPaced = computed(() => (props.thinkingText || props.smoothStreaming) && streaming.value);
const displayedContent = useThinkingText(() => props.content || '', () => isPaced.value);
watch(displayedContent, () => {
  if (props.thinkingText || props.smoothStreaming) emit('content-rendered');
}, { flush: 'post' });

/** 围栏语法包加载完成后推一格，触发文档重渲染补上颜色。 */
const highlightRevision = ref(0);
const markdownDocument = computed(() => {
  void highlightRevision.value;
  return renderMarkdownDocument(displayedContent.value, streaming.value, isDark.value, {basePath: props.basePath});
});
const renderedHtml = computed(() => markdownDocument.value.html);
/**
 * 空正文占位是否说话：前提仍是「正在生成」，最终由调用方裁决是否让位（见 statusPlaceholder）。
 *
 * <p>抽成 computed 而不写在模板里，是因为这句话有两个输入，写成一长串表达式后
 * 回归用例只能靠通配符凑，说不清「到底哪一条守卫丢了」。</p>
 */
const statusPlaceholderVisible = computed(() => props.isThinking && (props.statusPlaceholder ?? true));

/**
 * 围栏语法包是异步加载的：首次遇到某种语言时先出纯文本，加载完再重渲染一次把颜色补上——
 * 着色本身必须同步，否则代码块会被摘出流式显现。
 *
 * <p>待加载语言跟着**本次渲染结果**走（`document.pendingLangs`），不用全局集合：多个渲染器
 * 渲染同一段正文时，谁都不能把别人的待加载语言抢走，否则被抢的那个会永久停在纯文本上。</p>
 */
const ensureCodeLangs = (document: MarkdownDocument): void => {
  if (!document.pendingLangs.length) return;
  void Promise.all(document.pendingLangs.map(preloadCodeLang)).then(() => {
    highlightRevision.value++;
  });
};
watch(markdownDocument, ensureCodeLangs);

/**
 * 挂载时必须主动消费一次。
 *
 * <p>`watch` 不是 immediate：注册时它会先求值一次 computed，那次就已经产出了带 `pendingLangs` 的文档
 * 并被缓存；模板随后读的是同一份缓存，computed 不再变化，watch 也就永远不会触发 ——
 * 历史消息（挂载即完整、后续没有内容变化）因此永久停在纯文本上，只有流式消息因为每帧内容都变
 * 才被顺带修好。这一行就是「重启客户端后旧消息仍然全灰」的根因。</p>
 */
onMounted(() => ensureCodeLangs(markdownDocument.value));

// 普通代码块由 Markdown 生成，事件委托可以复用同一套复制反馈。
const { copy: copyRaw } = useCopyFeedback();

/** 预览通道由宿主（ChatView）provide；独立挂载（组件单测、导出预览）时没有，点击就只是无操作。 */
const openFilePreview = inject(FILE_PREVIEW_KEY, null);
const localImageSelector = `.${LOCAL_IMAGE_FRAME_CLASS}`;
/** 本机文件目标统一在这个属性上收口：本地链接、图框、代码块标题、原始 HTML 的相对链接与图片。 */
const localFileSelector = `[${LOCAL_FILE_PATH_ATTR}]`;

/* ============================ 本地图片 ============================ */

const containerRef = ref<HTMLElement>();
const bodyRef = ref<HTMLElement>();

/**
 * 流式渲染单调最小高度底线：统一收口到 MarkdownRenderer，同时覆盖过程区流式文本
 * （process-text）与正文区（MessageBodyDefault），避免语法闭合引起瞬时缩高塌陷。
 */
const {style: streamingFloorStyle} = useStreamingHeightFloor({
  target: containerRef,
  active: () => Boolean(streaming.value && renderedHtml.value),
});

/**
 * 给正文里的本地图片补上缩略地址。
 *
 * <p>只在**非流式**时做：流式期间每帧都会换一份 HTML，逐帧读盘既拖慢渲染也毫无意义，
 * 收到完整正文后再一次性补即可。地址由 `localImageThumb` 缓存，重渲染不会重复读盘。</p>
 *
 * <p>路径挂在两个位置：Markdown 图片的图框（`span.lx-local-image-frame`），
 * 以及原始 HTML 的相对 `<img>`（渲染期直接把路径写在 img 自己身上）。</p>
 */
const hydrateLocalImages = async (): Promise<void> => {
  const root = bodyRef.value;
  if (!root || streaming.value) return;
  const targets = [...root.querySelectorAll<HTMLImageElement>('img:not([src])')];
  const pendingTargets: Array<{image: HTMLImageElement; frame: HTMLElement | null; path: string}> = [];
  for (const image of targets) {
    const frame = image.closest<HTMLElement>(localImageSelector);
    const path = frame?.getAttribute(LOCAL_FILE_PATH_ATTR) ?? image.getAttribute(LOCAL_FILE_PATH_ATTR);
    if (!path) continue;
    // 命中内存缓存时同步回填 src，保证虚拟滚动重挂首帧不经 display:none 塌陷再撑高。
    const cached = getCachedLocalImageUrl(path);
    if (cached) {
      image.src = cached;
    } else {
      pendingTargets.push({image, frame, path});
    }
  }
  for (const {image, frame, path} of pendingTargets) {
    const url = await resolveLocalImageUrl(path);
    if (url) {
      image.src = url;
    } else if (frame) {
      // 读不到（路径失效或非图片）：图框留文件名占位，别显示一个破图标。
      frame.classList.add('is-failed');
    }
  }
};

// 首次挂载的正文不会再触发 watch（内容没变），静态消息必须靠挂载时补一次
onMounted(() => void hydrateLocalImages());
// document 变化后补图；流式结束那一帧也要补（html 不再变化，不会再触发上一次 watch）
watch([renderedHtml, streaming], () => void hydrateLocalImages(), {flush: 'post'});

/**
 * 本地文件链接：唤起右侧预览面板并定位到行。
 *
 * <p>不传 sessionId —— 能走到这里的只有绝对路径（见 utils/localFileLink.ts 的判定），
 * 主进程直接读盘，不需要会话与工作区上下文。</p>
 */
const openLocalFileLink = (element: Element): void => {
  const path = element.getAttribute(LOCAL_FILE_PATH_ATTR);
  if (!path) return;
  if (element.getAttribute(LOCAL_FILE_DIR_ATTR) === 'true') {
    void revealFileInFolder(path);
    return;
  }
  if (!openFilePreview) return;
  const line = Number(element.getAttribute(LOCAL_FILE_LINE_ATTR) ?? '');
  const endLine = Number(element.getAttribute(LOCAL_FILE_LINE_END_ATTR) ?? '');
  const validLine = Number.isFinite(line) && line >= 1 ? line : undefined;
  const validEndLine = validLine && Number.isFinite(endLine) && endLine >= validLine ? endLine : undefined;
  openFilePreview({ path, line: validLine, endLine: validEndLine, source: 'link' });
};

/** 文档内 `#标题` 链接：滚到本渲染器里的对应标题，不改应用路由。 */
const scrollToHeading = (href: string | null): void => {
  const root = bodyRef.value;
  if (!root || !href) return;
  let id = href.replace(/^#/, '');
  try {
    id = decodeURIComponent(id);
  } catch {
    // 裸 `%` 的锚点解码会抛错，原样比对即可。
  }
  if (!id) return;
  const heading = [...root.querySelectorAll('[id]')].find(element => element.id === id);
  heading?.scrollIntoView({block: 'start', behavior: 'smooth'});
};

/** 没有 href 的链接浏览器不会自己激活，键盘 Enter/空格得自己补上；图片框同理。 */
const handleContainerKeydown = (event: KeyboardEvent): void => {
  if (event.key !== 'Enter' && event.key !== ' ') return;
  const target = event.target instanceof Element ? event.target.closest(localFileSelector) : null;
  if (!target) return;
  event.preventDefault();
  openLocalFileLink(target);
};

const handleContainerClick = async (event: MouseEvent) => {
  const target = event.target as HTMLElement;
  const anchor = target.closest('a[href^="#"]');
  if (anchor) {
    event.preventDefault();
    event.stopPropagation();
    scrollToHeading(anchor.getAttribute('href'));
    return;
  }
  // 本机文件目标（图框、本地链接、代码块标题、原始 HTML 的相对链接与图片）都在一个属性上收口。
  const localFile = target.closest(localFileSelector);
  if (localFile) {
    // 拦下来交给预览面板，别让外层再按「打开链接」处理一次。
    event.preventDefault();
    event.stopPropagation();
    openLocalFileLink(localFile);
    return;
  }
  const closeTermMenus = (except?: Element | null): void => {
    const root = bodyRef.value;
    if (!root) return;
    root.querySelectorAll('.lx-term-menu').forEach(menu => {
      if (menu === except) return;
      (menu as HTMLElement).hidden = true;
      const block = menu.closest('.code-block');
      block?.classList.remove('has-menu-open');
      block?.querySelector('.term-menu-btn')?.setAttribute('aria-expanded', 'false');
    });
  };
  const termMenuBtn = target.closest('.term-menu-btn') as HTMLElement | null;
  if (termMenuBtn) {
    event.stopPropagation();
    const wrap = termMenuBtn.closest('.lx-term-menu-wrap');
    const menu = wrap?.querySelector('.lx-term-menu') as HTMLElement | null;
    if (!menu) return;
    const willOpen = Boolean(menu.hidden);
    closeTermMenus(willOpen ? menu : null);
    menu.hidden = !willOpen;
    termMenuBtn.setAttribute('aria-expanded', willOpen ? 'true' : 'false');
    termMenuBtn.closest('.code-block')?.classList.toggle('has-menu-open', willOpen);
    return;
  }
  const termInsertBtn = target.closest('.term-insert-btn') as HTMLElement | null;
  if (termInsertBtn) {
    event.stopPropagation();
    closeTermMenus();
    const encoded = termInsertBtn.getAttribute('data-code');
    if (!encoded) return;
    window.dispatchEvent(new CustomEvent('lx:terminal-command', {
      detail: {
        action: 'insert',
        shell: termInsertBtn.getAttribute('data-shell') || 'shell',
        command: decodeURIComponent(encoded)
      }
    }));
    const prevText = termInsertBtn.textContent;
    termInsertBtn.textContent = '已填入';
    setTimeout(() => { termInsertBtn.textContent = prevText; }, 1500);
    return;
  }
  const termRunBtn = target.closest('.term-run-btn') as HTMLElement | null;
  if (termRunBtn) {
    event.stopPropagation();
    closeTermMenus();
    const confirmBar = termRunBtn.closest('.code-block')?.querySelector('.lx-term-confirm') as HTMLElement | null;
    if (confirmBar) confirmBar.hidden = !confirmBar.hidden;
    return;
  }
  const termCancelBtn = target.closest('.lx-term-cancel-btn') as HTMLElement | null;
  if (termCancelBtn) {
    event.stopPropagation();
    const confirmBar = termCancelBtn.closest('.lx-term-confirm') as HTMLElement | null;
    if (confirmBar) confirmBar.hidden = true;
    return;
  }
  const termConfirmGo = target.closest('.lx-term-confirm-go') as HTMLElement | null;
  if (termConfirmGo) {
    event.stopPropagation();
    const confirmBar = termConfirmGo.closest('.lx-term-confirm') as HTMLElement | null;
    if (confirmBar) confirmBar.hidden = true;
    const encoded = termConfirmGo.getAttribute('data-code');
    if (!encoded) return;
    window.dispatchEvent(new CustomEvent('lx:terminal-command', {
      detail: {
        action: 'run',
        shell: termConfirmGo.getAttribute('data-shell') || 'shell',
        command: decodeURIComponent(encoded)
      }
    }));
    return;
  }
  if (!target.closest('.lx-term-menu-wrap')) closeTermMenus();
  const btn = target.closest('.copy-code-btn') as HTMLElement;
  if (!btn) return;

  event.stopPropagation();
  let encoded = btn.getAttribute('data-code');
  if ((props.thinkingText && displayedContent.value !== props.content) || (props.smoothStreaming && displayedContent.value !== props.content)) {
    // 复制必须取已收到的完整代码，不能把显示游标当成消息真值。
    const container = event.currentTarget as HTMLElement;
    const index = [...container.querySelectorAll('.copy-code-btn[data-code]')].indexOf(btn);
    const template = document.createElement('template');
    template.innerHTML = renderMarkdownDocument(props.content || '', streaming.value, isDark.value, {basePath: props.basePath}).html;
    encoded = template.content.querySelectorAll('.copy-code-btn[data-code]')[index]?.getAttribute('data-code') ?? encoded;
  }
  if (!encoded) return;

  const rawCode = decodeURIComponent(encoded);
  if (!(await copyRaw(rawCode))) return;
  const textSpan = btn.querySelector('.copy-text') as HTMLElement;
  if (textSpan) {
    const originalText = textSpan.textContent;
    textSpan.textContent = t('common.copied');
    btn.classList.add('!text-lx-success');
    setTimeout(() => {
      textSpan.textContent = originalText;
      btn.classList.remove('!text-lx-success');
    }, 2000);
  }
};
</script>

<template>
  <div
    ref="containerRef"
    class="markdown-container markdown-stream-flow select-text"
    :class="[
      'text-lx-primary-soft',
      { 'is-streaming': props.isThinking }
    ]"
    :style="streamingFloorStyle"
    @click="handleContainerClick"
    @keydown="handleContainerKeydown"
  >
    <div
      v-if="renderedHtml"
      ref="bodyRef"
      class="markdown-body"
      :class="{ 'markdown-body--process': props.processText, 'markdown-body--thinking': props.thinkingText }"
    >
      <MarkdownContent :document="markdownDocument" :is-dark="isDark" :streaming="streaming" :reveal-initial="revealInitial" />
    </div>
    
    <!-- 空正文时用文字提示工作状态，避免光条难以辨认；字号与过程区同类占位一致（不抢正文的视觉权重）。 -->
    <div
      v-if="statusPlaceholderVisible && !renderedHtml"
      class="flex items-center select-none"
      role="status"
    >
      <span class="text-lx-fs-md font-medium tracking-wide lx-sweep-text">{{ t('chat.message.awaitModelResponse') }}</span>
    </div>
  </div>
</template>

<style scoped>
.markdown-container {
  width: 100%;
}
</style>
