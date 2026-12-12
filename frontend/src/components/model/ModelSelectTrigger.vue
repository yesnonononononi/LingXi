<script setup lang="ts">
import ProviderIcon from './ProviderIcon.vue';
import type {SelectOption} from '../../types/ui';

/**
 * 模型下拉的触发器内容：提供商图标 + 「提供商 / 模型」。
 *
 * <p>设置页里凡是要选模型的地方（旁路、生图、语音）都用它，
 * 免得同一个页面的三个下拉各写一份触发器，图标和分隔符慢慢跑偏。</p>
 */
defineProps<{
  selected?: SelectOption<string> | null;
  isOpen?: boolean;
  placeholder: string;
}>();
</script>

<template>
  <span class="flex min-w-0 flex-1 items-center gap-1.5">
    <ProviderIcon
      v-if="selected?.groupIcon"
      :icon="selected.groupIcon"
      :name="selected.group ?? selected.label"
      :size="14"
    />
    <span class="truncate">
      <template v-if="selected?.group">{{ selected.group }} / </template>{{ selected?.label ?? placeholder }}
    </span>
  </span>
  <svg
    class="w-3 h-3 shrink-0 text-lx-muted transition-transform duration-200"
    :class="{ 'rotate-180': isOpen }"
    fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"
  >
    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 9l-7 7-7-7" />
  </svg>
</template>
