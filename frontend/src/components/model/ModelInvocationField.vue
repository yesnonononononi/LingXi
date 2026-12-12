<script setup lang="ts">
import {computed, useId} from 'vue';
import {t} from '../../i18n';
import SettingsSelect from '../common/SettingsSelect.vue';
import type {ModelCapability} from '../../utils/modelCapabilities';

const props = defineProps<{modelValue: ModelCapability; isDark: boolean; disabled?: boolean}>();
const emit = defineEmits<{'update:modelValue': [value: ModelCapability]}>();

const id = useId();
const options = computed(() => [
  {value: 'CHAT', label: t('settings.models.invocationChat'), desc: t('settings.models.invocationChatDesc')},
  {value: 'IMAGE', label: t('settings.models.invocationImage'), desc: t('settings.models.invocationImageDesc')},
  {value: 'AUDIO_SPEECH', label: t('settings.models.invocationSpeech'), desc: t('settings.models.invocationSpeechDesc')},
  {value: 'AUDIO_TRANSCRIPTION', label: t('settings.models.invocationTranscription'),
    desc: t('settings.models.invocationTranscriptionDesc')},
]);
</script>

<template>
  <div class="space-y-2">
    <label :for="id" class="block text-xs font-medium text-lx-primary-soft">{{ t('settings.models.invocationLabel') }}</label>
    <SettingsSelect :id="id" :label="t('settings.models.invocationLabel')" :model-value="modelValue"
      :options="options" :disabled="disabled" data-testid="model-invocation"
      @update:model-value="emit('update:modelValue', $event as ModelCapability)" />
    <p v-if="modelValue === 'IMAGE'" class="text-xs leading-relaxed text-lx-muted">{{ t('settings.models.invocationHelp') }}</p>
    <p v-if="modelValue === 'AUDIO_SPEECH'" class="text-xs leading-relaxed text-lx-muted">{{ t('settings.models.invocationSpeechHelp') }}</p>
    <p v-if="modelValue === 'AUDIO_TRANSCRIPTION'" class="text-xs leading-relaxed text-lx-muted">{{ t('settings.models.invocationTranscriptionHelp') }}</p>
  </div>
</template>
