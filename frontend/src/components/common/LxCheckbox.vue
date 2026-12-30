<script setup lang="ts">
/**
 * LxCheckbox：全站「复选框」的唯一原语。
 *
 * <p>收口设置页散落的原生 `<input type="checkbox">`（含各处不一致的 `accent-lx-accent`
 * 与自定义 `.sec-check__input` 样式），底层仍保留原生 `<input type="checkbox">` 以维持完整
 * 键盘/无障碍语义与测试选择器兼容性。</p>
 *
 * <p>同时支持布尔 `v-model`（`boolean`）与多选数组 `v-model`（配合 `value` prop），
 * 也兼容受控 `:model-value` + `@update:model-value`。</p>
 */
import {computed, useAttrs} from 'vue';

defineOptions({inheritAttrs: false});

const props = withDefaults(
  defineProps<{
    modelValue?: boolean | Array<string | number>;
    /** 多选数组模式下当前项的值 */
    value?: string | number;
    disabled?: boolean;
    indeterminate?: boolean;
    /** 无障碍名称；不传时回退到调用方透传的 aria-label */
    label?: string;
  }>(),
  {
    modelValue: false,
    value: undefined,
    disabled: false,
    indeterminate: false,
    label: undefined,
  }
);

const emit = defineEmits<{
  (event: 'update:modelValue', value: boolean | Array<string | number>): void;
  (event: 'change', value: boolean): void;
}>();

const attrs = useAttrs();

const ariaLabel = computed(() => props.label ?? (attrs['aria-label'] as string | undefined));

const isChecked = computed<boolean>(() => {
  if (Array.isArray(props.modelValue)) {
    return props.value !== undefined && props.modelValue.includes(props.value);
  }
  return Boolean(props.modelValue);
});

function handleChange(event: Event): void {
  const checked = (event.target as HTMLInputElement).checked;
  if (Array.isArray(props.modelValue) && props.value !== undefined) {
    const next = checked
      ? (props.modelValue.includes(props.value) ? props.modelValue : [...props.modelValue, props.value])
      : props.modelValue.filter((item) => item !== props.value);
    emit('update:modelValue', next);
  } else {
    emit('update:modelValue', checked);
  }
  emit('change', checked);
}
</script>

<template>
  <span
    class="relative inline-flex h-4 w-4 shrink-0 items-center justify-center align-middle"
    :class="disabled ? 'cursor-not-allowed opacity-50' : 'cursor-pointer'"
  >
    <input
      v-bind="$attrs"
      type="checkbox"
      :checked="isChecked"
      :value="value"
      :disabled="disabled"
      :indeterminate="indeterminate"
      :aria-label="ariaLabel"
      class="peer absolute inset-0 m-0 h-full w-full cursor-pointer opacity-0 disabled:cursor-not-allowed"
      @change="handleChange"
    />
    <span
      aria-hidden="true"
      class="pointer-events-none relative flex h-3.5 w-3.5 items-center justify-center rounded-[4px] border transition-colors peer-focus-visible:ring-2 peer-focus-visible:ring-lx-accent/40"
      :class="
        isChecked || indeterminate
          ? 'border-lx-accent bg-lx-accent text-lx-on-accent'
          : 'border-lx-border-strong bg-lx-surface peer-hover:border-lx-primary/50'
      "
    >
      <svg
        v-if="indeterminate && !isChecked"
        class="absolute inset-0 m-auto h-2.5 w-2.5"
        viewBox="0 0 12 12"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
      >
        <line x1="2.5" y1="6" x2="9.5" y2="6" />
      </svg>
      <svg
        v-else-if="isChecked"
        class="absolute inset-0 m-auto h-2.5 w-2.5"
        viewBox="0 0 12 12"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
        stroke-linecap="round"
        stroke-linejoin="round"
      >
        <polyline points="2.2 6.3 4.9 9 9.8 3.2" />
      </svg>
    </span>
  </span>
</template>
