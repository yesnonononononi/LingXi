<script setup lang="ts">
import {computed, ref, useId, watch} from 'vue';
import type {ToolCallTrace} from '../../types/chat';
import {groupInteractionCards, type PromptCardEntry} from '../../utils/promptCardGroups';
import {t} from '../../i18n';
import InteractionCardGroup from './InteractionCardGroup.vue';

const props = defineProps<{
  entries: PromptCardEntry[];
  toolCalls?: ToolCallTrace[];
  sessionId?: string | number;
  isDark?: boolean;
}>();

const expanded = ref(true);
const contentId = useId();
const categories = computed(() => groupInteractionCards(props.entries));

// 新待决卡片到达时自动展开，避免用户手动收起旧批次后错过新审批/提问。
watch(() => props.entries.map(entry => entry.id), (ids, previous) => {
  const previousIds: string[] = previous ?? [];
  if (ids.some(id => !previousIds.includes(id))) {
    expanded.value = true;
  }
}, { immediate: true });
</script>

<template>
  <Transition name="pending-interaction-dock">
    <div
      v-if="entries.length"
      class="pending-interaction-dock w-full max-w-lx-chat mx-auto px-4 mb-2"
      data-testid="pending-interaction-dock"
    >
      <section
        class="w-full rounded-2xl border text-sm backdrop-blur-md transition-colors duration-200"
        :class="isDark
          ? 'border-lx-border-subtle bg-lx-canvas/95 text-lx-primary-soft shadow-lx-3'
          : 'border-lx-border/90 bg-lx-surface-hover text-lx-primary shadow-lx-2'"
        :aria-label="t('chat.cards.title')"
      >
        <div
          class="flex items-center justify-between gap-2 px-4 py-2"
          :class="expanded ? (isDark ? 'border-b border-lx-border-subtle' : 'border-b border-lx-border-faint') : ''"
        >
          <button
            type="button"
            :aria-expanded="expanded"
            :aria-controls="contentId"
            class="flex min-w-0 flex-1 items-center gap-2 text-left text-xs transition cursor-pointer"
            :class="isDark ? 'text-lx-tertiary hover:text-lx-primary' : 'text-lx-tertiary hover:text-lx-primary'"
            data-testid="pending-interaction-dock-toggle"
            @click="expanded = !expanded"
          >
            <span class="h-1.5 w-1.5 shrink-0 rounded-full lx-live-dot" :class="isDark ? 'bg-lx-surface' : 'bg-lx-surface'" aria-hidden="true" />
            <span class="font-medium" :class="isDark ? 'text-lx-primary-soft' : 'text-lx-primary'">{{ t('chat.cards.title') }}</span>
            <span
              class="rounded-full px-2 py-0.5 text-lx-fs-sm font-medium tabular-nums"
              :class="isDark ? 'bg-lx-surface-hover text-lx-secondary' : 'bg-lx-surface-sunken text-lx-secondary'"
              role="status"
              data-testid="pending-interaction-dock-count"
            >
              {{ t('chat.cards.pending', { count: entries.length }) }}
            </span>
            <svg
              class="ml-auto h-3.5 w-3.5 shrink-0 transition-transform duration-200 opacity-60"
              :class="expanded ? 'rotate-180' : ''"
              fill="none"
              stroke="currentColor"
              viewBox="0 0 24 24"
              aria-hidden="true"
            >
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="m18 15-6-6-6 6" />
            </svg>
          </button>
        </div>

        <!-- 折叠仅隐藏内容，不销毁作答中的草稿与提交态。 -->
        <div
          v-show="expanded"
          :id="contentId"
          class="max-h-[min(68vh,40rem)] divide-y overflow-y-auto overscroll-contain px-4 py-2.5 scrollbar-thin"
          :class="isDark ? 'divide-lx-border-subtle' : 'divide-lx-border-faint'"
          data-testid="pending-interaction-dock-content"
        >
          <InteractionCardGroup
            v-for="category in categories"
            :key="category.kind"
            :kind="category.kind"
            :entries="category.entries"
            :tool-calls="toolCalls"
            :session-id="sessionId"
            :is-dark="isDark"
            docked
            class="py-1 first:pt-0 last:pb-0"
          />
        </div>
      </section>
    </div>
  </Transition>
</template>

<style scoped>
.pending-interaction-dock-enter-active,
.pending-interaction-dock-leave-active {
  transition: opacity 200ms ease, transform 220ms cubic-bezier(0.16, 1, 0.3, 1);
}
.pending-interaction-dock-enter-from,
.pending-interaction-dock-leave-to {
  opacity: 0;
  transform: translateY(10px);
}
@media (prefers-reduced-motion: reduce) {
  .pending-interaction-dock-enter-active,
  .pending-interaction-dock-leave-active {
    transition: none;
  }
}
</style>
