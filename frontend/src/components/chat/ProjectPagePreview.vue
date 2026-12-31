<script setup lang="ts">
/** 原生视图不参与 DOM 排版，面板只同步占位区域与可见性。 */
import {computed, inject, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {t} from '../../i18n';
import {isViewportVisible} from '../../utils/viewport';
import {useBrowserBookmarks} from '../../composables/useBrowserBookmarks';
import {useProjectPagePreview} from '../../composables/useProjectPagePreview';
import type {ProjectPageTab} from '../../types/projectPagePreview';
import {PROJECT_PAGE_PREVIEW_KEY} from '../../types/projectPagePreview';
import type {FilePreviewTab} from '../../types/filePreview';
import type {PlanPreviewTab} from '../../types/previewPanel';
import NewPreviewTabView from './NewPreviewTabView.vue';
import LxInput from '../common/LxInput.vue';

const props = withDefaults(defineProps<{
  active?: boolean;
  sliding?: boolean;
  hideWhileSliding?: boolean;
  slideInsetLeft?: number;
  hideTabBar?: boolean;
  fileTabs?: FilePreviewTab[];
  planTabs?: PlanPreviewTab[];
  isDark?: boolean;
}>(), {active: true, sliding: false, hideWhileSliding: true, slideInsetLeft: 0, hideTabBar: false});

const emit = defineEmits<{
  (e: 'openFiles'): void;
  (e: 'openReview'): void;
  (e: 'activateFile', id: string): void;
  (e: 'activatePlan', id: string): void;
}>();
const preview = inject(PROJECT_PAGE_PREVIEW_KEY, null) ?? useProjectPagePreview();
const { bookmarks, isBookmarked, toggleBookmark, removeBookmark, updateBookmarkMeta } = useBrowserBookmarks();
const bookmarksOpen = ref(false);
const bookmarkControlRef = ref<HTMLElement | null>(null);
const nativeAvailable = typeof window.desktopAPI?.projectPage?.command === 'function';
const hasNativeBookmarksBridge = nativeAvailable && typeof preview.openBookmarksOverlay === 'function';
const frameArea = ref<HTMLElement | null>(null);
const tabsBar = ref<HTMLElement | null>(null);
const addressField = ref<{ focus: () => void } | null>(null);
let animationFrame = 0;
let resizeObserver: ResizeObserver | undefined;
let mutationObserver: MutationObserver | undefined;
let globalListenersBound = false;
let mounted = false;
let lastLayout = '';

const isPageActive = computed<boolean>(() => Boolean(props.active && preview.open.value));

const syncViewport = (): void => {
  animationFrame = 0;
  const element = frameArea.value;
  if (!element) return;
  // 主窗口隐藏到托盘或最小化期间保留原生视图现有布局，不下发 visible: false 拆掉子 WebView，
  // 避免应用浮现瞬间出现异步重显闪烁。
  if (!isViewportVisible()) return;
  let layout: {visible: boolean; bounds: {x: number; y: number; width: number; height: number}};
  if (!isPageActive.value) {
    // 非网页模式（如源码预览）直接发一次隐藏指令并跳过 getBoundingClientRect / 全树 querySelectorAll。
    layout = {visible: false, bounds: {x: 0, y: 0, width: 0, height: 0}};
  } else {
    const rect = element.getBoundingClientRect();
    // 原生视图位于 DOM 上方；全屏/整块模态弹窗显示期间隐藏。
    // 收藏列表在桌面端走独立的顶层原生浮层（WebView 覆盖层），既不隐藏网页视图（0 白屏），也不挤占布局（0 压缩）。
    const modalOpen = Array.from(document.querySelectorAll<HTMLElement>('[aria-modal="true"], dialog[open]'))
      .some(modal => modal.getClientRects().length > 0 && getComputedStyle(modal).visibility !== 'hidden');
    layout = {
      visible: rect.width > 2 && rect.height > 2 && !modalOpen && getComputedStyle(element).visibility !== 'hidden',
      bounds: {x: rect.x + 1, y: rect.y + 1, width: Math.max(0, rect.width - 2), height: Math.max(0, rect.height - 2)},
    };
  }
  const signature = JSON.stringify([preview.generation.value, layout]);
  if (signature === lastLayout) return;
  lastLayout = signature;
  preview.updateLayout(layout);
};

/**
 * 标签居中只更新容器 scrollLeft，不调用 scrollIntoView 避免祖先窗口横向漂移。
 *
 * <p>容器必须取标签栏本身：`#page-tab-*` 是标签内的按钮，`parentElement` 只是
 * `.page-tab`（不可滚动），往它上面写 scrollLeft 等于什么都没做 —— 面板被拖窄后
 * 当前标签就停在可视区外。位置用两边 getBoundingClientRect 求差，不依赖 offsetParent。</p>
 */
const scrollActiveTabIntoView = (): void => {
  const activeId = preview.activeTabId.value;
  if (!activeId) return;
  const tabEl = document.getElementById(`page-tab-${activeId}`);
  const container = tabsBar.value;
  if (!tabEl || !container) return;
  // 关闭按钮与标签同属 .page-tab，取外层标签框保证按钮一起进入可视区。
  const tabBox = (tabEl.closest('.page-tab') as HTMLElement | null) ?? tabEl;
  const tabRect = tabBox.getBoundingClientRect();
  const barRect = container.getBoundingClientRect();
  if (tabRect.left < barRect.left) {
    container.scrollLeft -= barRect.left - tabRect.left;
  } else if (tabRect.right > barRect.right) {
    container.scrollLeft += tabRect.right - barRect.right;
  }
};

const scheduleViewport = (): void => {
  if (props.sliding) return;
  if (!animationFrame) animationFrame = requestAnimationFrame(syncViewport);
};

/** 仅在网页视图真正处于激活态时才挂载全局监听，避免源码预览等模式被全树 MutationObserver 与 transitionend 拖慢。 */
const bindGlobalViewportListeners = (): void => {
  if (globalListenersBound || !mounted) return;
  globalListenersBound = true;
  mutationObserver = new MutationObserver(scheduleViewport);
  mutationObserver.observe(document.body, {subtree: true, childList: true, attributes: true,
    attributeFilter: ['class', 'style', 'hidden', 'open', 'aria-modal']});
  window.addEventListener('resize', scheduleViewport);
  window.addEventListener('scroll', scheduleViewport, true);
  document.addEventListener('transitionend', scheduleViewport, true);
  document.addEventListener('visibilitychange', scheduleViewport);
};

const unbindGlobalViewportListeners = (): void => {
  if (!globalListenersBound) return;
  globalListenersBound = false;
  mutationObserver?.disconnect();
  mutationObserver = undefined;
  window.removeEventListener('resize', scheduleViewport);
  window.removeEventListener('scroll', scheduleViewport, true);
  document.removeEventListener('transitionend', scheduleViewport, true);
  document.removeEventListener('visibilitychange', scheduleViewport);
};

/**
 * 面板几何过渡期间**停止同步原生视图**。
 *
 * <p>原生网页视图浮在 DOM 之上、按窗口坐标定位，既不参与 CSS 过渡，也不受
 * `overflow: hidden` 裁切 —— 过渡期间宿主矩形每帧都变，每帧推一次 IPC 只会看到一个
 * 跟不上动画、在面板边界外乱跳的黑块。所以过渡期间先让它隐藏、落定后再按最终位置亮出来：
 * 面板自身的滑动/拖拽与侧栏开合带动的最大化面板改宽，都由面板汇总进 `sliding`。</p>
 */
const applySliding = (sliding: boolean): void => {
  if (sliding) {
    if (animationFrame) { cancelAnimationFrame(animationFrame); animationFrame = 0; }
    if (props.hideWhileSliding) {
      // 滑动隐藏直接向主进程发了 visible: false，必须让 lastLayout 失效，否则滑完若尺寸未变会命中旧缓存跳过重显。
      lastLayout = '';
      preview.updateLayout({visible: false, bounds: {x: 0, y: 0, width: 0, height: 0}});
      return;
    }
    // 侧栏开合期间保留原生网页可见（避免整页白闪）：
    // - 收起时维持当前区域静止，落定后再一次性扩满；
    // - 展开时先按目标左侧留白收窄，防止浮在 DOM 之上的原生 WebView2 遮住滑入中的侧栏。
    if (props.slideInsetLeft > 0 && isPageActive.value && isViewportVisible() && frameArea.value) {
      const rect = frameArea.value.getBoundingClientRect();
      const nextWidth = Math.max(0, rect.width - 2 - props.slideInsetLeft);
      if (nextWidth > 2 && rect.height > 2) {
        lastLayout = '';
        preview.updateLayout({
          visible: true,
          bounds: {
            x: rect.x + 1 + props.slideInsetLeft,
            y: rect.y + 1,
            width: nextWidth,
            height: Math.max(0, rect.height - 2),
          },
        });
      }
    }
    return;
  }
  scheduleViewport();
};
watch(() => props.sliding, applySliding);

watch(isPageActive, active => {
  if (active) bindGlobalViewportListeners();
  else unbindGlobalViewportListeners();
});

watch(() => [props.active, preview.open.value, preview.generation.value, preview.activeTabId.value, preview.committedUrl.value], () => {
  if (!preview.open.value || !props.active) lastLayout = '';
  scheduleViewport();
  scrollActiveTabIntoView();
}, {flush: 'post'});
onMounted(() => {
  mounted = true;
  resizeObserver = new ResizeObserver(() => {
    if (!isPageActive.value) return;
    scheduleViewport();
    // 面板被拖窄时标签栏自身变窄，但没有任何状态变化会触发重排滚位：
    // 必须盯住标签栏自己的宽度，并在布局落定后的下一帧再算一次。
    requestAnimationFrame(scrollActiveTabIntoView);
  });
  if (frameArea.value) resizeObserver.observe(frameArea.value);
  if (tabsBar.value) resizeObserver.observe(tabsBar.value);
  if (isPageActive.value) bindGlobalViewportListeners();
  scheduleViewport();
});
onBeforeUnmount(() => {
  mounted = false;
  if (animationFrame) cancelAnimationFrame(animationFrame);
  resizeObserver?.disconnect();
  unbindGlobalViewportListeners();
  lastLayout = '';
  preview.updateLayout({visible: false, bounds: {x: 0, y: 0, width: 0, height: 0}});
});

const {
  tabs,
  activeTabId,
  activeTab,
  createTab,
  activateTab,
  closeTab,
  goBack,
  goForward,
  stop,
  addressInput,
  committedUrl,
  addressError,
  diagnoseText,
  openAddress,
  updateAddress,
  reload,
} = preview;

const resolveTabTitle = (tab: ProjectPageTab): string => {
  if (tab.title) return tab.title;
  if (tab.url) return new URL(tab.url).hostname;
  return t('projectPagePreview.newTab');
};
const moveTab = (direction: number): void => {
  if (!tabs.value.length) return;
  const index = tabs.value.findIndex(tab => tab.id === activeTabId.value);
  const target = tabs.value[(index + direction + tabs.value.length) % tabs.value.length];
  if (target) activateTab(target.id);
};
watch(activeTabId, async () => {
  const keyboardFocus = document.activeElement?.closest('.page-tabs');
  await nextTick();
  const button = document.getElementById(`page-tab-${activeTabId.value}`);
  scrollActiveTabIntoView();
  if (!committedUrl.value) addressField.value?.focus();
  else if (keyboardFocus) button?.focus();
});

/** 用户未手动点击「人工接管」且未处于人工等待态时，锁定工具栏避免误操作 Agent 正在控制的标签页。 */
const isAgentLocked = computed(() => Boolean(
  (activeTab.value?.agentGlowActive || activeTab.value?.agentBusy)
  && !activeTab.value?.agentPaused
  && !activeTab.value?.agentWaitingUser
));

const onAddressInput = (event: Event): void => {
  const target = event.target as HTMLInputElement | null;
  updateAddress(target ? target.value : '');
};

const submit = (): void => {
  openAddress(addressInput.value);
};

const currentBookmarked = computed<boolean>(() => isBookmarked(committedUrl.value));

watch(
  () => [activeTab.value?.url, activeTab.value?.favicon, activeTab.value?.title] as const,
  ([url, favicon, title]) => {
    if (url && favicon) updateBookmarkMeta({url, title, favicon});
  },
);

const toggleCurrentBookmark = (): void => {
  if (!committedUrl.value) return;
  toggleBookmark({
    url: committedUrl.value,
    title: activeTab.value?.title,
    favicon: activeTab.value?.favicon,
  });
};

const openBookmarkedUrl = (url: string): void => {
  bookmarksOpen.value = false;
  // 书签是「打开一个网页」：不就地覆盖当前标签，交给主进程判定空白/同址复用还是新开。
  openAddress(url, {reuseTab: false});
};

const toggleBookmarks = (): void => {
  bookmarksOpen.value = !bookmarksOpen.value;
};

// 只有真实显示原生网页 WebView 时才启用原生书签浮层防遮挡；空白/新建标签页直接走 DOM 弹窗（0 延迟）。
const useNativeBookmarksOverlay = computed<boolean>(() =>
  hasNativeBookmarksBridge && isPageActive.value && Boolean(committedUrl.value),
);

let bookmarksOverlaySeq = 0;

const syncNativeBookmarksOverlay = async (): Promise<void> => {
  if (!useNativeBookmarksOverlay.value || !bookmarksOpen.value) return;
  const seq = ++bookmarksOverlaySeq;
  const rect = bookmarkControlRef.value?.getBoundingClientRect();
  const ok = await preview.openBookmarksOverlay?.({
    anchor: {
      right: rect ? rect.right : window.innerWidth - 16,
      top: rect ? rect.bottom + 6 : 84,
    },
    bookmarks: bookmarks.value.map(item => ({url: item.url, title: item.title, favicon: item.favicon})),
    labels: {
      title: t('projectPagePreview.bookmarksLabel'),
      emptyText: t('projectPagePreview.bookmarksEmpty'),
      removeLabel: t('projectPagePreview.removeNamedBookmark', {name: '{name}'}),
    },
    isDark: Boolean(props.isDark),
  });
  if (seq === bookmarksOverlaySeq && ok === false && bookmarksOpen.value && useNativeBookmarksOverlay.value) {
    bookmarksOpen.value = false;
  }
};

const handleOutsidePointerDown = (event: PointerEvent): void => {
  if (!bookmarksOpen.value) return;
  const target = event.target as Node | null;
  if (target && bookmarkControlRef.value?.contains(target)) return;
  bookmarksOpen.value = false;
};

const unsubscribeBookmarksAction = preview.onBookmarksAction?.((event) => {
  if (event.action === 'open') {
    bookmarksOpen.value = false;
    if (event.url) openAddress(event.url, {reuseTab: false});
  } else if (event.action === 'remove') {
    if (event.url) removeBookmark(event.url);
  } else if (event.action === 'close') {
    bookmarksOpen.value = false;
  }
});

watch(bookmarksOpen, (isOpen) => {
  if (isOpen) {
    void syncNativeBookmarksOverlay();
    window.addEventListener('pointerdown', handleOutsidePointerDown);
  } else {
    bookmarksOverlaySeq++;
    preview.closeBookmarksOverlay?.();
    window.removeEventListener('pointerdown', handleOutsidePointerDown);
  }
});

watch(
  [bookmarks, () => props.isDark],
  () => {
    if (bookmarksOpen.value && useNativeBookmarksOverlay.value) {
      void syncNativeBookmarksOverlay();
    }
  },
  {deep: true},
);

watch([() => preview.activeTabId.value, () => preview.open.value, () => props.active, useNativeBookmarksOverlay], () => {
  if (bookmarksOpen.value) bookmarksOpen.value = false;
});

onBeforeUnmount(() => {
  unsubscribeBookmarksAction?.();
  preview.closeBookmarksOverlay?.();
  window.removeEventListener('pointerdown', handleOutsidePointerDown);
});
</script>

<template>
  <div class="project-page-preview">
    <div v-if="!hideTabBar" class="tab-bar">
      <div ref="tabsBar" class="page-tabs" role="tablist" :aria-label="t('projectPagePreview.tabsLabel')"
        @keydown.right.prevent="moveTab(1)" @keydown.left.prevent="moveTab(-1)">
        <div v-for="tab in tabs" :key="tab.id" class="page-tab" :class="{'is-active': tab.id === activeTabId}" role="presentation">
          <button :id="`page-tab-${tab.id}`" type="button" role="tab" class="tab-label" :aria-selected="tab.id === activeTabId"
            :tabindex="tab.id === activeTabId ? 0 : -1" aria-controls="project-page-viewport" :title="tab.url || resolveTabTitle(tab)"
            @click="activateTab(tab.id)" @auxclick.middle.prevent="closeTab(tab.id)">
            <span v-if="tab.isLoading" class="tab-spinner" aria-hidden="true"></span>
            <span v-else class="tab-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6"><circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c5 5 5 13 0 18-5-5-5-13 0-18"/></svg>
              <img v-if="tab.favicon" :key="tab.favicon" :src="tab.favicon" alt="" referrerpolicy="no-referrer" @error="($event.target as HTMLImageElement).hidden = true" />
            </span>
            <span class="tab-title">{{ resolveTabTitle(tab) }}</span>
            <span
              v-if="tab.agentGlowActive || tab.agentBusy || tab.agentPaused || tab.agentWaitingUser"
              class="tab-agent-dot"
              :class="{ 'is-waiting': tab.agentWaitingUser, 'is-paused': !tab.agentWaitingUser && tab.agentPaused }"
              :title="tab.agentWaitingUser ? '等待操作' : (tab.agentPaused ? '人工接管中' : 'AI 操控中')"
              aria-hidden="true"
            ></span>
          </button>
          <button type="button" class="close-page-tab" :aria-label="t('projectPagePreview.closeTab', {name: resolveTabTitle(tab)})" @click="closeTab(tab.id)">×</button>
        </div>
      </div>
      <button type="button" class="new-page-tab" :disabled="!nativeAvailable" :aria-label="t('projectPagePreview.newTab')" :title="t('projectPagePreview.newTab')" @click="createTab">＋</button>
    </div>
    <form class="address-bar" :class="{ 'is-agent-locked': isAgentLocked }" @submit.prevent="submit">
      <button type="button" class="navigation-button" :disabled="isAgentLocked || !activeTab?.canGoBack" :aria-label="t('projectPagePreview.back')" :title="t('projectPagePreview.back')" @click="goBack">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="m12 5-7 7 7 7M5 12h15"/></svg>
      </button>
      <button type="button" class="navigation-button" :disabled="isAgentLocked || !activeTab?.canGoForward" :aria-label="t('projectPagePreview.forward')" :title="t('projectPagePreview.forward')" @click="goForward">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="m12 5 7 7-7 7M19 12H4"/></svg>
      </button>
      <button v-if="activeTab?.isLoading" type="button" class="navigation-button" :disabled="isAgentLocked" :aria-label="t('projectPagePreview.stop')" :title="t('projectPagePreview.stop')" @click="stop">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="m6 6 12 12M6 18 18 6"/></svg>
      </button>
      <button v-else type="button" class="navigation-button" :disabled="isAgentLocked || !nativeAvailable || !committedUrl" :aria-label="t('projectPagePreview.reload')" :title="t('projectPagePreview.reload')" @click="reload">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M20 7v5h-5M20 12a8 8 0 1 0-2 5M20 7v5"/></svg>
      </button>
      <!-- 地址输入：右箭头内嵌在输入框末尾（不再是独立「打开」按钮，省一行宽度给窄面板） -->
      <div class="address-field">
        <LxInput
          ref="addressField"
          class="address-input"
          type="text"
          name="project-page-address"
          autocomplete="off"
          spellcheck="false"
          variant="plain"
          size="md"
          :disabled="isAgentLocked"
          :model-value="addressInput"
          :label="t('projectPagePreview.addressAria')"
          :title="isAgentLocked ? 'AI 操控中，请先点击「人工接管」' : t('projectPagePreview.addressAria')"
          :placeholder="isAgentLocked ? 'AI 操控中 · 点击「人工接管」后可输入地址' : t('projectPagePreview.addressPlaceholder')"
          :aria-invalid="addressError ? 'true' : 'false'"
          @input="onAddressInput"
        />
        <button type="submit" class="address-go" :disabled="isAgentLocked || !nativeAvailable || !activeTabId"
          :aria-label="t('projectPagePreview.openAddress')" :title="t('projectPagePreview.openAddress')">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m9 5 7 7-7 7"/></svg>
        </button>
      </div>
      <div ref="bookmarkControlRef" class="bookmark-controls">
        <button
          type="button"
          class="bookmark-icon-btn"
          :class="{ 'is-bookmarked': currentBookmarked }"
          data-testid="page-bookmark-toggle"
          :disabled="isAgentLocked || !committedUrl"
          :aria-pressed="currentBookmarked"
          :aria-label="currentBookmarked ? t('projectPagePreview.removeBookmark') : t('projectPagePreview.addBookmark')"
          :title="currentBookmarked ? t('projectPagePreview.removeBookmark') : t('projectPagePreview.addBookmark')"
          @click="toggleCurrentBookmark"
        >
          <svg viewBox="0 0 24 24" :fill="currentBookmarked ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="m11.48 3.499a.562.562 0 0 1 1.04 0l2.125 5.111a.563.563 0 0 0 .475.345l5.518.442c.499.04.701.663.321.988l-4.204 3.602a.563.563 0 0 0-.182.557l1.285 5.385a.562.562 0 0 1-.84.61l-4.725-2.885a.562.562 0 0 0-.586 0L6.982 20.54a.562.562 0 0 1-.84-.61l1.285-5.386a.562.562 0 0 0-.182-.557l-4.204-3.602a.562.562 0 0 1 .321-.988l5.518-.442a.563.563 0 0 0 .475-.345L11.48 3.5Z" />
          </svg>
        </button>
        <button
          type="button"
          class="bookmark-icon-btn"
          :class="{ 'is-open': bookmarksOpen }"
          data-testid="page-bookmarks-menu-btn"
          :aria-expanded="bookmarksOpen"
          :aria-label="t('projectPagePreview.bookmarksLabel')"
          :title="t('projectPagePreview.bookmarksLabel')"
          @click="toggleBookmarks"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="M17.593 3.322c1.1.128 1.907 1.077 1.907 2.185V21L12 17.25 4.5 21V5.507c0-1.108.806-2.057 1.907-2.185a48.507 48.507 0 0 1 11.186 0Z" />
          </svg>
        </button>
        <div
          v-if="bookmarksOpen && !useNativeBookmarksOverlay"
          class="bookmarks-popover"
          data-testid="page-bookmarks-popover"
          role="region"
          :aria-label="t('projectPagePreview.bookmarksLabel')"
          @keydown.esc.stop="bookmarksOpen = false"
        >
          <div class="bookmarks-popover-header">
            <span>{{ t('projectPagePreview.bookmarksLabel') }}</span>
            <span class="bookmarks-count">{{ bookmarks.length }}</span>
          </div>
          <div v-if="bookmarks.length" class="bookmarks-scroll-list">
            <div v-for="item in bookmarks" :key="item.url" class="bookmark-row">
              <button
                type="button"
                class="bookmark-row-open"
                :title="item.url"
                @click="openBookmarkedUrl(item.url)"
              >
                <img
                  v-if="item.favicon"
                  :src="item.favicon"
                  alt=""
                  class="bookmark-row-favicon"
                  referrerpolicy="no-referrer"
                  @error="($event.target as HTMLImageElement).hidden = true"
                />
                <svg v-else class="bookmark-row-globe" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
                  <circle cx="12" cy="12" r="9" />
                  <path d="M3 12h18M12 3c5 5 5 13 0 18-5-5-5-13 0-18" />
                </svg>
                <span class="bookmark-row-meta">
                  <span class="bookmark-row-title">{{ item.title }}</span>
                  <span class="bookmark-row-url">{{ item.url }}</span>
                </span>
              </button>
              <button
                type="button"
                class="bookmark-row-remove"
                :aria-label="t('projectPagePreview.removeNamedBookmark', { name: item.title })"
                @click.stop="removeBookmark(item.url)"
              >×</button>
            </div>
          </div>
          <div v-else class="bookmarks-empty">{{ t('projectPagePreview.bookmarksEmpty') }}</div>
        </div>
      </div>
    </form>

    <p v-if="addressError" class="address-error" role="alert">{{ addressError }}</p>

    <div
      v-if="activeTab?.agentGlowActive || activeTab?.agentBusy || activeTab?.agentPaused || activeTab?.agentWaitingUser"
      class="status-row"
    >
      <span
        class="agent-status-indicator"
        :class="{
          'is-waiting': activeTab?.agentWaitingUser,
          'is-paused': !activeTab?.agentWaitingUser && activeTab?.agentPaused,
          'is-busy': Boolean(activeTab?.agentBusy && !activeTab?.agentPaused && !activeTab?.agentWaitingUser),
        }"
      >
        <span v-if="activeTab?.agentBusy && !activeTab?.agentPaused && !activeTab?.agentWaitingUser" class="agent-status-spinner" aria-hidden="true"></span>
        <span>{{ activeTab?.agentWaitingUser ? '等待操作' : (activeTab?.agentPaused ? '已交由人工操作' : (activeTab?.agentBusy ? 'LingXi 正在操作页面' : 'LingXi 接管中 · 点击「人工接管」可操作')) }}</span>
      </span>
      <div class="agent-controls">
        <button
          v-if="!activeTab?.agentWaitingUser"
          type="button"
          class="agent-takeover-btn"
          :class="{ 'is-paused': activeTab?.agentPaused }"
          :title="activeTab?.agentPaused ? '点击交还控制权给 AI' : '当前由 AI 操控，点击后可手动操作页面'"
          @click="activeTab?.agentPaused ? preview.resumeAgent(activeTab.id) : preview.pauseAgent(activeTab.id)"
        >
          <span>{{ activeTab?.agentPaused ? '人工接管中 · 交还 AI' : '人工接管' }}</span>
        </button>
        <button
          v-if="activeTab?.agentGlowActive && !activeTab?.agentWaitingUser"
          type="button"
          class="agent-glow-dismiss-btn"
          @click="preview.dismissAgentGlow(activeTab.id)"
        >
          <span>{{ t('projectPagePreview.agentGlowDismiss') }}</span>
          <span aria-hidden="true">×</span>
        </button>
      </div>
    </div>

    <p v-if="diagnoseText" class="diagnose-text" role="note">{{ diagnoseText }}</p>

    <div
      id="project-page-viewport"
      ref="frameArea"
      class="frame-area"
      :class="{
        'is-agent-waiting': Boolean(activeTab?.agentWaitingUser),
        'is-agent-glow': Boolean(activeTab && !activeTab.agentPaused && !activeTab.agentWaitingUser && (activeTab.agentGlowActive || activeTab.agentBusy)),
        'is-agent-busy': Boolean(activeTab && !activeTab.agentPaused && !activeTab.agentWaitingUser && activeTab.agentBusy),
      }"
      role="tabpanel"
      :aria-labelledby="activeTabId ? `page-tab-${activeTabId}` : undefined"
      :aria-label="t('projectPagePreview.frameTitle')"
    >
      <div v-if="!nativeAvailable" class="frame-placeholder">{{ t('projectPagePreview.desktopRequired') }}</div>
      <div v-else-if="!committedUrl" class="frame-launcher">
        <NewPreviewTabView
          :fileTabs="fileTabs ?? []"
          :planTabs="planTabs ?? []"
          :isDark="isDark"
          :embedded="true"
          @openFiles="emit('openFiles')"
          @openReview="emit('openReview')"
          @activateFile="emit('activateFile', $event)"
          @activatePlan="emit('activatePlan', $event)"
        />
      </div>
    </div>
  </div>
</template>

<style scoped>
.project-page-preview { display: flex; flex-direction: column; height: 100%; min-height: 0; gap: 8px; padding: 12px 16px 14px; }
.tab-bar { display: flex; align-items: center; gap: 4px; min-width: 0; flex-shrink: 0; }
.page-tabs { display: flex; gap: 4px; flex: 1; min-width: 0; overflow-x: auto; scrollbar-width: thin; padding-bottom: 2px; }
.page-tab { display: flex; align-items: center; flex: 0 0 170px; min-width: 0; border: 1px solid transparent; border-radius: 9px; background: var(--file-tab, #f4f4f5); color: var(--file-muted, #71717a); }
.page-tab.is-active { color: inherit; border-color: var(--file-line, #e4e4e7); background: var(--file-bg, #fff); }
.tab-label { display: flex; align-items: center; gap: 7px; flex: 1; min-width: 0; padding: 8px; background: none; border: 0; color: inherit; cursor: pointer; font: inherit; font-size: var(--lx-font-size-md); }
.tab-title { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tab-agent-dot { width: 6px; height: 6px; border-radius: 50%; flex-shrink: 0; background: #3b82f6; box-shadow: 0 0 6px rgba(59, 130, 246, .75); }
.tab-agent-dot.is-paused { background: #f59e0b; box-shadow: 0 0 6px rgba(245, 158, 11, .7); }
.tab-agent-dot.is-waiting { background: #facc15; box-shadow: 0 0 7px rgba(250, 204, 21, .82); }
.tab-icon, .tab-spinner { position: relative; width: 15px; height: 15px; flex-shrink: 0; }
.tab-icon svg, .tab-icon img { width: 100%; height: 100%; }
.tab-icon img { position: absolute; inset: 0; background: var(--file-bg, #fff); object-fit: contain; }
.tab-icon img[hidden] { display: none; }
.tab-spinner { border: 1.5px solid var(--file-line, #e4e4e7); border-top-color: currentColor; border-radius: 50%; animation: tab-spin .8s linear infinite; }
@keyframes tab-spin { to { transform: rotate(360deg); } }
.close-page-tab, .new-page-tab { flex-shrink: 0; border: 0; background: none; color: inherit; cursor: pointer; border-radius: 6px; font-size: 20px; }
.close-page-tab { padding: 1px 6px; margin-right: 3px; }
.new-page-tab { padding: 3px 7px; }
.close-page-tab:hover, .new-page-tab:hover { background: var(--file-line, #e4e4e7); }
.tab-bar button:focus-visible { outline: 2px solid var(--file-focus, #a1a1aa); outline-offset: -2px; }
.new-page-tab:disabled { opacity: .45; cursor: default; }
.address-bar .navigation-button { display: grid; place-items: center; padding: 6px; border-color: transparent; }
.navigation-button svg { width: 17px; height: 17px; }
.address-bar { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
/* 输入框 + 内嵌右箭头：箭头绝对定位在输入框末尾，输入框右侧预留同宽内边距，文字不会压到箭头上 */
.address-field { position: relative; display: flex; flex: 1; min-width: 0; }
.address-input { flex: 1; min-width: 0; padding: 6px 32px 6px 10px; font-family: inherit; color: inherit; background: var(--lx-field-bg); border-radius: 8px; }
.address-input:disabled { opacity: .62; cursor: not-allowed; }
.address-bar.is-agent-locked .navigation-button:disabled { cursor: not-allowed; }
.address-go { position: absolute; top: 50%; right: 3px; transform: translateY(-50%); display: grid; place-items: center; width: 24px; height: 24px; padding: 0; border: 0; border-radius: 6px; background: transparent; color: var(--file-muted, #71717a); cursor: pointer; transition: background-color .12s, color .12s; }
.address-go svg { width: 16px; height: 16px; }
.address-go:hover:not(:disabled) { background: var(--file-line, #e4e4e7); color: var(--file-ink, #18181b); }
.address-go:disabled { opacity: .4; cursor: default; }
.address-go:focus-visible { outline: 2px solid var(--file-focus, #a1a1aa); outline-offset: 1px; }
.address-bar > button { flex-shrink: 0; padding: 6px 10px; font-size: var(--lx-font-size-md); color: inherit; cursor: pointer; background: transparent; border: 1px solid var(--file-line, #e4e4e7); border-radius: 8px; }
.address-bar > button:hover:not(:disabled) { background: var(--file-tab, #f4f4f5); }
.address-bar > button:disabled { opacity: .45; cursor: default; }
.address-bar > button:focus-visible { outline: 2px solid var(--file-focus, #a1a1aa); outline-offset: 1px; }
.bookmark-controls { position: relative; display: flex; align-items: center; gap: 4px; flex-shrink: 0; }
.bookmark-icon-btn { display: grid; place-items: center; width: 28px; height: 28px; padding: 0; border: 1px solid var(--file-line, #e4e4e7); border-radius: 8px; background: transparent; color: var(--file-muted, #71717a); cursor: pointer; transition: background-color .12s, color .12s; }
.bookmark-icon-btn svg { width: 15px; height: 15px; }
.bookmark-icon-btn:hover:not(:disabled) { background: var(--file-tab, #f4f4f5); color: var(--file-ink, #18181b); }
.bookmark-icon-btn.is-bookmarked, .bookmark-icon-btn.is-open { color: var(--file-ink, #18181b); background: var(--file-tab, #f4f4f5); }
.bookmark-icon-btn:disabled { opacity: .4; cursor: default; }
.bookmark-icon-btn:focus-visible { outline: 2px solid var(--file-focus, #a1a1aa); outline-offset: 1px; }
.bookmarks-popover { position: absolute; top: calc(100% + 6px); right: 0; z-index: 30; width: 268px; max-width: calc(100vw - 32px); border: 1px solid var(--file-line, #e4e4e7); border-radius: 10px; background: var(--file-bg, #fff); box-shadow: 0 10px 26px rgba(0, 0, 0, .14); overflow: hidden; }
.bookmarks-popover-header { display: flex; align-items: center; justify-content: space-between; padding: 8px 12px; font-size: var(--lx-font-size-sm); font-weight: 600; color: var(--file-muted, #71717a); border-bottom: 1px solid var(--file-line, #e4e4e7); }
.bookmarks-count { font-weight: 500; }
.bookmarks-scroll-list { max-height: 220px; overflow-y: auto; padding: 4px; display: flex; flex-direction: column; gap: 2px; }
.bookmark-row { display: flex; align-items: center; gap: 4px; border-radius: 7px; padding-right: 4px; }
.bookmark-row:hover { background: var(--file-tab, #f4f4f5); }
.bookmark-row-open { display: flex; align-items: center; gap: 8px; flex: 1; min-width: 0; padding: 6px 8px; border: 0; background: transparent; color: inherit; text-align: left; cursor: pointer; }
.bookmark-row-favicon, .bookmark-row-globe { width: 15px; height: 15px; flex-shrink: 0; }
.bookmark-row-favicon { border-radius: 3px; object-fit: contain; }
.bookmark-row-globe { color: var(--file-muted, #71717a); }
.bookmark-row-meta { display: flex; flex-direction: column; min-width: 0; flex: 1; gap: 1px; }
.bookmark-row-title { font-size: var(--lx-font-size-sm); font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.bookmark-row-url { font-size: var(--lx-font-size-xs); color: var(--file-muted, #71717a); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.bookmark-row-remove { display: grid; place-items: center; width: 20px; height: 20px; padding: 0; border: 0; border-radius: 6px; background: transparent; color: var(--file-muted, #71717a); cursor: pointer; font-size: var(--lx-font-size-lg); line-height: 1; flex-shrink: 0; }
.bookmark-row-remove:hover { background: var(--file-line, #e4e4e7); color: inherit; }
.bookmarks-empty { padding: 18px 12px; text-align: center; font-size: var(--lx-font-size-sm); color: var(--file-muted, #71717a); }
.address-error { margin: 0; font-size: var(--lx-font-size-md); color: #dc2626; }
.status-row { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; font-size: var(--lx-font-size-sm); color: var(--file-muted, #71717a); }
.agent-status-indicator { display: inline-flex; align-items: center; gap: 6px; font-size: var(--lx-font-size-xs); font-weight: 500; color: var(--file-ink, #18181b); }
.agent-status-spinner { width: 11px; height: 11px; border-radius: 50%; border: 1.6px solid rgba(96, 165, 250, .35); border-top-color: #3b82f6; animation: tab-spin .75s linear infinite; flex-shrink: 0; }
.agent-controls { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 6px; margin-left: auto; }
.agent-glow-dismiss-btn { display: inline-flex; align-items: center; gap: 6px; padding: 2px 9px; border-radius: 9999px; border: 1px solid var(--file-line, #e4e4e7); background: var(--file-tab, #f4f4f5); color: var(--file-ink, #18181b); font-size: var(--lx-font-size-xs); font-weight: 500; cursor: pointer; transition: background-color .15s, border-color .15s; }
.agent-glow-dismiss-btn:hover { border-color: var(--file-focus, #a1a1aa); background: var(--file-line, #e4e4e7); }
.agent-takeover-btn { display: inline-flex; align-items: center; gap: 5px; padding: 2px 9px; border-radius: 9999px; border: 1px solid rgba(59, 130, 246, .35); background: rgba(59, 130, 246, .08); color: var(--file-ink, #18181b); font-size: var(--lx-font-size-xs); font-weight: 500; cursor: pointer; transition: background-color .15s, border-color .15s; }
.agent-takeover-btn:hover { border-color: rgba(59, 130, 246, .6); background: rgba(59, 130, 246, .14); }
.agent-takeover-btn.is-paused { border-color: rgba(217, 119, 6, .55); background: rgba(245, 158, 11, .14); color: #b45309; }
.diagnose-text { margin: 0; font-size: var(--lx-font-size-sm); color: #b45309; }
.frame-area { display: flex; flex-direction: column; flex: 1; min-height: 0; overflow: hidden; border: 1px solid var(--file-line, #e4e4e7); border-radius: 10px; background: var(--file-bg, #fff); transition: border-color .2s ease, box-shadow .2s ease; }
.frame-area.is-agent-glow { border-color: rgba(59, 130, 246, .85); box-shadow: 0 0 0 2px rgba(59, 130, 246, .28), 0 0 18px rgba(59, 130, 246, .24); }
.frame-area.is-agent-busy { animation: agent-frame-pulse 2.2s ease-in-out infinite; }
.frame-area.is-agent-waiting { border-color: rgba(253, 224, 71, .85); box-shadow: 0 0 0 2px rgba(253, 224, 71, .24), 0 0 20px rgba(250, 204, 21, .22); animation: agent-frame-waiting-pulse 2.6s ease-in-out infinite; }
@keyframes agent-frame-pulse {
  0%, 100% { box-shadow: 0 0 0 2px rgba(59, 130, 246, .28), 0 0 18px rgba(59, 130, 246, .24); }
  50% { box-shadow: 0 0 0 3px rgba(96, 165, 250, .44), 0 0 24px rgba(59, 130, 246, .38); }
}
@keyframes agent-frame-waiting-pulse {
  0%, 100% { box-shadow: 0 0 0 2px rgba(253, 224, 71, .22), 0 0 16px rgba(250, 204, 21, .16); }
  50% { box-shadow: 0 0 0 3px rgba(254, 240, 138, .38), 0 0 24px rgba(250, 204, 21, .30); }
}
.frame-launcher { display: flex; flex-direction: column; flex: 1; min-height: 0; }
.frame-placeholder { height: 100%; display: grid; place-items: center; padding: 0 20px; font-size: var(--lx-font-size-md); color: var(--file-muted, #71717a); text-align: center; }
</style>
