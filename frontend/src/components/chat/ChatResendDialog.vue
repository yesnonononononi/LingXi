<script setup lang="ts">
import {t} from '../../i18n';
import {nextTick, ref, watch} from 'vue';

const props = defineProps<{ open: boolean; modelValue: string; busy: boolean; error: string; imageCount: number; attachmentCount?: number }>();
const textarea = ref<HTMLTextAreaElement | null>(null);
watch(() => props.open, async open => { if (open) { await nextTick(); textarea.value?.focus(); } });
const emit = defineEmits<{ (event: 'update:modelValue', text: string): void; (event: 'cancel'): void; (event: 'submit'): void }>();
</script>

<template>
  <Teleport to="body">
    <div v-if="open" class="fixed inset-0 z-[99990] flex items-center justify-center bg-lx-surface-hover backdrop-blur-sm p-4"
      @click.self="!busy && emit('cancel')" @keydown.esc.stop="!busy && emit('cancel')">
      <section role="dialog" aria-modal="true" :aria-label="t('chat.controls.editResend')"
        class="w-full max-w-2xl rounded-2xl border border-lx-border dark:border-lx-border-subtle bg-lx-surface p-5 shadow-xl">
        <h2 class="text-base font-semibold text-lx-primary dark:text-lx-primary-soft">{{ t('chat.controls.editResend') }}</h2>
        <p class="mt-2 text-sm text-lx-muted">{{ t('chat.controls.resendWarning') }}</p>
        <p v-if="imageCount" class="mt-2 text-xs text-lx-faint">{{ t('chat.controls.keepImages', { count: imageCount }) }}</p>
        <p v-if="attachmentCount" class="mt-1 text-xs text-lx-faint">{{ t('chat.controls.keepAttachments', { count: attachmentCount }) }}</p>
        <textarea ref="textarea" :value="modelValue" :disabled="busy" :aria-label="t('chat.controls.editedPrompt')" rows="7"
          class="mt-4 w-full resize-y rounded-xl border border-lx-border-strong dark:border-lx-border-subtle bg-transparent p-3 text-sm text-lx-primary select-text outline-none"
          @input="emit('update:modelValue', ($event.target as HTMLTextAreaElement).value)" />
        <p v-if="error" role="alert" class="mt-2 text-sm text-lx-danger">{{ error }}</p>
        <div class="mt-4 flex justify-end gap-2">
          <button type="button" :disabled="busy" class="rounded-lg border border-lx-border-strong dark:border-lx-border-subtle px-4 py-2 text-sm text-lx-secondary cursor-pointer disabled:opacity-50"
            @click="emit('cancel')">{{ t('common.cancel') }}</button>
          <button type="button" :disabled="busy || (!modelValue.trim() && !imageCount && !(attachmentCount ?? 0))" data-testid="confirm-resend"
            class="rounded-lg bg-lx-accent px-4 py-2 text-sm text-lx-on-accent cursor-pointer disabled:opacity-50"
            @click="emit('submit')">{{ busy ? t('chat.controls.resending') : t('chat.controls.confirmResend') }}</button>
        </div>
      </section>
    </div>
  </Teleport>
</template>
