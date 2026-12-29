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
 * <p>思考档位与上下文窗口档位收在模型菜单底部的二级菜单里：聚焦或点击触发项展开档位列表。</p>
 */
import {computed, nextTick, ref, type CSSProperties} from 'vue';
import {ArrowUp01Icon, SparklesIcon, Tick02Icon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import DropUpSelect from '../common/DropUpSelect.vue';
import LxInput from '../common/LxInput.vue';
import ProviderIcon from '../model/ProviderIcon.vue';
import type {SelectOption} from '../../types/ui';
import type {ReasoningEffort} from '../../types/chat';
import {
  isCustomReasoningEffort,
  normalizeReasoningEffort,
  REASONING_EFFORT_MAX_LENGTH,
  validateReasoningEffort,
  type ContextWindowPreset,
} from '../../utils/enum';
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

// ====== 思考档位 & 上下文窗口二级菜单（focus / click 触发，无阴影） ======
type FooterSubmenu = 'effort' | 'context';

const CONTEXT_TRIGGER_TITLE = computed(() => t('chat.input.contextWindowTip'));

const hasEffortMenu = computed(() => (props.effortOptions?.length ?? 0) > 0 && typeof props.onUpdateEffort === 'function');
const isCurrentEffortCustom = computed(() => isCustomReasoningEffort(props.effort));
const currentEffortLabel = computed(() => {
  const options = props.effortOptions ?? [];
  const matched = options.find(opt => opt.value === props.effort);
  if (matched) return matched.label;
  if (isCurrentEffortCustom.value && props.effort) return props.effort;
  return options[1]?.label ?? '';
});

/** 触发区常驻徽标的文案：与二级菜单同一口径（落库中显示同步中，自定义档位透原值）。 */
const effortBadgeLabel = computed(() =>
  props.effortPending ? t('chat.input.syncing') : currentEffortLabel.value,
);
const customEffortOpen = ref(false);
const customEffortDraft = ref('');
const customEffortError = ref('');
const customEffortInputRef = ref<{ focus?: () => void } | null>(null);

/** 上下文窗口档位：真值在 props（userConfig store），回调后由宿主落库。 */
const hasContextWindowMenu = computed(
  () => (props.contextWindowOptions?.length ?? 0) > 0 && typeof props.onUpdateContextWindow === 'function',
);
const selectedContextWindow = computed<ContextWindowPreset>(() => props.contextWindow ?? '256k');
const currentContextWindowLabel = computed(() => {
  const options = props.contextWindowOptions ?? [];
  const matched = options.find(opt => opt.value === selectedContextWindow.value);
  return matched?.label ?? options[0]?.label ?? '';
});

const effortTriggerRef = ref<HTMLElement | null>(null);
const contextTriggerRef = ref<HTMLElement | null>(null);
const submenuRef = ref<HTMLElement | null>(null);
const activeSubmenu = ref<FooterSubmenu | null>(null);
const submenuStyle = ref<CSSProperties>({});
let openBeforePointer: FooterSubmenu | null = null;

const triggerFor = (kind: FooterSubmenu): HTMLElement | null =>
  kind === 'effort' ? effortTriggerRef.value : contextTriggerRef.value;

const updateSubmenuPosition = (kind: FooterSubmenu): void => {
  const trigger = triggerFor(kind);
  if (!trigger) return;
  const rect = trigger.getBoundingClientRect();
  const submenuWidth = 176;
  const gap = 6;
  const vw = window.innerWidth;
  const vh = window.innerHeight;
  const openRight = rect.right + gap + submenuWidth <= vw - 8;
  const left = openRight
    ? rect.right + gap
    : Math.max(8, rect.left - gap - submenuWidth);
  const bottom = Math.max(8, vh - rect.bottom - 4);
  submenuStyle.value = {
    left: `${left}px`,
    bottom: `${bottom}px`,
    width: `${submenuWidth}px`,
    boxShadow: 'none',
  };
};

const openSubmenu = (kind: FooterSubmenu): void => {
  if (activeSubmenu.value !== kind) {
    activeSubmenu.value = kind;
    void nextTick(() => updateSubmenuPosition(kind));
  } else {
    updateSubmenuPosition(kind);
  }
};

const closeSubmenuNow = (): void => {
  activeSubmenu.value = null;
  openBeforePointer = null;
  customEffortOpen.value = false;
  customEffortError.value = '';
};

const onSubmenuPointerDown = (kind: FooterSubmenu): void => {
  openBeforePointer = activeSubmenu.value === kind ? kind : null;
};

const onSubmenuTriggerClick = (kind: FooterSubmenu): void => {
  if (openBeforePointer === kind) {
    closeSubmenuNow();
  } else {
    openSubmenu(kind);
  }
  openBeforePointer = null;
};

const onSubmenuFocusOut = (event: FocusEvent): void => {
  const next = event.relatedTarget as Node | null;
  if (
    next &&
    (effortTriggerRef.value?.contains(next) ||
      contextTriggerRef.value?.contains(next) ||
      submenuRef.value?.contains(next))
  ) {
    return;
  }
  closeSubmenuNow();
};

const selectEffort = (value: ReasoningEffort, closeParent: () => void): void => {
  props.onUpdateEffort?.(value);
  closeSubmenuNow();
  closeParent();
};

const openCustomEffortEditor = (): void => {
  customEffortDraft.value = isCurrentEffortCustom.value && props.effort ? props.effort : '';
  customEffortError.value = '';
  customEffortOpen.value = true;
  void nextTick(() => {
    updateSubmenuPosition('effort');
    customEffortInputRef.value?.focus?.();
  });
};

const submitCustomEffort = (closeParent: () => void): void => {
  const reason = validateReasoningEffort(customEffortDraft.value);
  if (reason !== null) {
    customEffortError.value = reason === 'tooLong'
      ? t('reasoning.invalidTooLong')
      : reason === 'whitespace'
        ? t('reasoning.invalidWhitespace')
        : t('reasoning.invalidEmpty');
    return;
  }
  const normalized = normalizeReasoningEffort(customEffortDraft.value);
  if (!normalized) return;
  props.onUpdateEffort?.(normalized);
  closeSubmenuNow();
  closeParent();
};

const onSubmenuEscape = (): void => {
  if (activeSubmenu.value === 'effort' && customEffortOpen.value) {
    customEffortOpen.value = false;
    customEffortError.value = '';
    void nextTick(() => updateSubmenuPosition('effort'));
    return;
  }
  closeSubmenuNow();
};

const selectContextWindow = (value: ContextWindowPreset, closeParent: () => void): void => {
  props.onUpdateContextWindow?.(value);
  closeSubmenuNow();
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
    @click="props.onOpenSettingsTab(props.drivenModel.settingsTab ?? 'agents')"
  >
    <svg class="w-3 h-3 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
      <rect x="5" y="11" width="14" height="9" rx="2" />
      <path stroke-linecap="round" d="M8 11V8a4 4 0 018 0v3" />
    </svg>
    <span class="truncate">{{ props.drivenModel.text }}</span>
  </button>

  <!-- 模型选择下拉（无 Agent/团队驱动时，选择器即权威）；panel-scope 经 DropUpSelect 的 $attrs 落到 LxSelect 面板：
       面板 Teleport 到 body，拿不到输入区作用域，靠这个标记让底色跟随输入卡片。
       触发器坐在工具栏右端（发送按钮左侧），面板贴触发器右沿展开，才不越过卡片右边界 -->
  <DropUpSelect
    v-else
    v-model="selectedModel"
    data-slot="model-selector"
    panel-scope="field"
    :options="modelOptions"
    :isDark="props.isDark"
    align="right"
    size="sm"
    :searchable="true"
    :panel-min-width="240"
    :placeholder="t('chat.input.selectModel')"
    trigger-class="inline-flex h-7 flex-none cursor-pointer touch-manipulation items-center gap-1 rounded-lg border-0 bg-transparent px-2 text-lx-fs-md font-medium outline-none select-none text-lx-primary/70 [font:inherit] [-webkit-tap-highlight-color:transparent] [transition:background-color_150ms_ease,color_150ms_ease] hover:bg-lx-primary/8 hover:text-lx-primary whitespace-nowrap"
    @close="closeSubmenuNow"
  >
    <template #trigger="{ selected, isOpen: menuOpen }">
      <ProviderIcon
        v-if="selected?.groupIcon"
        :icon="selected.groupIcon"
        :name="selected.group ?? selected.label"
        :size="14"
      />
      <span class="truncate max-w-[220px] text-lx-fs-md leading-[18px]">
        {{ selected?.label ?? t('chat.input.selectModel') }}
      </span>
      <!-- 思考强度常驻徽标：淡灰小字挂在模型名右侧，纯展示（写入口仍在下方二级菜单）；
           最强档复用共享扫光 `.lx-sweep-text` 表示「已拉满」，其余档位保持静态。 -->
      <span
        v-if="hasEffortMenu"
        data-slot="model-effort-badge"
        class="max-w-[72px] shrink-0 truncate text-lx-fs-sm leading-4 tabular-nums"
        :class="props.effortMaxed ? 'lx-sweep-text lx-sweep-text--slow' : 'text-lx-muted'"
        :title="`${t('chat.input.reasoningEffort')} · ${effortBadgeLabel}`"
      >{{ effortBadgeLabel }}</span>
      <HugeiconsIcon
        :icon="(ArrowUp01Icon as IconArray)"
        :size="12"
        :stroke-width="2.5"
        class="shrink-0 origin-center transition-transform duration-200 ease-[cubic-bezier(0.23,1,0.32,1)]"
        :class="menuOpen ? 'rotate-180' : 'rotate-0'"
        aria-hidden="true"
      />
    </template>

    <template #footer="{ close }">
      <div class="grid gap-px">
        <button
          v-if="hasEffortMenu"
          ref="effortTriggerRef"
          type="button"
          data-slot="model-effort-submenu-trigger"
          :aria-expanded="activeSubmenu === 'effort'"
          aria-haspopup="menu"
          :title="t('chat.input.effortTip')"
          class="w-full px-2.5 py-2 rounded-[var(--gs-inner-radius,8px)] text-xs flex items-center gap-2 border-0 bg-transparent text-left cursor-pointer outline-none transition-colors select-none"
          :class="activeSubmenu === 'effort'
            ? 'bg-lx-primary/8 text-lx-primary'
            : 'text-lx-secondary hover:bg-lx-primary/6 hover:text-lx-primary focus-visible:bg-lx-primary/8 focus-visible:text-lx-primary'"
          @pointerdown.stop="onSubmenuPointerDown('effort')"
          @focus="openSubmenu('effort')"
          @focusout="onSubmenuFocusOut"
          @click.stop="onSubmenuTriggerClick('effort')"
          @keydown.esc.stop="closeSubmenuNow"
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

        <button
          v-if="hasContextWindowMenu"
          ref="contextTriggerRef"
          type="button"
          data-slot="model-context-submenu-trigger"
          :aria-expanded="activeSubmenu === 'context'"
          aria-haspopup="menu"
          :title="CONTEXT_TRIGGER_TITLE"
          class="w-full px-2.5 py-2 rounded-[var(--gs-inner-radius,8px)] text-xs flex items-center gap-2 border-0 bg-transparent text-left cursor-pointer outline-none transition-colors select-none"
          :class="activeSubmenu === 'context'
            ? 'bg-lx-primary/8 text-lx-primary'
            : 'text-lx-secondary hover:bg-lx-primary/6 hover:text-lx-primary focus-visible:bg-lx-primary/8 focus-visible:text-lx-primary'"
          @pointerdown.stop="onSubmenuPointerDown('context')"
          @focus="openSubmenu('context')"
          @focusout="onSubmenuFocusOut"
          @click.stop="onSubmenuTriggerClick('context')"
          @keydown.esc.stop="closeSubmenuNow"
        >
          <svg class="w-[13px] h-[13px] shrink-0 opacity-80" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <rect x="3" y="4" width="18" height="16" rx="2" />
            <path stroke-linecap="round" d="M3 9h18" />
          </svg>
          <span class="flex-1 min-w-0 truncate">{{ t('chat.input.contextWindow') }}</span>
          <span class="shrink-0 text-[11px] font-medium tabular-nums text-lx-muted">
            {{ props.contextWindowPending ? t('chat.input.syncing') : currentContextWindowLabel }}
          </span>
          <svg class="w-3 h-3 shrink-0 opacity-60" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="m9 6 6 6-6 6" />
          </svg>
        </button>
      </div>

      <Teleport to="body">
        <div
          v-if="activeSubmenu"
          ref="submenuRef"
          data-lx-select-submenu
          :data-slot="activeSubmenu === 'effort' ? 'model-effort-submenu' : 'model-context-submenu'"
          data-popover-scope="field"
          role="menu"
          tabindex="-1"
          :aria-label="activeSubmenu === 'effort' ? t('chat.input.reasoningEffort') : t('chat.input.contextWindow')"
          :style="submenuStyle"
          class="fixed z-[1010] p-1 rounded-[12px] border lx-material-popover shadow-none grid gap-px outline-none select-none [animation:prompt-bar-pop_150ms_cubic-bezier(0.23,1,0.32,1)_both] motion-reduce:[animation:none]"
          :class="props.isDark ? 'dark border-lx-border-subtle text-lx-secondary' : 'light border-lx-border text-lx-primary-soft'"
          @pointerdown.stop
          @focusout="onSubmenuFocusOut"
          @keydown.esc.stop="onSubmenuEscape"
        >
          <template v-if="activeSubmenu === 'effort'">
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
            <div class="my-1 border-t border-lx-border-faint" role="separator" />
            <button
              type="button"
              role="menuitemradio"
              data-testid="effort-custom-option"
              :aria-checked="isCurrentEffortCustom"
              class="w-full px-2.5 py-1.5 rounded-[8px] border-0 bg-transparent text-xs flex items-center gap-2 text-left cursor-pointer outline-none transition-colors"
              :class="isCurrentEffortCustom || customEffortOpen
                ? 'bg-lx-primary/8 text-lx-primary font-medium'
                : 'text-lx-secondary hover:bg-lx-primary/6 hover:text-lx-primary focus-visible:bg-lx-primary/8 focus-visible:text-lx-primary'"
              @click.stop="openCustomEffortEditor"
            >
              <span class="flex-1 min-w-0 truncate">
                {{ t('reasoning.customOption') }}
                <span v-if="isCurrentEffortCustom && props.effort" class="ml-1 text-[11px] font-normal text-lx-muted">
                  {{ props.effort }}
                </span>
              </span>
              <HugeiconsIcon
                v-if="isCurrentEffortCustom"
                :icon="(Tick02Icon as IconArray)"
                :size="13"
                :stroke-width="2.5"
                class="shrink-0 text-lx-accent"
                aria-hidden="true"
              />
            </button>
            <div v-if="customEffortOpen" class="px-1.5 pt-1 pb-1 space-y-1">
              <div class="flex items-center gap-1.5 h-7 px-2.5 rounded-lg bg-lx-field-bg">
                <LxInput
                  ref="customEffortInputRef"
                  v-model="customEffortDraft"
                  variant="plain"
                  size="sm"
                  :maxlength="REASONING_EFFORT_MAX_LENGTH"
                  :placeholder="t('reasoning.customPlaceholder')"
                  data-testid="effort-custom-input"
                  class="flex-1 min-w-0 py-0 text-lx-primary placeholder:text-lx-field-placeholder"
                  @update:model-value="customEffortError = ''"
                  @keydown.enter.prevent="submitCustomEffort(close)"
                />
                <button
                  type="button"
                  data-testid="effort-custom-submit"
                  class="shrink-0 p-0 border-0 bg-transparent text-[11px] font-medium text-lx-muted hover:text-lx-primary cursor-pointer transition-colors"
                  @click.stop="submitCustomEffort(close)"
                >{{ t('reasoning.customConfirm') }}</button>
              </div>
              <p v-if="customEffortError" class="text-[11px] leading-snug text-lx-danger">{{ customEffortError }}</p>
            </div>
          </template>

          <template v-else-if="activeSubmenu === 'context'">
            <div class="px-2.5 py-1 flex items-center justify-between text-[11px] text-lx-faint">
              <span>{{ t('chat.input.contextWindow') }}</span>
            </div>
            <button
              v-for="option in props.contextWindowOptions"
              :key="option.value"
              type="button"
              role="menuitemradio"
              :aria-checked="option.value === selectedContextWindow"
              class="w-full px-2.5 py-1.5 rounded-[8px] border-0 bg-transparent text-xs flex items-center gap-2 text-left cursor-pointer outline-none transition-colors"
              :class="option.value === selectedContextWindow
                ? 'bg-lx-primary/8 text-lx-primary font-medium'
                : 'text-lx-secondary hover:bg-lx-primary/6 hover:text-lx-primary focus-visible:bg-lx-primary/8 focus-visible:text-lx-primary'"
              @click="selectContextWindow(option.value, close)"
            >
              <span class="flex-1 min-w-0 truncate tabular-nums">{{ option.label }}</span>
              <HugeiconsIcon
                v-if="option.value === selectedContextWindow"
                :icon="(Tick02Icon as IconArray)"
                :size="13"
                :stroke-width="2.5"
                class="shrink-0 text-lx-accent"
                aria-hidden="true"
              />
            </button>
          </template>
        </div>
      </Teleport>
    </template>
  </DropUpSelect>
</template>
