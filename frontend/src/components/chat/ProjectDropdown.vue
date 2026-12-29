<script setup lang="ts">
/**
 * 顶栏项目切换下拉：触发区是顶栏左侧的项目名，菜单里是工作区列表 / 新建项目 / 无项目。
 *
 * <p>触发区不带底色（就是标题那行文字），下拉箭头由宿主按会话草稿状态决定要不要渲染本组件；
 * 项目名文案也由宿主传入（宿主已有一份「项目名」解析口径，组件内不再自算第二份）。</p>
 */
import {onBeforeUnmount, onMounted, ref} from 'vue';
import type {WorkspaceVO} from '../../types/chat';
import {t} from '../../i18n';

defineProps<{
  /** 触发区展示的项目名（无项目时由宿主给「无项目」占位文案） */
  label: string;
  workspaces: WorkspaceVO[];
  selectedWorkspaceId?: string | number | null;
  isDark: boolean;
}>();

const emit = defineEmits<{
  (e: 'selectWorkspace', workspace: WorkspaceVO | null): void;
  (e: 'newProject'): void;
}>();

const isOpen = ref(false);
const dropdownRef = ref<HTMLElement | null>(null);

const toggleDropdown = () => {
  isOpen.value = !isOpen.value;
};

const handleSelectWorkspace = (ws: WorkspaceVO) => {
  emit('selectWorkspace', ws);
  isOpen.value = false;
};

const handleSelectNoProject = () => {
  emit('selectWorkspace', null);
  isOpen.value = false;
};

const handleNewProject = () => {
  isOpen.value = false;
  emit('newProject');
};

const handleClickOutside = (event: MouseEvent) => {
  if (dropdownRef.value && !dropdownRef.value.contains(event.target as Node)) {
    isOpen.value = false;
  }
};

const handleKeydown = (event: KeyboardEvent) => {
  if (event.key === 'Escape') {
    isOpen.value = false;
  }
};

onMounted(() => {
  document.addEventListener('mousedown', handleClickOutside);
  document.addEventListener('keydown', handleKeydown);
});

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', handleClickOutside);
  document.removeEventListener('keydown', handleKeydown);
});
</script>

<template>
  <div ref="dropdownRef" class="relative flex min-w-0 items-center text-left select-none">
    <!-- 触发器：顶栏项目名 + 下拉箭头，不铺底色 -->
    <button
      type="button"
      data-testid="chat-project-name"
      data-slot="project-selector-trigger"
      class="flex min-w-0 cursor-pointer items-center gap-0.5 text-sm font-medium outline-none transition-colors"
      :class="isOpen ? 'text-lx-accent' : 'text-lx-primary hover:text-lx-accent'"
      :title="t('chat.project.selectTip')"
      @click="toggleDropdown"
    >
      <span class="max-w-[180px] truncate">{{ label }}</span>
      <!-- 箭头比文字行盒中心略高一像素，下移一像素才能和字面视觉居中 -->
      <svg
        :class="['h-3.5 w-3.5 shrink-0 translate-y-px transition-transform duration-200', isOpen ? 'rotate-180' : '']"
        fill="none"
        stroke="currentColor"
        viewBox="0 0 24 24"
        aria-hidden="true"
      >
        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 9l-7 7-7-7" />
      </svg>
    </button>

    <!-- 菜单卡片 -->
    <div
      v-if="isOpen"
      data-slot="project-selector-menu"
      :class="[
        'absolute left-0 top-full mt-1.5 w-60 rounded-xl border p-1.5 z-50 transition-all animate-in fade-in zoom-in-95 duration-150 lx-material-popover',
        isDark
          ? 'border-lx-border-subtle text-lx-primary-soft'
          : 'border-lx-border text-lx-primary-soft'
      ]"
    >
      <!-- 1. 已有工作区列表 -->
      <div class="max-h-52 overflow-y-auto scrollbar-thin space-y-0.5 px-0.5">
        <div
          v-for="ws in workspaces"
          :key="ws.id"
          @click="handleSelectWorkspace(ws)"
          :class="[
            'group relative flex items-center justify-between px-2.5 py-1.5 rounded-xl cursor-pointer text-xs transition-colors',
            String(selectedWorkspaceId) === String(ws.id)
              ? (isDark ? 'bg-lx-info/15 text-lx-info font-medium border border-lx-info/30' : 'bg-lx-surface-sunken text-lx-primary font-medium')
              : (isDark ? 'hover:bg-lx-surface-hover text-lx-tertiary hover:text-lx-primary' : 'hover:bg-lx-surface-sunken/70 text-lx-secondary hover:text-lx-primary')
          ]"
        >
          <!-- 左：文件夹图标 + 名称 -->
          <div class="flex items-center gap-2 truncate min-w-0 pr-2">
            <svg class="w-4 h-4 text-lx-muted group-hover:text-lx-info-hover shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
            </svg>
            <span class="truncate">{{ ws.name || ws.workDir }}</span>
          </div>

          <!-- 右：选中勾 -->
          <div class="flex items-center gap-1.5 shrink-0">
            <svg
              v-if="String(selectedWorkspaceId) === String(ws.id)"
              class="w-3.5 h-3.5 text-lx-info"
              fill="none"
              stroke="currentColor"
              viewBox="0 0 24 24"
            >
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.5" d="M5 13l4 4L19 7" />
            </svg>
          </div>
        </div>
      </div>

      <!-- 分隔线 1 -->
      <div :class="['h-px my-1 mx-1', isDark ? 'bg-lx-surface-hover' : 'bg-lx-surface-sunken']"></div>

      <!-- 2. 新建项目 -->
      <div class="space-y-0.5 px-0.5">
        <div
          @click="handleNewProject"
          :class="[
            'flex items-center gap-2 px-2.5 py-1.5 rounded-xl cursor-pointer text-xs transition-colors',
            isDark ? 'hover:bg-lx-surface-hover text-lx-tertiary hover:text-lx-primary' : 'hover:bg-lx-surface-sunken/70 text-lx-secondary hover:text-lx-primary'
          ]"
        >
          <svg class="w-4 h-4 text-lx-muted shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M9 13h6m-3-3v6m-9 1V7a2 2 0 012-2h6l2 2h6a2 2 0 012 2v8a2 2 0 01-2 2H5a2 2 0 01-2-2z" />
          </svg>
          <span>{{ t('chat.project.newProject') }}</span>
        </div>
      </div>

      <!-- 分隔线 2 -->
      <div :class="['h-px my-1 mx-1', isDark ? 'bg-lx-surface-hover' : 'bg-lx-surface-sunken']"></div>

      <!-- 3. 无项目 -->
      <div class="px-0.5">
        <div
          @click="handleSelectNoProject"
          :class="[
            'flex items-center gap-2 px-2.5 py-1.5 rounded-xl cursor-pointer text-xs transition-colors',
            !selectedWorkspaceId
              ? (isDark ? 'bg-lx-info/15 text-lx-info font-medium border border-lx-info/30' : 'bg-lx-surface-sunken text-lx-primary font-medium')
              : (isDark ? 'hover:bg-lx-surface-hover text-lx-tertiary hover:text-lx-primary' : 'hover:bg-lx-surface-sunken/70 text-lx-secondary hover:text-lx-primary')
          ]"
        >
          <svg class="w-4 h-4 text-lx-muted shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M18.364 18.364A9 9 0 005.636 5.636m12.728 12.728A9 9 0 015.636 5.636m12.728 12.728L5.636 5.636" />
          </svg>
          <span>{{ t('chat.project.noProject') }}</span>
        </div>
      </div>
    </div>
  </div>
</template>
