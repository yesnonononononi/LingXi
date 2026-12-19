<script setup lang="ts">
/**
 * LxInput：全站「输入框」的唯一外壳（单行 `<input>` 与多行 `<textarea>` 同一套外观）。
 *
 * <p><b>为什么存在</b>：此前一堆 `<input>` 各写各的样式，光"输入框长什么样"就有好几套说法
 * （`rounded-xl border` / `border-b` / `border-none` / 只靠外层容器描边）。本组件把**外观契约**
 * 收成一份：<b>无 border、无 ring、无 focus ring</b>——输入框是一块"下沉底色"，<b>聚焦前后底色不变</b>，
 * 焦点只由光标和文字表现，既不画线也不发光。</p>
 *
 * <p><b>契约</b>：根元素就是原生 `input`，没有包装层——`id` / `aria-*` / `data-testid` / `name` /
 * `min` / `maxlength` / `@keydown` / `@blur` 等全部直达输入元素。视觉只由 {@code variant} +
 * {@code size} + {@code align} 决定，调用方只传布局类（`w-full` / `flex-1` / `min-w-0` / `font-mono`）。</p>
 *
 * <p><b>底色走专属令牌</b>：`--lx-field-bg`（暗 `#212123` / 亮 `#fcfcfc`，两套主题都是不透明色）。
 * 亮色不能用纯白：`--lx-canvas` / `--lx-surface` 亮色就是 `#ffffff`，无边框输入框在白底上会直接隐形。
 * 不要拿 `surface-sunken` / `surface-hover` / `surface-active` 这类**通用面板/叠加层**令牌当输入框底色：
 * 那些被全站卡片、hover 态共用，动一处等于换整站皮；叠加层还要和父容器合成，结果随主题反向。</p>
 *
 * <p><b>输入法</b>：组词期间的 `input` 不写回 model，渲染值同时锁在组词中的 DOM 文本上，
 * 避免父组件重渲染把拼音打回上一次的值（中文场景下就是肉眼可见的输错字）。</p>
 */
import {computed, ref} from 'vue';

const [model, modifiers] = defineModel<string | number | null | undefined>({ default: '' });

const props = withDefaults(defineProps<{
  /** 原生 input type；密码框这类动态类型直接传表达式（multiline 时忽略） */
  type?: string;
  /**
   * 多行：渲染 `<textarea>`，`rows` / `resize-*` 照常经属性转发。
   * 原生 resize 手柄没有下限（Chrome 能拖到 15px 的细缝），这里统一兜一层 `min-h-9`（约一行字）
   * —— 调用方传更大的 `min-h-*` 时以调用方为准；需要限制拖动方向就自己传 `resize-y` / `resize-none`。
   */
  multiline?: boolean;
  /** field = 下沉底色的常规输入框；plain = 透明底，用于行内重命名 / 地址栏 / 菜单内搜索 */
  variant?: 'field' | 'plain';
  size?: 'sm' | 'md' | 'lg';
  /** 数字类输入右对齐 */
  align?: 'left' | 'right';
  placeholder?: string;
  /** 输入框自身的无障碍名称 */
  label?: string;
  disabled?: boolean;
  readonly?: boolean;
}>(), {
  type: 'text',
  multiline: false,
  variant: 'field',
  size: 'md',
  align: 'left',
  disabled: false,
  readonly: false,
});

defineOptions({ inheritAttrs: false });

/** 尺寸只决定内边距、圆角与字号；边框已经彻底不存在，不需要任何尺寸分支去处理它。 */
const skinClass = computed(() => {
  const size = props.size;
  if (props.variant === 'plain') {
    // 行内编辑 / 地址栏 / 菜单内搜索：内边距由调用方或外层容器决定，组件不掺和
    return `rounded-md bg-transparent text-inherit placeholder:text-lx-muted ${size === 'lg' ? 'text-sm' : 'text-xs'}`;
  }
  return {
    sm: 'rounded-lg px-2.5 py-1.5 text-xs',
    md: 'rounded-xl px-3 py-2 text-xs',
    lg: 'rounded-xl px-3 py-2 text-sm',
  }[size] + ' bg-lx-field-bg text-lx-primary placeholder:text-lx-field-placeholder';
});

const alignClass = computed(() => (props.align === 'right' ? 'text-right' : ''));

const inputEl = ref<HTMLInputElement | HTMLTextAreaElement | null>(null);

/** 调用方需要 focus / select 时走这里：组件实例本身不是 DOM 元素。 */
defineExpose({
  inputEl,
  focus: (): void => inputEl.value?.focus(),
  select: (): void => inputEl.value?.select(),
});

const composing = ref(false);
/** 组词中锁住的 DOM 文本：父组件重渲染时 Vue 会用渲染值回写 el.value，锁住才不会打断组词。 */
const composingText = ref('');

const renderValue = computed<string | number>(() => {
  if (composing.value) return composingText.value;
  return model.value ?? '';
});

const commit = (raw: string): void => {
  const text = modifiers.trim ? raw.trim() : raw;
  model.value = modifiers.number && text !== '' && !Number.isNaN(Number(text)) ? Number(text) : text;
};

const onInput = (event: Event): void => {
  const raw = (event.target as HTMLInputElement).value;
  if (composing.value) composingText.value = raw;
  else commit(raw);
};

const onCompositionStart = (event: CompositionEvent): void => {
  composing.value = true;
  composingText.value = (event.target as HTMLInputElement).value;
};

const onCompositionEnd = (event: CompositionEvent): void => {
  composing.value = false;
  commit((event.target as HTMLInputElement).value);
};
</script>

<template>
  <textarea
    v-if="multiline"
    ref="inputEl"
    v-bind="$attrs"
    :value="renderValue"
    :placeholder="placeholder"
    :disabled="disabled"
    :readonly="readonly"
    :aria-label="label"
    :class="['outline-none disabled:opacity-60 disabled:cursor-not-allowed', skinClass, alignClass, 'min-h-9']"
    @input="onInput"
    @compositionstart="onCompositionStart"
    @compositionend="onCompositionEnd"
  ></textarea>
  <input
    v-else
    ref="inputEl"
    v-bind="$attrs"
    :type="type"
    :value="renderValue"
    :placeholder="placeholder"
    :disabled="disabled"
    :readonly="readonly"
    :aria-label="label"
    :class="['outline-none disabled:opacity-60 disabled:cursor-not-allowed', skinClass, alignClass]"
    @input="onInput"
    @compositionstart="onCompositionStart"
    @compositionend="onCompositionEnd"
  />
</template>
