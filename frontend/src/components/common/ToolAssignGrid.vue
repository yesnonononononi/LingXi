<script setup lang="ts">
import { computed, ref } from 'vue';
import type { ToolVO } from '../../types/chat';
import { resolveToolFullName } from '../../utils/toolDisplayNames';
import { isGroupFullySelected, resolveToolGroups, toggleGroupSelection, type ToolGroup } from '../../utils/toolGroups';
import { useI18n } from '../../i18n';
import LxCheckbox from './LxCheckbox.vue';

/**
 * 工具分配面板：按后端下发的类别判别码分段渲染，勾选结果以工具机器名数组回传。
 *
 * <p>分组与组序的唯一真源是后端 `ToolCatalog#categoryOf`（经 `ToolVO.category` 下发），
 * 这里只做归组与文案；智能体设置页与团队弹窗共用这一个实现，避免两份平铺列表各自漂移。</p>
 *
 * <p>每组渲染为一条可折叠的下拉条，默认全部收起：工具总数多时列表不再一屏铺满，
 * 组标题始终显示已选计数，未展开也能看出哪些类别配了工具。</p>
 */
const props = defineProps<{
  /** 已勾选的工具机器名 */
  modelValue: string[];
  /** 后端下发的可选工具（已按类别序排好） */
  tools: readonly ToolVO[];
  isDark?: boolean;
  /** 紧凑档：团队弹窗这类窄容器用 */
  compact?: boolean;
}>();

const emit = defineEmits<{ (e: 'update:modelValue', value: string[]): void }>();

const { t } = useI18n();

const groups = computed<ToolGroup[]>(() => resolveToolGroups(props.tools));
const selectedSet = computed(() => new Set(props.modelValue));

/** 已展开的组判别码：默认空数组即全部收起，切换智能体重新挂载时自然复位。 */
const openCodes = ref<string[]>([]);

const isOpen = (code: string): boolean => openCodes.value.includes(code);

const toggleOpen = (code: string): void => {
  openCodes.value = isOpen(code)
    ? openCodes.value.filter(item => item !== code)
    : [...openCodes.value, code];
};

/** 组内已选数量：组标题右侧的 x/y 用它，不参与勾选判断。 */
const groupSelectedCount = (group: ToolGroup): number => {
  const set = selectedSet.value;
  let count = 0;
  for (const tool of group.tools) {
    if (set.has(tool.name)) count++;
  }
  return count;
};

const toggleTool = (toolName: string): void => {
  const next = selectedSet.value.has(toolName)
    ? props.modelValue.filter(name => name !== toolName)
    : [...props.modelValue, toolName];
  emit('update:modelValue', next);
};

const toggleGroup = (group: ToolGroup): void => {
  emit('update:modelValue', toggleGroupSelection(group, props.modelValue));
};
</script>

<template>
  <!-- 高度随内容自由伸展：外层表单/弹窗本来就有自己的滚动区，这里再套一层限高会变成滚动里套滚动 -->
  <div :class="compact ? 'space-y-1' : 'space-y-1.5'">
    <section
      v-for="group in groups"
      :key="group.code"
      class="rounded-xl border border-lx-border bg-lx-surface-elevated"
    >
      <!-- 组标题即下拉条：整行点击折叠展开；组级全选按钮自带 stop，不会顺带收起面板 -->
      <div
        class="flex items-center justify-between gap-2 cursor-pointer select-none"
        :class="compact ? 'px-2 py-1.5' : 'px-2.5 py-2'"
        role="button"
        tabindex="0"
        :aria-expanded="isOpen(group.code)"
        @click="toggleOpen(group.code)"
        @keydown.enter.prevent="toggleOpen(group.code)"
        @keydown.space.prevent="toggleOpen(group.code)"
      >
        <div class="flex items-center gap-1.5 min-w-0">
          <svg
            class="w-2.5 h-2.5 shrink-0 transition-transform duration-200 text-lx-faint"
            :class="isOpen(group.code) ? 'rotate-180' : 'rotate-90'"
            viewBox="0 0 1024 1024"
            fill="currentColor"
            aria-hidden="true"
          >
            <path d="M838.116 732.779 877.7 693.195 511.979 327.549 146.3 693.195 185.883 732.779 512.003 406.652Z" />
          </svg>
          <span class="font-medium truncate" :class="isDark ? 'text-lx-primary' : 'text-lx-tertiary'">
            {{ group.label }}
          </span>
          <span class="text-lx-fs-2xs shrink-0 text-lx-faint tabular-nums">
            {{ t('toolCategory.groupCount', { selected: groupSelectedCount(group), total: group.tools.length }) }}
          </span>
        </div>
        <button
          type="button"
          class="shrink-0 cursor-pointer text-lx-fs-2xs"
          :class="isDark ? 'text-lx-info hover:text-lx-info-hover' : 'text-lx-accent hover:text-lx-accent-hover'"
          @click.stop="toggleGroup(group)"
        >
          {{ isGroupFullySelected(group, modelValue) ? t('toolCategory.clearGroup') : t('toolCategory.selectGroup') }}
        </button>
      </div>

      <!-- 用 CSS Grid 0fr/1fr 做折叠过渡：避免点击瞬间 v-if 同步挂载 DOM + scrollHeight 强制回流 + clip-path 逐帧重绘导致掉帧 -->
      <div
        class="tool-group-collapse"
        :class="{ 'is-open': isOpen(group.code) }"
        :aria-hidden="!isOpen(group.code)"
        :inert="!isOpen(group.code)"
      >
        <div class="tool-group-collapse__inner">
          <div :class="compact ? 'px-1.5 pb-1.5' : 'px-2 pb-2'">
            <div class="grid grid-cols-1 sm:grid-cols-2" :class="compact ? 'gap-1.5' : 'gap-2'">
              <div
                v-for="tool in group.tools"
                :key="tool.name"
                class="rounded-xl border transition-colors cursor-pointer flex flex-col justify-between text-left"
                :class="[
                  compact ? 'px-2 py-1.5' : 'px-3 py-2.5',
                  selectedSet.has(tool.name)
                    ? 'bg-lx-surface border-lx-border text-lx-primary dark:bg-lx-surface-selected'
                    : 'bg-lx-surface border-lx-border-subtle text-lx-tertiary hover:bg-lx-surface-hover hover:border-lx-border hover:text-lx-secondary'
                ]"
                @click="toggleTool(tool.name)"
              >
                <div class="flex items-center justify-between gap-2">
                  <div class="flex items-center min-w-0" :class="compact ? 'gap-1.5' : 'gap-2'">
                    <LxCheckbox
                      :model-value="selectedSet.has(tool.name)"
                      class="pointer-events-none"
                    />
                    <span
                      class="truncate transition-colors"
                      :class="[
                        compact ? 'text-lx-fs-sm' : '',
                        selectedSet.has(tool.name) ? 'font-medium text-lx-primary' : 'font-normal'
                      ]"
                    >{{ resolveToolFullName(tool.name) }}</span>
                  </div>
                  <span
                    class="text-lx-fs-2xs px-1.5 py-0.5 rounded font-normal shrink-0 transition-opacity"
                    :class="[
                      tool.readOnly ? 'bg-lx-success-soft text-lx-success' : 'bg-lx-warning-soft text-lx-warning',
                      selectedSet.has(tool.name) ? 'opacity-100' : 'opacity-65'
                    ]"
                  >
                    {{ tool.readOnly ? t('toolCategory.readOnly') : t('toolCategory.readWrite') }}
                  </span>
                </div>
                <div
                  v-if="tool.description"
                  class="truncate"
                  :class="[
                    compact ? 'text-lx-fs-xs mt-0.5' : 'text-lx-fs-sm mt-1',
                    selectedSet.has(tool.name) ? 'text-lx-muted' : 'text-lx-faint'
                  ]"
                  :title="tool.description"
                >
                  {{ tool.description }}
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.tool-group-collapse {
  display: grid;
  grid-template-rows: 0fr;
  opacity: 0;
  transition: grid-template-rows 200ms cubic-bezier(0.22, 1, 0.36, 1),
              opacity 160ms ease;
  will-change: grid-template-rows;
}

.tool-group-collapse.is-open {
  grid-template-rows: 1fr;
  opacity: 1;
}

.tool-group-collapse__inner {
  min-height: 0;
  overflow: hidden;
}
</style>
