<script setup lang="ts">
import {computed, ref} from 'vue';
import {t} from '../../i18n';
import ModelInvocationField from './ModelInvocationField.vue';
import ModelProtocolField from './ModelProtocolField.vue';
import ModelReasoningEffortField from './ModelReasoningEffortField.vue';
import ModelVisionField from './ModelVisionField.vue';
import {capabilityLabel, type ModelCapability, type ModelProtocol} from '../../utils/modelCapabilities';
import type {ReasoningEffort} from '../../types/chat';

const props = defineProps<{
  capability: ModelCapability; protocol: ModelProtocol; vision: boolean; isDark: boolean;
  /** 空串表示跟随全局思考强度。 */
  reasoningEffort: ReasoningEffort | '';
}>();
const emit = defineEmits<{
  'update:capability': [value: ModelCapability]; 'update:protocol': [value: ModelProtocol];
  'update:vision': [value: boolean]; 'update:reasoningEffort': [value: ReasoningEffort | ''];
}>();

const expanded = ref(false);
/** 收起态也要看得出这一行是哪种用途，否则用户只能展开才知道干了什么。 */
const useLabel = computed(() => capabilityLabel(props.capability));
</script>

<template>
  <details class="model-advanced group/model-advanced rounded-xl border"
    :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border'" data-testid="model-advanced-options"
    @toggle="expanded = ($event.target as HTMLDetailsElement).open">
    <summary class="flex cursor-pointer list-none items-center gap-3 rounded-xl px-3 py-2.5 text-xs focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-lx-border"
      :class="isDark ? 'hover:bg-lx-surface-hover' : 'hover:bg-lx-canvas-subtle'">
      <span class="font-medium text-lx-primary-soft">{{ t('settings.models.advancedOptions') }}</span>
      <span class="ml-auto text-lx-muted">{{ useLabel }}</span>
      <svg class="h-3.5 w-3.5 shrink-0 text-lx-muted transition-transform group-open/model-advanced:rotate-180"
        viewBox="0 0 24 24" fill="none" stroke="currentColor" aria-hidden="true">
        <path d="m6 9 6 6 6-6" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
      </svg>
    </summary>
    <div class="space-y-4 border-t p-3" :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border-faint'">
      <ModelInvocationField :model-value="capability" :is-dark="isDark" :disabled="!expanded" @update:model-value="emit('update:capability', $event)" />
      <ModelProtocolField v-if="capability === 'CHAT'" :model-value="protocol" :is-dark="isDark"
        :disabled="!expanded" @update:model-value="emit('update:protocol', $event)" />
      <ModelReasoningEffortField v-if="capability === 'CHAT'" :model-value="reasoningEffort" :is-dark="isDark"
        :disabled="!expanded" @update:model-value="emit('update:reasoningEffort', $event)" />
      <ModelVisionField :model-value="vision" :is-dark="isDark" @update:model-value="emit('update:vision', $event)" />
    </div>
  </details>
</template>

<style scoped>
.model-advanced > summary::-webkit-details-marker { display: none; }
</style>
