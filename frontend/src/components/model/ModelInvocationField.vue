<script setup lang="ts">
import {computed, useId} from 'vue';
import {t} from '../../i18n';
import SettingsSelect from '../common/SettingsSelect.vue';

const props = defineProps<{modelValue: string; isDark: boolean; disabled?: boolean}>();
const emit = defineEmits<{'update:modelValue': [value: string]}>();
const id = useId();
/** 对话是缺省用途，所以负责它的选项值必须为空串；图片/语音各自固定一个用途标识。 */
const CHAT = '';
const IMAGE = 'default-image-model';
const AUDIO = 'default-audio-model';
const options = computed(() => [
  {value: props.modelValue === IMAGE || props.modelValue === AUDIO ? CHAT : props.modelValue,
    label: t('settings.models.invocationChat'), desc: t('settings.models.invocationChatDesc')},
  {value: IMAGE, label: t('settings.models.invocationImage'), desc: t('settings.models.invocationImageDesc')},
  {value: AUDIO, label: t('settings.models.invocationAudio'), desc: t('settings.models.invocationAudioDesc')},
]);
</script>

<template>
  <div class="space-y-2">
    <label :for="id" class="block text-xs font-medium text-lx-primary-soft">{{ t('settings.models.invocationLabel') }}</label>
    <SettingsSelect :id="id" :label="t('settings.models.invocationLabel')" :model-value="modelValue"
      :options="options" :disabled="disabled" data-testid="model-invocation" @update:model-value="emit('update:modelValue', $event)" />
    <p v-if="modelValue === IMAGE" class="text-xs leading-relaxed text-lx-muted">{{ t('settings.models.invocationHelp') }}</p>
    <p v-if="modelValue === AUDIO" class="text-xs leading-relaxed text-lx-muted">{{ t('settings.models.invocationAudioHelp') }}</p>
  </div>
</template>
