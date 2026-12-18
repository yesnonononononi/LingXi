<script setup lang="ts">
/**
 * 模型选择器默认实现（原 `ChatInputArea.vue` 1575–1632 整段，逐字搬家）。
 *
 * <p>两个生产态由**组件**决定（`drivenModel` 非空 = Agent/团队驱动，选择器不参与本轮，
 * 走徽标态；否则选择器即权威，走 DropUpSelect），消费者只拿到 `drivenModel` 的只读投影：
 * 状态与来源的判定口径留在原组件，替换实现不可能"自己算一份"。</p>
 *
 * <p>`+ 添加自定义模型` 用的是本地哨兵值，专门路由到 `onOpenModelEditor`，不会带着哨兵值
 * 去调 `onUpdateModel`（否则后端会收到一个不存在的 model id）。</p>
 *
 * <p>思考档位收在模型菜单底部的二级菜单里：聚焦或点击「思考强度」项展开档位列表，
 * 选中即回写全局 `reasoning_effort`。</p>
 */
import {computed, nextTick, ref, type CSSProperties} from 'vue';
import {ArrowDown01Icon, SparklesIcon, Tick02Icon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import DropUpSelect from '../common/DropUpSelect.vue';
import ProviderIcon from '../model/ProviderIcon.vue';
import type {SelectOption} from '../../types/ui';
import type {ReasoningEffort} from '../../types/chat';
import {providerGroupedOptions} from '../../utils/modelOptions';
import {t} from '../../i18n';
import type {ChatInputModelSelectorSlotProps} from '../../types/chatInputSlots';

defineOptions({ inheritAttrs: false });

const props = defineProps<ChatInputModelSelectorSlotProps>();

// 基座模型：按提供商分组展示（同一模型名可能来自不同提供商），选中值仍是 model id。
const ADD_CUSTOM_MODEL = '__add_custom_model__';
const modelOptions = computed<SelectOption<string | number>[]>(() => {
  // 分组口径统一走 providerGroupedOptions，避免各入口自己拼一份。
  const options = providerGroupedOptions(props.models, model => model.id ?? '');
  // 不给 group：「+ 添加自定义模型」落在末尾的无名块，不会混进上面任一提供商组。
  options.push({ label: t('chat.input.addCustomModel'), value: ADD_CUSTOM_MODEL });
  return options;
});
const selectedModel = computed<string | number>({
  get: () => props.selectedModelId ?? '',
  set: (value) => { if (value === ADD_CUSTOM_MODEL) { props.onOpenModelEditor(); return; } props.onUpdateModel(value); }
});

// ====== 思考档位二级菜单（focus / click 触发，无阴影） ======
const hasEffortMenu = computed(() => (props.effortOptions?.length ?? 0) > 0 && typeof props.onUpdateEffort === 'function');
const currentEffortLabel = computed(() => {
  const options = props.effortOptions ?? [];
  const matched = options.find(opt => opt.value === props.effort);
  return matched?.label ?? options[1]?.label ?? '';
});

const effortTriggerRef = ref<HTMLElement | null>(null);
const effortSubmenuRef = ref<HTMLElement | null>(null);
const effortSubmenuOpen = ref(false);
const effortSubmenuStyle = ref<CSSProperties>({});
let wasOpenBeforePointer = false;

const updateSubmenuPosition = (): void => {
  const trigger = effortTriggerRef.value;
  if (!trigger) return;
  const rect = trigger.getBoundingClientRect();
  const submenuWidth = 156;
  const gap = 6;
  const vw = window.innerWidth;
  const vh = window.innerHeight;
  const openRight = rect.right + gap + submenuWidth <= vw - 8;
  const left = openRight
    ? rect.right + gap
    : Math.max(8, rect.left - gap - submenuWidth);
  const bottom = Math.max(8, vh - rect.bottom - 4);
  effortSubmenuStyle.value = {
    left: `${left}px`,
    bottom: `${bottom}px`,
    width: `${submenuWidth}px`,
    boxShadow: 'none',
  };
};

const openEffortSubmenu = (): void => {
  if (!effortSubmenuOpen.value) {
    effortSubmenuOpen.value = true;
    void nextTick(updateSubmenuPosition);
  } else {
    updateSubmenuPosition();
  }
};

const closeEffortSubmenuNow = (): void => {
  effortSubmenuOpen.value = false;
  wasOpenBeforePointer = false;
};

const onEffortPointerDown = (): void => {
  wasOpenBeforePointer = effortSubmenuOpen.value;
};

const onEffortTriggerClick = (): void => {
  if (wasOpenBeforePointer) {
    closeEffortSubmenuNow();
  } else {
    openEffortSubmenu();
  }
  wasOpenBeforePointer = false;
};

const onEffortFocusOut = (event: FocusEvent): void => {
  const next = event.relatedTarget as Node | null;
  if (next && (effortTriggerRef.value?.contains(next) || effortSubmenuRef.value?.contains(next))) {
    return;
  }
  closeEffortSubmenuNow();
};

const selectEffort = (value: ReasoningEffort, closeParent: () => void): void => {
  props.onUpdateEffort?.(value);
  closeEffortSubmenuNow();
  closeParent();
};
</script>

<template>
  <!-- 模型：Agent/团队预设驱动时选择器不参与本轮，改显实际生效模型与来源（点击去改预设） -->
  <button
    v-if="props.drivenModel"
    data-slot="model-selector"
    type="button"
    class="inline-flex h-7 max-w-[230px] flex-none cursor-pointer items-center gap-1 rounded-lg border px-2 text-lx-fs-md font-medium whitespace-nowrap transition"
    :class="props.drivenModel.missing
      ? (props.isDark
        ? 'border-lx-warning/40 bg-lx-warning/15 text-lx-warning'
        : 'border-lx-warning-soft bg-lx-warning-soft text-lx-warning')
      : (props.isDark
        ? 'border-lx-border-subtle text-lx-tertiary hover:bg-lx-surface-hover hover:text-lx-primary-soft'
        : 'border-lx-border text-lx-tertiary hover:bg-lx-surface-hover hover:text-lx-primary')"
    :title="props.drivenModel.tip"
    :aria-label="props.drivenModel.tip"
    @mousedown.prevent
    @click="props.onOpenSettingsTab('agents')"
  >
    <svg class="w-3 h-3 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
      <rect x="5" y="11" width="14" height="9" rx="2" />
      <path stroke-linecap="round" d="M8 11V8a4 4 0 018 0v3" />
    </svg>
    <span class="truncate">{{ props.drivenModel.text }}</span>
  </button>

  <!-- 模型选择下拉（无 Agent/团队驱动时，选择器即权威）；panel-scope 经 DropUpSelect 的 $attrs 落到 LxSelect 面板：
       面板 Teleport 到 body，拿不到输入区作用域，靠这个标记让底色跟随输入卡片 -->
  <DropUpSelect
    v-else
    v-model="selectedModel"
    data-slot="model-selector"
    panel-scope="field"
    :options="modelOptions"
    :isDark="props.isDark"
    size="sm"
    :searchable="true"
    :placeholder="t('chat.input.selectModel')"
    trigger-class="inline-flex h-7 flex-none cursor-pointer touch-manipulation items-center gap-1 rounded-lg border-0 bg-transparent px-2 text-lx-fs-md font-medium outline-none select-none text-lx-primary/70 [font:inherit] [-webkit-tap-highlight-color:transparent] [transition:background-color_150ms_ease,color_150ms_ease] hover:bg-lx-primary/8 hover:text-lx-primary whitespace-nowrap"
    @close="closeEffortSubmenuNow"
  >
    <template #trigger="{ selected, isOpen: menuOpen }">
      <ProviderIcon
        v-if="selected?.groupIcon"
        :icon="selected.groupIcon"
        :name="selected.group ?? selected.label"
        :size="14"
      />
      <span class="truncate max-w-[220px] text-lx-fs-md leading-[18px]">
        <template v-if="selected?.group">{{ selected.group }} / </template>{{ selected?.label ?? t('chat.input.selectModel') }}
      </span>
      <HugeiconsIcon
        :icon="(ArrowDown01Icon as IconArray)"
        :size="12"
        :stroke-width="2.5"
        class="shrink-0 origin-center transition-transform duration-200 ease-[cubic-bezier(0.23,1,0.32,1)]"
        :class="menuOpen ? 'rotate-180' : 'rotate-0'"
        aria-hidden="true"
      />
    </template>

    <template v-if="hasEffortMenu" #footer="{ close }">
      <button
        ref="effortTriggerRef"
        type="button"
        data-slot="model-effort-submenu-trigger"
        :aria-expanded="effortSubmenuOpen"
        aria-haspopup="menu"
        :title="t('chat.input.effortTip')"
        class="w-full px-2.5 py-2 rounded-[var(--gs-inner-radius,8px)] text-xs flex items-center gap-2 border-0 bg-transparent text-left cursor-pointer outline-none transition-colors select-none"
        :class="effortSubmenuOpen
          ? 'bg-lx-primary/8 text-lx-primary'
          : 'text-lx-secondary hover:bg-lx-primary/6 hover:text-lx-primary focus-visible:bg-lx-primary/8 focus-visible:text-lx-primary'"
        @pointerdown.stop="onEffortPointerDown"
        @focus="openEffortSubmenu"
        @focusout="onEffortFocusOut"
        @click.stop="onEffortTriggerClick"
        @keydown.esc.stop="closeEffortSubmenuNow"
      >
        <HugeiconsIcon :icon="(SparklesIcon as IconArray)" :size="13" :stroke-width="2" class="shrink-0 opacity-80" />
        <span class="flex-1 min-w-0 truncate">{{ t('chat.input.reasoningEffort') }}</span>
        <span
          class="shrink-0 text-[11px] font-medium"
          :class="props.effortMaxed ? 'text-lx-accent' : 'text-lx-muted'"
        >
          {{ props.effortPending ? t('chat.input.syncing') : currentEffortLabel }}
        </span>
        <svg class="w-3 h-3 shrink-0 opacity-60" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" d="m9 6 6 6-6 6" />
        </svg>
      </button>

      <Teleport to="body">
        <div
          v-if="effortSubmenuOpen"
          ref="effortSubmenuRef"
          data-lx-select-submenu
          data-slot="model-effort-submenu"
          data-popover-scope="field"
          role="menu"
          tabindex="-1"
          :aria-label="t('chat.input.reasoningEffort')"
          :style="effortSubmenuStyle"
          class="fixed z-[1010] p-1 rounded-[12px] border lx-material-popover shadow-none grid gap-px outline-none select-none [animation:prompt-bar-pop_150ms_cubic-bezier(0.23,1,0.32,1)_both] motion-reduce:[animation:none]"
          :class="props.isDark ? 'dark border-lx-border-subtle text-lx-secondary' : 'light border-lx-border text-lx-primary-soft'"
          @pointerdown.stop
          @focusout="onEffortFocusOut"
          @keydown.esc.stop="closeEffortSubmenuNow"
        >
          <div class="px-2.5 py-1 flex items-center justify-between text-[11px] text-lx-faint">
            <span>{{ t('chat.input.reasoningEffort') }}</span>
          </div>
          <button
            v-for="option in props.effortOptions"
            :key="option.value"
            type="button"
            role="menuitemradio"
            :aria-checked="option.value === props.effort"
            class="w-full px-2.5 py-1.5 rounded-[8px] border-0 bg-transparent text-xs flex items-center gap-2 text-left cursor-pointer outline-none transition-colors"
            :class="option.value === props.effort
              ? 'bg-lx-primary/8 text-lx-primary font-medium'
              : 'text-lx-secondary hover:bg-lx-primary/6 hover:text-lx-primary focus-visible:bg-lx-primary/8 focus-visible:text-lx-primary'"
            @click="selectEffort(option.value, close)"
          >
            <span class="flex-1 min-w-0 truncate">{{ option.label }}</span>
            <HugeiconsIcon
              v-if="option.value === props.effort"
              :icon="(Tick02Icon as IconArray)"
              :size="13"
              :stroke-width="2.5"
              class="shrink-0 text-lx-accent"
              aria-hidden="true"
            />
          </button>
        </div>
      </Teleport>
    </template>
  </DropUpSelect>
</template>
