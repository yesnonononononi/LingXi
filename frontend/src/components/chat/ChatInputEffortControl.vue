<script setup lang="ts">
/**
 * 输入区「思考强度」控件：按钮 + 档位浮层 + 滑块。
 *
 * <p><b>受控组件</b>：档位、浮层开合与全部写入口都来自 `ChatInputEffortSlotProps`。
 * 本组件不持有真值、不写 userConfig —— 拖动只表达一个意图，落库、乐观更新与失败回滚
 * 全在宿主的 userConfig store；自己缓存一份档位就会与后端真值分叉。</p>
 *
 * <p>它是槽位 `conversation.input.effort` 的默认实现，插件可整块替换掉。</p>
 */
import {computed, type CSSProperties} from 'vue';
import {HelpCircleIcon, SparklesIcon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import {MUTED, TOOL_BTN} from '../../utils/promptBarStyles';
import {t} from '../../i18n';
import type {ChatInputEffortSlotProps} from '../../types/chatInputSlots';

const props = defineProps<ChatInputEffortSlotProps>();

/** 轨道两端的可拖拽边距（px）：圆点圆心与首尾档位点对齐。 */
const EDGE = 11;

const effortIndex = computed(() => {
  const index = props.options.findIndex(option => option.value === props.effort);
  return index < 0 ? 1 : index;
});
const level = computed(() => props.options[effortIndex.value]?.label ?? '');

const setEffort = (index: number) => {
  const next = Math.max(0, Math.min(props.options.length - 1, index));
  const option = props.options[next];
  if (!option || option.value === props.effort) return;
  props.onChange(option.value);
};

const effortFromPointer = (event: PointerEvent) => {
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect();
  const ratio = (event.clientX - rect.left - EDGE) / Math.max(1, rect.width - 2 * EDGE);
  setEffort(Math.round(ratio * (props.options.length - 1)));
};

const onEffortDown = (event: PointerEvent) => {
  if (event.button !== 0) return;
  const el = event.currentTarget as HTMLElement;
  try {
    el.setPointerCapture(event.pointerId);
  } catch {
    // 指针捕获失败不影响后续 pointermove 按按位判断的拖动。
  }
  el.focus({preventScroll: true});
  effortFromPointer(event);
};

const onEffortMove = (event: PointerEvent) => {
  if (event.buttons & 1) effortFromPointer(event);
};

const onEffortKey = (event: KeyboardEvent) => {
  const step =
    event.key === 'ArrowRight' || event.key === 'ArrowUp' ? 1
    : event.key === 'ArrowLeft' || event.key === 'ArrowDown' ? -1
    : 0;
  if (step) {
    event.preventDefault();
    setEffort(effortIndex.value + step);
  } else if (event.key === 'Home') {
    event.preventDefault();
    setEffort(0);
  } else if (event.key === 'End') {
    event.preventDefault();
    setEffort(props.options.length - 1);
  } else if (event.key === 'Escape') {
    props.onCloseFocus();
  }
};

const stepAt = (index: number) => `calc(${EDGE}px + (100% - ${EDGE * 2}px) * ${index / Math.max(1, props.options.length - 1)})`;
const fillAt = (index: number) => (index === props.options.length - 1 ? '100%' : `calc(${stepAt(index)} + 7px)`);

const effortStyle = computed(
  () =>
    ({
      '--lx-effort-x': stepAt(effortIndex.value),
      '--lx-effort-fill': fillAt(effortIndex.value),
    }) as CSSProperties,
);

const toggle = () => props.onOpenChange(!props.open);
</script>

<template>
  <!-- 浮层锚在这个 wrapper 上（bottom-full 紧贴按钮上沿），配色与「+」分组菜单同一套 -->
  <span class="relative inline-flex shrink-0">
    <button
      type="button"
      :class="TOOL_BTN"
      data-slot="chat-input-effort-trigger"
      :aria-label="t('chat.input.selectEffort')"
      :aria-expanded="open"
      :data-on="open ? '' : undefined"
      :data-max="maxed ? '' : undefined"
      :title="t('chat.input.selectEffortTip')"
      @mousedown.prevent
      @click="toggle"
    >
      <HugeiconsIcon :icon="SparklesIcon as IconArray" :size="13" :stroke-width="2" />
      <span>{{ level }}</span>
    </button>

    <SlotOutlet
      v-if="open"
      name="conversation.input.popoverShell"
      kind="hoc"
      entry-key="effort"
      :owner="{ kind: 'effort' }"
    >
      <div
        data-slot="chat-input-effort-menu"
        class="bottom-full z-50 absolute left-0 w-[236px] p-3 origin-bottom-left rounded-[14px] border lx-material-popover [animation:prompt-bar-pop_180ms_cubic-bezier(0.23,1,0.32,1)_both] motion-reduce:[animation:none]"
        :class="isDark ? 'border-lx-border-subtle text-lx-secondary' : 'border-lx-border text-lx-primary-soft'"
        role="dialog"
        aria-label="Effort"
      >
        <div class="flex items-center gap-2 text-lx-fs-lg leading-[18px]">
          <span :class="MUTED">{{ t('chat.input.reasoningEffort') }}</span>
          <span class="font-medium">{{ level }}</span>
          <span v-if="pending" role="status" class="text-xs" :class="MUTED">{{ t('chat.input.syncing') }}</span>
          <span class="inline-flex ml-auto cursor-help" :class="MUTED" :title="t('chat.input.effortTip')">
            <HugeiconsIcon :icon="HelpCircleIcon as IconArray" :size="14" :stroke-width="1.8" />
          </span>
        </div>
        <div class="flex justify-between mt-3 text-lx-fs-md leading-4" :class="MUTED">
          <span>Faster</span>
          <span>Smarter</span>
        </div>
        <div
          class="relative mt-2 bg-lx-primary/8 rounded-[11px] outline-none h-[22px] touch-none cursor-pointer select-none"
          role="slider"
          tabindex="0"
          aria-label="Effort"
          :aria-valuemin="0"
          :aria-valuemax="options.length - 1"
          :aria-valuenow="effortIndex"
          :aria-valuetext="level"
          :style="effortStyle"
          @pointerdown="onEffortDown"
          @pointermove="onEffortMove"
          @keydown="onEffortKey"
        >
          <span
            class="left-0 absolute inset-y-0 bg-lx-primary/18 [width:var(--lx-effort-fill)] group-data-[max]:bg-lx-accent-spark/35 rounded-[11px] motion-reduce:[transition:background-color_300ms_ease] [transition:width_220ms_cubic-bezier(0.23,1,0.32,1),background-color_300ms_ease]"
          />
          <i
            v-for="(option, index) in options"
            :key="option.value"
            class="top-1/2 absolute -mt-0.5 -ml-0.5 bg-lx-primary/30 rounded-full w-1 h-1"
            :style="{ left: stepAt(index) }"
          />
          <span
            class="-top-[3px] absolute shadow-lx-1 -ml-[7px] bg-lx-primary [left:var(--lx-effort-x)] group-data-[max]:bg-lx-accent-spark rounded-[7px] w-3.5 h-7 motion-reduce:[transition:background-color_300ms_ease] [transition:left_220ms_cubic-bezier(0.23,1,0.32,1),background-color_300ms_ease]"
          />
        </div>
      </div>
    </SlotOutlet>
  </span>
</template>
