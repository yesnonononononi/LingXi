<script setup lang="ts">
import {computed} from 'vue';
import type {ToolCallTrace} from '../../types/chat';
import {groupInteractionCards, type PromptCardEntry} from '../../utils/promptCardGroups';
import InteractionCardGroup from './InteractionCardGroup.vue';

const props = defineProps<{
  entries: PromptCardEntry[];
  toolCalls?: ToolCallTrace[];
  sessionId?: string | number;
  isDark?: boolean;
}>();

const categories = computed(() => groupInteractionCards(props.entries));
</script>

<template>
  <Transition name="pending-interaction-dock">
    <div
      v-if="entries.length"
      class="pending-interaction-dock w-full max-w-lx-chat mx-auto px-4 mb-2 space-y-2"
      data-testid="pending-interaction-dock"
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
      />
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
