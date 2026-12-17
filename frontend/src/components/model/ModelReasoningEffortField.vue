<script setup lang="ts">
import {computed, useId} from 'vue';
import {t} from '../../i18n';
import SettingsSelect from '../common/SettingsSelect.vue';
import {reasoningEffortOptions} from '../../composables/useReasoningEffort';
import type {ReasoningEffort} from '../../types/chat';

const props = defineProps<{modelValue: ReasoningEffort | ''; isDark: boolean; disabled?: boolean}>();
const emit = defineEmits<{'update:modelValue': [value: ReasoningEffort | '']}>();

const id = useId();
/** 空串 = 跟随全局：模型上不存副本，设置里的全局思考强度改档后即时跟上。 */
const options = computed(() => [
  {value: '', label: t('settings.models.reasoningEffortFollowGlobal'),
    desc: t('settings.models.reasoningEffortFollowGlobalDesc')},
  ...reasoningEffortOptions.map(option => ({value: option.value as string, label: option.label})),
]);
</script>

<template>
  <div class="space-y-2">
    <label :for="id" class="block text-xs font-medium text-lx-primary-soft">{{ t('settings.models.reasoningEffortLabel') }}</label>
    <SettingsSelect :id="id" :label="t('settings.models.reasoningEffortLabel')" :model-value="modelValue"
      :options="options" :disabled="disabled" data-testid="model-reasoning-effort"
      @update:model-value="emit('update:modelValue', $event as ReasoningEffort | '')" />
    <p class="text-xs leading-relaxed text-lx-muted">{{ t('settings.models.reasoningEffortHelp') }}</p>
  </div>
</template>
