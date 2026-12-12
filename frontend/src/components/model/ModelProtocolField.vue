<script setup lang="ts">
import {computed, useId} from 'vue';
import {t} from '../../i18n';
import SettingsSelect from '../common/SettingsSelect.vue';
import type {ModelProtocol} from '../../utils/modelCapabilities';

const props = defineProps<{modelValue: ModelProtocol; isDark: boolean; disabled?: boolean}>();
const emit = defineEmits<{'update:modelValue': [value: ModelProtocol]}>();

const id = useId();
const options = computed(() => [
  {value: 'OPENAI', label: t('settings.models.protocolOpenai'), desc: t('settings.models.protocolOpenaiDesc')},
  {value: 'ANTHROPIC', label: t('settings.models.protocolAnthropic'),
    desc: t('settings.models.protocolAnthropicDesc')},
]);
</script>

<template>
  <div class="space-y-2">
    <label :for="id" class="block text-xs font-medium text-lx-primary-soft">{{ t('settings.models.protocolLabel') }}</label>
    <SettingsSelect :id="id" :label="t('settings.models.protocolLabel')" :model-value="modelValue"
      :options="options" :disabled="disabled" data-testid="model-protocol"
      @update:model-value="emit('update:modelValue', $event as ModelProtocol)" />
    <p class="text-xs leading-relaxed text-lx-muted">{{ t('settings.models.protocolHelp') }}</p>
  </div>
</template>
