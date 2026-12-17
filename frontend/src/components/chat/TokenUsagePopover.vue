<template>
  <div class="inline-flex" @mouseenter="showDetails" @mouseleave="hideDetails">
    <button ref="trigger" type="button" class="usage-trigger" :class="{ dark: isDark }"
      :aria-label="t('chat.message.roundUsage')" :aria-controls="cardId" :aria-expanded="expanded"
      @focus="showDetails" @blur="hideDetails" @click="showDetails" @keydown.esc="hideDetails">
      <svg width="13" height="13" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
        <ellipse cx="12" cy="5" rx="8" ry="3" />
        <path d="M4 5v7c0 1.7 3.6 3 8 3s8-1.3 8-3V5M4 12v7c0 1.7 3.6 3 8 3s8-1.3 8-3v-7" />
      </svg>
      <span>{{ t('chat.message.usageTokens', { tokens: compactTotal }) }}</span>
    </button>
    <div :id="cardId" ref="card" popover="auto" role="tooltip" class="usage-card lx-material-popover"
      :class="{ dark: isDark }" :style="position" @toggle="onToggle">
      <div class="usage-heading">
        <span class="usage-title">
          <svg width="14" height="14" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
            <ellipse cx="12" cy="5" rx="8" ry="3" />
            <path d="M4 5v7c0 1.7 3.6 3 8 3s8-1.3 8-3V5M4 12v7c0 1.7 3.6 3 8 3s8-1.3 8-3v-7" />
          </svg>
          {{ t('chat.message.roundUsage') }}
        </span>
        <span>{{ formatCount(total) }}</span>
      </div>
      <dl class="usage-rows">
        <div><dt>{{ t('chat.message.usageModel') }}</dt><dd class="usage-model">{{ modelLabel }}</dd></div>
        <div><dt>{{ t('chat.message.cacheHit') }}</dt><dd>{{ hitRate == null ? t('format.none') : `${(hitRate * 100).toFixed(1)}%` }}</dd></div>
        <div><dt>{{ t('chat.message.uncachedInput') }}</dt><dd>{{ formatCount(uncachedInput) }}</dd></div>
        <div><dt>{{ t('chat.message.cacheRead') }}</dt><dd>{{ formatCount(usage?.cacheTokens) }}</dd></div>
        <div><dt>{{ t('chat.message.usageOutput') }}</dt><dd>{{ formatCount(usage?.outputTokenCount) }}
          <span class="usage-reasoning">{{ t('chat.message.reasoningIncluded', { tokens: formatCount(usage?.reasoningTokens) }) }}</span>
        </dd></div>
        <!-- 时序：未知项整行不渲染（非流式就没有首 token，不能显示 0） -->
        <div v-if="modelTimeText"><dt>{{ t('chat.message.modelTime') }}</dt><dd>{{ modelTimeText }}</dd></div>
        <div v-if="firstTokenText"><dt>{{ t('chat.message.firstToken') }}</dt><dd>{{ firstTokenText }}</dd></div>
        <div v-if="tokensPerSecondText"><dt>{{ t('chat.message.tokensPerSecond') }}</dt>
          <dd>{{ tokensPerSecondText }} tok/s</dd></div>
      </dl>
    </div>
  </div>
</template>

<script setup lang="ts">
import {computed, onUnmounted, ref, useId} from 'vue';
import type {TokenInfo} from '../../types/Event';
import type {MessageTiming} from '../../utils/tokenUsage';
import {resolveCacheHitRate, resolveTotalTokens, resolveUncachedInputTokens} from '../../utils/tokenUsage';
import {formatDuration, formatTokensPerSecond} from '../../views/chat/sessionTimingPresentation';
import {t} from '../../i18n';

const props = defineProps<{
  usage: TokenInfo | null;
  /** 消息级时序；缺失或某项未知时对应行不渲染。 */
  timing?: MessageTiming | null;
  modelName?: string | null;
  modelProvider?: string | null;
  isDark: boolean;
}>();
const trigger = ref<HTMLButtonElement>();
const card = ref<HTMLDivElement>();
const cardId = useId();
const expanded = ref(false);
const position = ref({ left: '0px', top: '0px' });
const total = computed(() => resolveTotalTokens(props.usage));
const hitRate = computed(() => resolveCacheHitRate(props.usage));
const uncachedInput = computed(() => resolveUncachedInputTokens(props.usage));
const modelLabel = computed(() => [props.modelProvider, props.modelName].filter(Boolean).join('/') || t('format.none'));
const modelTimeText = computed(() => formatDuration(props.timing?.modelMillis));
const firstTokenText = computed(() => formatDuration(props.timing?.firstTokenMillis));
const tokensPerSecondText = computed(() => formatTokensPerSecond(props.timing?.tokensPerSecond));
const formatCount = (count?: number | null): string => count == null ? t('format.none') : `${count.toLocaleString('en-US')} token`;
const compactTotal = computed(() => total.value == null ? t('format.noStats')
  : total.value >= 1000 ? `${Math.round(total.value / 1000)}K token` : `${total.value} token`);

/**
 * 捕获阶段监听滚动，仅在滚动源包含当前触发元素（或整页滚动）时收起浮层。
 *
 * <p>下方会话存在独立滚动区（如流式思考框、过程详情、后台任务输出）时，
 * 不核对 `event.target` 会导致旁路滚动把上文正在 hover 的用量悬浮框关掉。</p>
 */
function handleViewportScroll(event: Event) {
  const target = event.target;
  if (
    target === window ||
    target === document ||
    (trigger.value && target instanceof Node && target.contains(trigger.value))
  ) {
    hideDetails();
  }
}
function attachViewportListeners() {
  window.addEventListener('scroll', handleViewportScroll, true);
  window.addEventListener('resize', hideDetails);
}
function detachViewportListeners() {
  window.removeEventListener('scroll', handleViewportScroll, true);
  window.removeEventListener('resize', hideDetails);
}
/** 顶层弹层不受聊天滚动容器裁切，位置限制在可视区内。 */
function showDetails() {
  if (!trigger.value || !card.value) return;
  card.value.showPopover();
  const anchor = trigger.value.getBoundingClientRect();
  const bounds = card.value.getBoundingClientRect();
  const left = Math.max(12, Math.min(anchor.left, window.innerWidth - bounds.width - 12));
  const top = anchor.top >= bounds.height + 20 ? anchor.top - bounds.height - 8 : anchor.bottom + 8;
  position.value = { left: `${left}px`, top: `${Math.max(12, Math.min(top, window.innerHeight - bounds.height - 12))}px` };
  attachViewportListeners();
}
function hideDetails() {
  detachViewportListeners();
  card.value?.hidePopover();
}
function onToggle(event: ToggleEvent) {
  expanded.value = event.newState === 'open';
  if (!expanded.value) detachViewportListeners();
}
onUnmounted(() => {
  detachViewportListeners();
});
</script>

<style scoped>
.usage-trigger { display: inline-flex; align-items: center; gap: 4px; padding: 4px 6px; border-radius: 7px; color: var(--lx-text-muted); background: transparent; cursor: pointer; white-space: nowrap; }
.usage-trigger:hover, .usage-trigger:focus-visible { background: var(--lx-surface-hover); color: var(--lx-text-secondary); }
.usage-trigger:focus-visible { outline: 2px solid var(--lx-border-strong); outline-offset: 2px; }
.usage-card { position: fixed; inset: auto; margin: 0; width: 320px; max-width: calc(100vw - 24px); padding: 12px 16px 14px; border: 1px solid var(--lx-border-subtle); border-radius: 14px; color: var(--lx-text-secondary); font-size: var(--lx-font-size-md); line-height: 1.6; }
.usage-card::backdrop { background: transparent; }
.usage-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding-bottom: 8px; border-bottom: 1px solid var(--lx-border-default); color: var(--lx-text-primary); }
.usage-title { display: inline-flex; align-items: center; gap: 5px; }
.usage-rows { display: grid; gap: 5px; margin: 10px 0 0; }
.usage-rows > div { display: flex; align-items: baseline; justify-content: space-between; gap: 12px; }
.usage-rows dt { flex-shrink: 0; color: var(--lx-text-muted); }
.usage-rows dd { margin: 0; text-align: right; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.usage-model { font-size: var(--lx-font-size-sm); }
.usage-reasoning { color: var(--lx-text-muted); }

</style>
