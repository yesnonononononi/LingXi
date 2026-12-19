<script setup lang="ts">
import {computed, ref} from 'vue';
import LxNoticeCard from '../common/LxNoticeCard.vue';
import type {ContextFactCard} from '../../utils/contextFacts';
import {contextSectionLabel} from '../../utils/contextSectionLabel';
import {t} from '../../i18n';

/**
 * 上下文事实提示卡（左上角实时渲染）。
 *
 * <p>只回答「哪几类动态段被改写了 / 上下文被重建了」。卡片会自动消失，长文本塞进去等于
 * 用户永远读不完，所以这里不承载差异明细；重建卡例外，它带压缩摘要正文，按三行折叠成预览、
 * 点开后才展开（超出仍限高滚动）。</p>
 */
const props = defineProps<{ card: ContextFactCard }>();
const emit = defineEmits<{ (e: 'dismiss', id: string): void }>();

/** 摘要预览的折叠态；卡片按 id 挂载，换一张就是新实例，不必手动复位。 */
const summaryExpanded = ref(false);
const summary = computed(() => props.card.summary);

const title = computed(() => t(props.card.kind === 'rebuilt' ? 'chat.contextFact.rebuiltTitle' : 'chat.contextFact.changedTitle'));

const body = computed(() => {
  if (props.card.kind === 'rebuilt') {
    if (props.card.summaryGeneration == null && props.card.messageCount == null) {
      return t('chat.contextFact.rebuiltBodyUnknown');
    }
    return t('chat.contextFact.rebuiltBody', {
      generation: props.card.summaryGeneration ?? 0,
      count: props.card.messageCount ?? 0,
    });
  }
  // 系统提示词被重写是唯一「缓存前缀没了」的变化，优先级高于「哪几段改了」
  if (!props.card.prefixPreserved) return t('chat.contextFact.prefixBroken');
  if (props.card.changedKinds.length) {
    return t('chat.contextFact.sectionsChanged', {
      sections: props.card.changedKinds.map(kind => contextSectionLabel(kind)).join('、'),
    });
  }
  return t('chat.contextFact.reasonsOnly');
});

const meta = computed(() => {
  const live = props.card.liveBlocks;
  return live ? t('chat.contextFact.liveBlocks', { current: live.current, max: live.max }) : '';
});
</script>

<template>
  <LxNoticeCard
    :close-label="t('chat.contextFact.close')"
    data-testid="context-fact-card"
    :data-kind="card.kind"
    @dismiss="emit('dismiss', card.id)"
  >
    <template #icon>
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
        <circle cx="12" cy="12" r="8.5" />
        <line x1="12" y1="10.6" x2="12" y2="16.4" />
        <circle cx="12" cy="7.6" r="0.9" fill="currentColor" stroke="none" />
      </svg>
    </template>

    <div class="context-fact__title-row">
      <span class="context-fact__title">{{ title }}</span>
    </div>
    <div class="context-fact__body" data-testid="context-fact-body">{{ body }}</div>
    <div v-if="summary" class="context-fact__summary-block">
      <div
        class="context-fact__summary"
        :class="{'context-fact__summary--expanded': summaryExpanded}"
        data-testid="context-fact-summary"
      >{{ summary }}</div>
      <button
        type="button"
        class="context-fact__summary-toggle"
        data-testid="context-fact-summary-toggle"
        :aria-expanded="summaryExpanded"
        @click="summaryExpanded = !summaryExpanded"
      >{{ summaryExpanded ? t('chat.contextFact.hideSummary') : t('chat.contextFact.showSummary') }}</button>
    </div>
    <div v-if="meta" class="context-fact__meta">{{ meta }}</div>
  </LxNoticeCard>
</template>

<style scoped>
.context-fact__title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.context-fact__title {
  font-size: var(--lx-font-size-sm);
  font-weight: 600;
  color: var(--lx-text-primary);
  white-space: nowrap;
}

.context-fact__body {
  font-size: var(--lx-font-size-sm);
  line-height: 1.5;
  color: var(--lx-text-secondary);
  overflow-wrap: anywhere;
}

.context-fact__meta {
  font-size: var(--lx-font-size-2xs);
  color: var(--lx-text-faint);
}

/* 摘要预览：折叠时三行到底，展开后限高滚动 —— 摘要可能很长，卡片不能跟着无上限长高。 */
.context-fact__summary-block {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.context-fact__summary {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 3;
  overflow: hidden;
  font-size: var(--lx-font-size-2xs);
  line-height: 1.5;
  color: var(--lx-text-secondary);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.context-fact__summary--expanded {
  display: block;
  max-height: 180px;
  overflow-y: auto;
}

.context-fact__summary-toggle {
  align-self: flex-start;
  padding: 0;
  border: 0;
  background: transparent;
  font-size: var(--lx-font-size-2xs);
  color: var(--lx-accent);
  cursor: pointer;
}

.context-fact__summary-toggle:hover {
  text-decoration: underline;
}
</style>
