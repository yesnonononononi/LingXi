<script setup lang="ts">
/**
 * LxSwitch：全站「开关」的唯一原语。
 *
 * <p>收口设置页散落的 16 处手写 `<button role="switch">`，统一轨道尺寸、拇指位移动画、
 * 语义令牌配色与禁用态，避免各 tab 各自维护一套 `.xxx-switch` scoped CSS。</p>
 *
 * <p>默认支持 `v-model`（`modelValue` + `update:modelValue`），也兼容受控写法
 * `:model-value="enabled" @update:model-value="handleToggle"`。所有透传属性（`data-testid`、
 * `data-role`、`aria-label`、`title`、`class`）直达根 `<button>`。</p>
 */
import {computed, useAttrs} from 'vue';

defineOptions({inheritAttrs: false});

const props = withDefaults(
  defineProps<{
    modelValue: boolean;
    size?: 'sm' | 'md';
    disabled?: boolean;
    /** 无障碍名称；不传时回退到调用方透传的 aria-label */
    label?: string;
  }>(),
  {
    size: 'md',
    disabled: false,
    label: undefined,
  }
);

const emit = defineEmits<{
  (event: 'update:modelValue', value: boolean): void;
}>();

const attrs = useAttrs();

const ariaLabel = computed(() => props.label ?? (attrs['aria-label'] as string | undefined));

const trackSizeClass = computed(() => (props.size === 'sm' ? 'h-[18px] w-8' : 'h-5 w-9'));

const thumbClass = computed(() => {
  if (props.size === 'sm') {
    return [
      'h-3.5 w-3.5',
      props.modelValue ? 'translate-x-[15px]' : 'translate-x-[2px]',
    ];
  }
  return [
    'h-4 w-4',
    props.modelValue ? 'translate-x-[18px]' : 'translate-x-[2px]',
  ];
});

function handleClick(): void {
  if (props.disabled) return;
  emit('update:modelValue', !props.modelValue);
}
</script>

<template>
  <button
    v-bind="$attrs"
    type="button"
    role="switch"
    :aria-checked="modelValue"
    :aria-label="ariaLabel"
    :disabled="disabled"
    class="relative inline-flex shrink-0 cursor-pointer items-center rounded-full border-0 p-0 outline-none transition-colors duration-200 focus-visible:ring-2 focus-visible:ring-lx-accent/40 disabled:cursor-not-allowed disabled:opacity-50"
    :class="[
      trackSizeClass,
      modelValue ? 'bg-lx-accent' : 'bg-lx-surface-active',
    ]"
    @click="handleClick"
  >
    <span
      aria-hidden="true"
      class="pointer-events-none inline-block rounded-full bg-lx-on-accent shadow-sm transition-transform duration-200"
      :class="thumbClass"
    />
  </button>
</template>
