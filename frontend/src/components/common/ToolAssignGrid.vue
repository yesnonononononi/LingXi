<script setup lang="ts">
import {computed} from 'vue';
import type {ToolVO} from '../../types/chat';
import {resolveToolFullName} from '../../utils/toolDisplayNames';
import {
  isGroupFullySelected,
  resolveToolGroups,
  toggleGroupSelection,
  type ToolGroup,
} from '../../utils/toolGroups';
import {useI18n} from '../../i18n';

/**
 * 工具分配面板：按后端下发的类别判别码分段渲染，勾选结果以工具机器名数组回传。
 *
 * <p>分组与组序的唯一真源是后端 `ToolCatalog#categoryOf`（经 `ToolVO.category` 下发），
 * 这里只做归组与文案；智能体设置页与团队弹窗共用这一个实现，避免两份平铺列表各自漂移。</p>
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

const emit = defineEmits<{(e: 'update:modelValue', value: string[]): void}>();

const { t } = useI18n();

const groups = computed<ToolGroup[]>(() => resolveToolGroups(props.tools));

/** 组内已选数量：组标题右侧的 x/y 用它，不参与勾选判断。 */
const groupSelectedCount = (group: ToolGroup): number =>
  group.tools.filter(tool => props.modelValue.includes(tool.name)).length;

const toggleTool = (toolName: string): void => {
  const next = props.modelValue.includes(toolName)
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
  <div
    class="rounded-xl border border-lx-border bg-lx-surface-elevated"
    :class="compact ? 'p-1.5' : 'p-2'"
  >
    <section v-for="group in groups" :key="group.code" class="mb-2 last:mb-0">
      <header class="flex items-center justify-between gap-2 px-1 pb-1">
        <div class="flex items-center gap-1.5 min-w-0">
          <span class="font-medium truncate" :class="isDark ? 'text-lx-tertiary text-glow-subtle' : 'text-lx-tertiary'">
            {{ group.label }}
          </span>
          <span class="text-lx-fs-2xs shrink-0 text-lx-faint">
            {{ t('toolCategory.groupCount', { selected: groupSelectedCount(group), total: group.tools.length }) }}
          </span>
        </div>
        <button
          type="button"
          class="shrink-0 cursor-pointer text-lx-fs-2xs"
          :class="isDark ? 'text-lx-info hover:text-lx-info-hover' : 'text-lx-accent hover:text-lx-accent-hover'"
          @click="toggleGroup(group)"
        >
          {{ isGroupFullySelected(group, modelValue) ? t('toolCategory.clearGroup') : t('toolCategory.selectGroup') }}
        </button>
      </header>

      <div class="grid grid-cols-1 sm:grid-cols-2" :class="compact ? 'gap-1.5' : 'gap-2'">
        <div
          v-for="tool in group.tools"
          :key="tool.name"
          class="rounded-lg border transition-all cursor-pointer flex flex-col justify-between text-left"
          :class="[
            compact ? 'p-1.5' : 'p-2.5',
            modelValue.includes(tool.name)
              ? (isDark ? 'bg-lx-accent-soft border-lx-border-strong text-lx-primary text-glow-subtle' : 'bg-lx-accent-soft border-lx-accent-soft text-lx-accent')
              : (isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-tertiary hover:border-lx-border-subtle' : 'bg-lx-canvas-subtle/80 border-lx-border-subtle text-lx-secondary hover:border-lx-border-strong')
          ]"
          @click="toggleTool(tool.name)"
        >
          <div class="flex items-center justify-between gap-1">
            <div class="flex items-center min-w-0" :class="compact ? 'gap-1.5' : 'gap-2'">
              <input
                type="checkbox"
                :checked="modelValue.includes(tool.name)"
                class="rounded text-lx-accent focus:ring-lx-accent pointer-events-none"
                :class="compact ? 'h-3 w-3' : 'h-3.5 w-3.5'"
              />
              <span class="font-medium truncate" :class="compact ? 'text-lx-fs-sm' : ''">{{ resolveToolFullName(tool.name) }}</span>
            </div>
            <span
              class="text-lx-fs-2xs px-1.5 py-0.5 rounded font-normal shrink-0"
              :class="tool.readOnly ? (isDark ? 'bg-lx-success/20 text-lx-success' : 'bg-lx-success-soft text-lx-success') : (isDark ? 'bg-lx-warning/20 text-lx-warning' : 'bg-lx-warning-soft text-lx-warning')"
            >
              {{ tool.readOnly ? t('toolCategory.readOnly') : t('toolCategory.readWrite') }}
            </span>
          </div>
          <div
            v-if="tool.description"
            class="truncate"
            :class="compact ? 'text-lx-fs-xs mt-0.5 text-lx-faint' : 'text-lx-fs-sm mt-1 text-lx-muted'"
            :title="tool.description"
          >
            {{ tool.description }}
          </div>
        </div>
      </div>
    </section>
  </div>
</template>
