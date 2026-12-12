<script setup lang="ts">
import {computed, ref} from 'vue';
import {t} from '../../i18n';
import ModelInvocationField from './ModelInvocationField.vue';
import ModelVisionField from './ModelVisionField.vue';
import {modelUseOf} from '../../utils/modelCapabilities';

const props = defineProps<{provider: string; vision: boolean; isDark: boolean}>();
const emit = defineEmits<{'update:provider': [value: string]; 'update:vision': [value: boolean]}>();
const expanded = ref(false);
/** 收起态也要看得出这一行是文本 / 图片 / 语音模型，否则用户只能展开才知道干了什么。 */
const useLabel = computed(() => {
  switch (modelUseOf(props)) {
    case 'image': return t('settings.models.invocationImage');
    case 'audio': return t('settings.models.invocationAudio');
    default: return t('settings.models.invocationChat');
  }
});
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
      <ModelInvocationField :model-value="provider" :is-dark="isDark" :disabled="!expanded" @update:model-value="emit('update:provider', $event)" />
      <ModelVisionField :model-value="vision" :is-dark="isDark" @update:model-value="emit('update:vision', $event)" />
    </div>
  </details>
</template>

<style scoped>
.model-advanced > summary::-webkit-details-marker { display: none; }
</style>
