<script setup lang="ts">
import {computed, nextTick, onBeforeUnmount, onMounted, ref} from 'vue';
import ProviderIcon from '../../components/model/ProviderIcon.vue';
import {t} from '../../i18n';
import type {ModelConfig} from '../../types/chat';
import type {ChatInputModelSelectorSlotProps} from '../../types/chatInputSlots';

/**
 * 全息指挥台 · 模型矩阵切换器（输入框扩展包 `modelSelector` 槽位）：
 * 严格遵循两态互斥契约：`drivenModel` 非空时展示锁定态并跳转预设；为空时提供分组可搜索上拉面板。
 */
const props = defineProps<ChatInputModelSelectorSlotProps>();

const isOpen = ref(false);
const searchQuery = ref('');
const activeIndex = ref(0);
const containerRef = ref<HTMLElement | null>(null);
const searchInputRef = ref<HTMLInputElement | null>(null);

interface ModelItem {
  readonly id: string | number;
  readonly label: string;
  readonly group: string;
  readonly groupIcon?: string;
}

interface ModelGroup {
  readonly name: string;
  readonly icon?: string;
  readonly items: readonly ModelItem[];
}

function resolveModelLabel(model: ModelConfig): string {
  return model.name || model.modelName || t('session.modelFallback', {id: model.id});
}

const allItems = computed<ModelItem[]>(() => {
  const ungrouped = t('chat.input.ungroupedProvider');
  return props.models.map(m => ({
    id: m.id,
    label: resolveModelLabel(m),
    group: m.providerName || ungrouped,
    groupIcon: m.providerIcon ?? undefined,
  }));
});

const selectedItem = computed<ModelItem | undefined>(() =>
  allItems.value.find(item => String(item.id) === String(props.selectedModelId ?? '')),
);

const filteredItems = computed<ModelItem[]>(() => {
  const q = searchQuery.value.trim().toLowerCase();
  if (!q) return allItems.value;
  return allItems.value.filter(
    item => item.label.toLowerCase().includes(q) || item.group.toLowerCase().includes(q),
  );
});

const groupedModels = computed<ModelGroup[]>(() => {
  const map = new Map<string, ModelGroup>();
  for (const item of filteredItems.value) {
    const existing = map.get(item.group);
    if (existing) {
      map.set(item.group, {
        ...existing,
        items: [...existing.items, item],
      });
    } else {
      map.set(item.group, {
        name: item.group,
        icon: item.groupIcon,
        items: [item],
      });
    }
  }
  return Array.from(map.values());
});

async function openMenu() {
  isOpen.value = true;
  searchQuery.value = '';
  const currentIdx = allItems.value.findIndex(item => String(item.id) === String(props.selectedModelId ?? ''));
  activeIndex.value = currentIdx >= 0 ? currentIdx : 0;
  await nextTick();
  searchInputRef.value?.focus();
}

function closeMenu() {
  isOpen.value = false;
  searchQuery.value = '';
}

function toggleMenu() {
  if (isOpen.value) {
    closeMenu();
  } else {
    void openMenu();
  }
}

function selectModel(id: string | number) {
  props.onUpdateModel(id);
  closeMenu();
}

function openEditor() {
  closeMenu();
  props.onOpenModelEditor();
}

function handleKeydown(event: KeyboardEvent) {
  const list = filteredItems.value;
  if (event.key === 'Escape') {
    event.preventDefault();
    closeMenu();
    return;
  }
  if (list.length === 0) return;
  if (event.key === 'ArrowDown') {
    event.preventDefault();
    activeIndex.value = (activeIndex.value + 1) % list.length;
  } else if (event.key === 'ArrowUp') {
    event.preventDefault();
    activeIndex.value = (activeIndex.value - 1 + list.length) % list.length;
  } else if (event.key === 'Enter') {
    event.preventDefault();
    const target = list[activeIndex.value];
    if (target) selectModel(target.id);
  }
}

function handleDocumentMouseDown(event: MouseEvent) {
  if (!isOpen.value) return;
  const target = event.target as Node | null;
  if (containerRef.value && target && !containerRef.value.contains(target)) {
    closeMenu();
  }
}

function resolveFlatIndex(id: string | number): number {
  return filteredItems.value.findIndex(item => String(item.id) === String(id));
}

onMounted(() => {
  document.addEventListener('mousedown', handleDocumentMouseDown);
});

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', handleDocumentMouseDown);
});
</script>

<template>
  <!-- 态一：Agent/团队驱动锁定态 -->
  <button
    v-if="props.drivenModel"
    data-slot="model-selector"
    type="button"
    class="lx-orbital-model-chip inline-flex h-7 max-w-[230px] flex-none cursor-pointer items-center gap-1.5 rounded-lg border px-2.5 text-lx-fs-md font-medium whitespace-nowrap transition-all duration-200"
    :class="props.drivenModel.missing ? 'lx-orbital-model-chip--warn' : 'lx-orbital-model-chip--locked'"
    :title="props.drivenModel.tip"
    :aria-label="props.drivenModel.tip"
    @mousedown.prevent
    @click="props.onOpenSettingsTab('agents')"
  >
    <svg class="w-3 h-3 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
      <rect x="5" y="11" width="14" height="9" rx="2" />
      <path stroke-linecap="round" d="M8 11V8a4 4 0 018 0v3" />
    </svg>
    <span class="truncate font-mono text-[11px]">{{ props.drivenModel.text }}</span>
  </button>

  <!-- 态二：自由切换命令面板 -->
  <div v-else ref="containerRef" class="relative inline-flex">
    <button
      data-slot="model-selector"
      type="button"
      :aria-expanded="isOpen"
      aria-haspopup="listbox"
      class="lx-orbital-model-trigger inline-flex h-7 max-w-[240px] flex-none cursor-pointer items-center gap-1.5 rounded-lg border px-2.5 text-lx-fs-md font-medium whitespace-nowrap outline-none select-none"
      :class="isOpen ? 'lx-orbital-model-trigger--open' : ''"
      @mousedown.prevent
      @click="toggleMenu"
    >
      <span class="lx-orbital-led w-1.5 h-1.5 rounded-full shrink-0" aria-hidden="true" />
      <ProviderIcon
        v-if="selectedItem?.groupIcon"
        :icon="selectedItem.groupIcon"
        :name="selectedItem.group"
        :size="13"
      />
      <span class="truncate max-w-[175px] font-mono text-[11.5px] leading-[18px]">
        {{ selectedItem ? selectedItem.label : t('chat.input.selectModel') }}
      </span>
      <svg
        class="w-3 h-3 shrink-0 opacity-75 transition-transform duration-200"
        :class="isOpen ? 'rotate-180' : ''"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2.2"
        aria-hidden="true"
      >
        <path stroke-linecap="round" stroke-linejoin="round" d="M6 15l6-6 6 6" />
      </svg>
    </button>

    <div
      v-if="isOpen"
      role="listbox"
      class="lx-orbital-model-deck absolute bottom-full right-0 mb-2.5 w-72 rounded-xl border border-lx-border-strong bg-lx-surface-elevated shadow-2xl backdrop-blur-xl z-50 overflow-hidden"
      @keydown="handleKeydown"
    >
      <div class="flex items-center gap-2 px-3 py-2 border-b border-lx-border-subtle bg-lx-surface-sunken/70">
        <svg class="w-3.5 h-3.5 text-lx-accent shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
          <circle cx="11" cy="11" r="7" />
          <path stroke-linecap="round" d="m20 20-3.5-3.5" />
        </svg>
        <input
          ref="searchInputRef"
          v-model="searchQuery"
          type="text"
          :placeholder="t('chat.input.selectModel')"
          class="w-full bg-transparent border-0 outline-none text-xs text-lx-primary placeholder:text-lx-faint font-mono"
        />
      </div>

      <div class="max-h-60 overflow-y-auto scrollbar-thin p-1.5 space-y-2">
        <div v-if="groupedModels.length === 0" class="px-3 py-4 text-center text-xs text-lx-muted">
          --
        </div>

        <div v-for="group in groupedModels" :key="group.name" class="space-y-0.5">
          <div class="flex items-center gap-1.5 px-2 py-1 text-[10px] font-mono uppercase tracking-wider text-lx-muted select-none">
            <ProviderIcon v-if="group.icon" :icon="group.icon" :name="group.name" :size="12" />
            <span class="truncate">{{ group.name }}</span>
          </div>

          <button
            v-for="item in group.items"
            :key="item.id"
            type="button"
            role="option"
            :aria-selected="String(item.id) === String(props.selectedModelId ?? '')"
            class="lx-orbital-model-option w-full flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-lg text-left text-xs cursor-pointer border-0 bg-transparent transition-colors"
            :class="[
              String(item.id) === String(props.selectedModelId ?? '') ? 'lx-orbital-model-option--selected' : '',
              resolveFlatIndex(item.id) === activeIndex ? 'lx-orbital-model-option--active' : ''
            ]"
            @mouseenter="activeIndex = resolveFlatIndex(item.id)"
            @click="selectModel(item.id)"
          >
            <span class="truncate font-mono text-[11.5px]">{{ item.label }}</span>
            <span
              v-if="String(item.id) === String(props.selectedModelId ?? '')"
              class="w-1.5 h-1.5 rounded-full bg-lx-accent shrink-0 shadow-[0_0_8px_var(--lx-accent)]"
              aria-hidden="true"
            />
          </button>
        </div>
      </div>

      <div class="p-1.5 border-t border-lx-border-subtle bg-lx-surface-sunken/60">
        <button
          type="button"
          class="w-full flex items-center justify-center gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium text-lx-accent hover:bg-lx-accent-soft transition-colors cursor-pointer border-0 bg-transparent"
          @click="openEditor"
        >
          <span>{{ t('chat.input.addCustomModel') }}</span>
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.lx-orbital-model-chip--locked {
  border-color: var(--lx-border-default);
  background: color-mix(in srgb, var(--lx-surface-sunken) 80%, transparent);
  color: var(--lx-text-secondary);
}

.lx-orbital-model-chip--locked:hover {
  border-color: var(--lx-accent);
  color: var(--lx-text-primary);
}

.lx-orbital-model-chip--warn {
  border-color: color-mix(in srgb, var(--lx-warning) 55%, transparent);
  background: var(--lx-warning-soft);
  color: var(--lx-warning);
}

.lx-orbital-model-trigger {
  border-color: var(--lx-border-default);
  background: color-mix(in srgb, var(--lx-surface-sunken) 78%, transparent);
  color: var(--lx-text-secondary);
  transition: border-color 180ms ease, background-color 180ms ease, color 180ms ease, transform 240ms cubic-bezier(0.23, 1, 0.32, 1);
}

.lx-orbital-model-trigger:hover,
.lx-orbital-model-trigger--open {
  border-color: color-mix(in srgb, var(--lx-accent) 60%, var(--lx-border-strong));
  background: color-mix(in srgb, var(--lx-accent) 12%, var(--lx-surface-elevated));
  color: var(--lx-text-primary);
}

.lx-orbital-led {
  background: var(--lx-accent);
  box-shadow: 0 0 8px color-mix(in srgb, var(--lx-accent) 80%, transparent);
}

.lx-orbital-model-option {
  color: var(--lx-text-secondary);
}

.lx-orbital-model-option--active {
  background: color-mix(in srgb, var(--lx-accent) 12%, transparent);
  color: var(--lx-text-primary);
}

.lx-orbital-model-option--selected {
  color: var(--lx-accent);
  font-weight: 600;
}

@media (prefers-reduced-motion: no-preference) {
  .lx-orbital-model-deck {
    --lx-spring: linear(0, 0.016 0.5%, 0.226 2%, 1.08 8%, 1.02 18%, 0.995 40%, 1);
    animation: lx-orbital-deck-pop 280ms ease-out both;
    animation-timing-function: var(--lx-spring);
  }

  @supports not (animation-timing-function: linear(0, 1)) {
    .lx-orbital-model-deck {
      animation-timing-function: cubic-bezier(0.22, 1.28, 0.36, 1);
    }
  }
}

@keyframes lx-orbital-deck-pop {
  from {
    opacity: 0;
    transform: translateY(8px) scale(0.96);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}
</style>
