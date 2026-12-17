<script setup lang="ts">
import {computed} from 'vue';
import {Doc01Icon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import type {MessageAttachment} from '../../types/chat';
import {formatAttachmentMeta, resolveAttachmentExtLabel} from '../../utils/messageAttachment';
import {resolveAttachmentMenuItems} from '../../utils/contextMenu';
import {useContextMenu} from '../../composables/useContextMenu';
import {t} from '../../i18n';

const props = defineProps<{
  attachment: MessageAttachment;
  isDark?: boolean;
  opening?: boolean;
  error?: string;
  /** 右键菜单只在桌面端可用：预览框与文件管理器靠的都是主进程落盘的本机副本。 */
  menuEnabled?: boolean;
}>();

const emit = defineEmits<{
  (e: 'open', attachment: MessageAttachment): void;
  (e: 'preview', attachment: MessageAttachment): void;
  (e: 'revealLocalFile', attachment: MessageAttachment): void;
}>();

const { openCommandMenu } = useContextMenu();

const metaText = computed(() => formatAttachmentMeta(props.attachment));
const extLabel = computed(() => resolveAttachmentExtLabel(props.attachment));
const isPdf = computed(() => extLabel.value === 'PDF');
const tooltip = computed(() => (
  props.error
    ? `${props.attachment.name} · ${props.error}`
    : `${props.attachment.name} · ${t('chat.message.openAttachment')}`
));

function handleClick(): void {
  if (props.opening) return;
  emit('open', props.attachment);
}

/**
 * 右键：这张卡只有两件事 —— 在右侧预览框里看、在文件管理器里定位。
 *
 * <p>两种动作都要先让主进程把附件落到本机临时目录，所以卡片只发事件，落盘与错误出口留给宿主。
 * 真弹出菜单才 preventDefault，否则文档监听（全站唯一的浮层）会再按文本命令弹一份。</p>
 */
function handleContextMenu(event: MouseEvent): void {
  if (!props.menuEnabled) return;
  const opened = openCommandMenu(event, resolveAttachmentMenuItems(props.attachment.kind), {
    previewAttachment: () => emit('preview', props.attachment),
    revealLocalFile: () => emit('revealLocalFile', props.attachment),
  });
  if (opened) event.preventDefault();
}
</script>

<template>
  <div class="inline-flex flex-col items-start max-w-full">
    <button
      type="button"
      data-testid="message-attachment-card"
      :disabled="props.opening"
      :title="tooltip"
      class="inline-flex items-center gap-2 pl-2 pr-2.5 py-1.5 rounded-xl text-xs text-left select-none transition-all duration-150 border max-w-full whitespace-normal outline-none"
      :class="[
        props.opening ? 'cursor-wait opacity-75' : 'cursor-pointer',
        props.isDark
          ? 'bg-lx-surface-elevated/90 hover:bg-lx-surface-elevated border-lx-border-strong/60 text-lx-secondary'
          : 'bg-lx-surface-sunken hover:bg-lx-surface-active/70 border-lx-border text-lx-primary-soft'
      ]"
      @click="handleClick"
      @contextmenu="handleContextMenu"
    >
      <span
        class="w-6 h-6 rounded-lg flex items-center justify-center shrink-0"
        :class="isPdf
          ? (props.isDark ? 'bg-lx-danger/15 text-lx-danger' : 'bg-lx-danger/10 text-lx-danger')
          : (props.isDark ? 'bg-lx-accent/20 text-lx-accent' : 'bg-lx-accent/10 text-lx-accent')"
      >
        <HugeiconsIcon :icon="Doc01Icon as IconArray" :size="14" :stroke-width="2" />
      </span>
      <span class="flex flex-col min-w-0">
        <span class="font-medium truncate max-w-[150px] sm:max-w-[210px] leading-tight text-inherit">
          {{ props.attachment.name }}
        </span>
        <span class="text-[10px] opacity-70 leading-tight mt-0.5">
          {{ props.opening ? t('chat.message.openingAttachment') : metaText }}
        </span>
      </span>
    </button>
    <p v-if="props.error" class="mt-0.5 text-[11px] text-lx-danger max-w-[260px] break-words" role="alert">
      {{ props.error }}
    </p>
  </div>
</template>
