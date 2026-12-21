<script setup lang="ts">
import {t} from '../../i18n';
import {computed, nextTick, ref, watch} from 'vue';
import {Cancel01Icon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import type {MessageAttachment} from '../../types/chat';
import type {ResendAttachmentEdit} from '../../services/dto/resend_command';
import {sessionAttachmentUrl} from '../../services/draft';
import LxInput from '../common/LxInput.vue';
import {isImageAttachment, resolveAttachmentExtLabel} from '../../utils/messageAttachment';

/**
 * 编辑并重发弹窗：改正文，也改附件 —— 原提问的附件可逐个移除，另外补选本地文件。
 *
 * <p>附件身份只有会话附件标识一种：列表里每一项就是原提问的一个附件，移掉即表示这条提问不再带它。
 * 新选的文件排在保留的原附件之后，类别（图片 / 文档）由服务端按白名单判定，弹窗不分类。</p>
 */
const props = defineProps<{
  open: boolean;
  modelValue: string;
  busy: boolean;
  sessionId: string;
  attachments: MessageAttachment[];
}>();

const emit = defineEmits<{
  (event: 'update:modelValue', text: string): void;
  (event: 'cancel'): void;
  (event: 'submit', payload: ResendAttachmentEdit): void;
}>();

const textarea = ref<InstanceType<typeof LxInput> | null>(null);
const filePicker = ref<HTMLInputElement | null>(null);
/** 原提问附件里保留的那些；移除即从这条序列里消失。 */
const kept = ref<MessageAttachment[]>([]);
/** 本次新选的文件，按选择顺序排在保留的原附件之后。 */
const added = ref<File[]>([]);

watch(() => props.open, async open => {
  if (!open) return;
  kept.value = [...props.attachments];
  added.value = [];
  await nextTick();
  textarea.value?.focus();
});

const emptyEdit = computed(() => !props.modelValue.trim() && kept.value.length === 0 && added.value.length === 0);

const removeKept = (id: string) => { kept.value = kept.value.filter(item => item.id !== id); };
const removeAdded = (index: number) => { added.value = added.value.filter((_, at) => at !== index); };
const pickFiles = (event: Event): void => {
  const input = event.target as HTMLInputElement;
  added.value = [...added.value, ...Array.from(input.files ?? [])];
  // 清空选择，同一批文件移掉后还能再选一次。
  input.value = '';
};
/** 共享输入框吐出的可能是 number/null，统一收成字符串再抛给上层。 */
const updateText = (value: string | number | null | undefined): void => {
  emit('update:modelValue', value == null ? '' : String(value));
};

const submit = (): void => {
  if (props.busy || emptyEdit.value) return;
  emit('submit', {keepAttachmentIds: kept.value.map(item => item.id), attachments: [...added.value]});
};</script>

<template>
  <Teleport to="body">
    <div v-if="open" class="fixed inset-0 z-[99990] flex items-center justify-center bg-lx-surface-hover backdrop-blur-sm p-4"
      @click.self="!busy && emit('cancel')" @keydown.esc.stop="!busy && emit('cancel')">
      <section role="dialog" aria-modal="true" :aria-label="t('chat.controls.editResend')"
        class="w-full max-w-2xl rounded-2xl border border-lx-border dark:border-lx-border-subtle bg-lx-surface p-5 shadow-xl">
        <h2 class="text-base font-semibold text-lx-primary dark:text-lx-primary-soft">{{ t('chat.controls.editResend') }}</h2>
        <p class="mt-2 text-sm text-lx-muted">{{ t('chat.controls.resendWarning') }}</p>
        <LxInput
          ref="textarea"
          :model-value="modelValue"
          :disabled="busy"
          :label="t('chat.controls.editedPrompt')"
          multiline
          size="lg"
          rows="7"
          class="mt-4 w-full resize-y select-text"
          @update:model-value="updateText"
        />
        <div class="mt-3" data-testid="resend-attachments">
          <div class="flex items-center gap-2">
            <span class="text-xs text-lx-faint">{{ t('chat.controls.resendAttachmentsLabel') }}</span>
            <button type="button" :disabled="busy" data-testid="resend-attachment-add"
              class="rounded-lg border border-lx-border-strong dark:border-lx-border-subtle px-2 py-1 text-xs text-lx-secondary cursor-pointer disabled:opacity-50"
              @click="filePicker?.click()">{{ t('chat.controls.resendAttachmentAdd') }}</button>
            <input ref="filePicker" type="file" multiple class="hidden" data-testid="resend-attachment-input" @change="pickFiles" />
          </div>
          <div v-if="kept.length || added.length" class="mt-2 flex flex-wrap gap-1.5">
            <span v-for="attachment in kept" :key="attachment.id" data-testid="resend-attachment"
              class="inline-flex h-[28px] items-center gap-1.5 rounded-lg border border-lx-border-subtle bg-lx-primary/8 pl-1.5 pr-1.5 text-xs text-lx-secondary">
              <img v-if="isImageAttachment(attachment)" :src="sessionAttachmentUrl(sessionId, attachment.id)"
                :alt="attachment.name" class="h-4 w-4 flex-none rounded object-cover" />
              <span v-else class="rounded bg-lx-primary/10 px-1 text-[10px]">{{ resolveAttachmentExtLabel(attachment) }}</span>
              <span class="max-w-[150px] truncate" :title="attachment.name">{{ attachment.name }}</span>
              <button type="button" :disabled="busy"
                class="inline-grid h-[18px] w-[18px] cursor-pointer place-items-center rounded-[5px] border-0 bg-transparent p-0 text-inherit opacity-60 hover:bg-lx-primary/10 hover:opacity-100"
                :title="t('chat.input.removeAttachment')" :aria-label="t('chat.input.removeAttachmentNamed', { name: attachment.name })"
                data-testid="resend-attachment-remove" @click="removeKept(attachment.id)">
                <HugeiconsIcon :icon="Cancel01Icon as IconArray" :size="10" :stroke-width="2.5" />
              </button>
            </span>
            <span v-for="(file, index) in added" :key="`added-${index}-${file.name}`" data-testid="resend-attachment-added"
              class="inline-flex h-[28px] items-center gap-1.5 rounded-lg border border-lx-border-subtle bg-lx-accent/10 pl-2 pr-1.5 text-xs text-lx-secondary">
              <span class="max-w-[150px] truncate" :title="file.name">{{ file.name }}</span>
              <button type="button" :disabled="busy"
                class="inline-grid h-[18px] w-[18px] cursor-pointer place-items-center rounded-[5px] border-0 bg-transparent p-0 text-inherit opacity-60 hover:bg-lx-primary/10 hover:opacity-100"
                :title="t('chat.input.removeAttachment')" :aria-label="t('chat.input.removeAttachmentNamed', { name: file.name })"
                data-testid="resend-attachment-added-remove" @click="removeAdded(index)">
                <HugeiconsIcon :icon="Cancel01Icon as IconArray" :size="10" :stroke-width="2.5" />
              </button>
            </span>
          </div>
        </div>
        <div class="mt-4 flex justify-end gap-2">
          <button type="button" :disabled="busy" class="rounded-lg border border-lx-border-strong dark:border-lx-border-subtle px-4 py-2 text-sm text-lx-secondary cursor-pointer disabled:opacity-50"
            @click="emit('cancel')">{{ t('common.cancel') }}</button>
          <button type="button" :disabled="busy || emptyEdit" data-testid="confirm-resend"
            class="rounded-lg bg-lx-accent px-4 py-2 text-sm text-lx-on-accent cursor-pointer disabled:opacity-50"
            @click="submit">{{ busy ? t('chat.controls.resending') : t('chat.controls.confirmResend') }}</button>
        </div>
      </section>
    </div>
  </Teleport>
</template>
