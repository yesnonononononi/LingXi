<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import type {WorkspaceVO} from '../../types/chat';
import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';

const props = defineProps<{
  workspaces: WorkspaceVO[];
  selectedWorkspaceId?: string | number | null;
  isDark?: boolean;
}>();

const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? themeIsDark.value);

const emit = defineEmits<{
  (e: 'selectWorkspace', workspace: WorkspaceVO | null): void;
  (e: 'newProject'): void;
  (e: 'quickStart'): void;
  (e: 'openChange', isOpen: boolean): void;
}>();

const isOpen = ref(false);
watch(isOpen, (val) => {
  emit('openChange', val);
});
const dropdownRef = ref<HTMLElement | null>(null);

const currentWorkspace = computed(() => {
  if (!props.selectedWorkspaceId) return null;
  return props.workspaces.find(w => String(w.id) === String(props.selectedWorkspaceId)) ?? null;
});

const currentWorkspaceName = computed(() => {
  return currentWorkspace.value?.name || (props.selectedWorkspaceId ? String(props.selectedWorkspaceId) : 'No Project');
});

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

const handleQuickStart = () => {
  isOpen.value = false;
  emit('quickStart');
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
  <div ref="dropdownRef" class="relative inline-block text-left select-none">
    <!-- Trigger Button -->
    <button
      type="button"
      data-slot="project-selector-trigger"
      @click="toggleDropdown"
      :class="[
        'inline-flex items-center gap-1.5 px-2.5 py-1 text-lx-fs-md font-medium rounded-lg transition-all cursor-pointer outline-none border shadow-2xs select-none',
        isOpen
          ? (isDark
              ? 'bg-lx-surface-elevated border-lx-border-strong text-lx-primary shadow-xs'
              : 'bg-lx-surface-sunken border-lx-border-strong text-lx-primary shadow-xs')
          : (isDark
              ? 'bg-lx-surface-elevated/80 border-lx-border-strong/60 text-lx-tertiary hover:bg-lx-surface-elevated hover:text-lx-primary hover:border-lx-border-strong'
              : 'bg-lx-surface-hover border-lx-border/90 text-lx-secondary hover:bg-lx-canvas-subtle hover:text-lx-primary hover:border-lx-border-strong')
      ]"
      :title="t('chat.project.selectTip')"
    >
      <!-- Folder Icon -->
      <svg
        v-if="currentWorkspace"
        class="w-3.5 h-3.5 text-lx-muted shrink-0"
        fill="none"
        stroke="currentColor"
        viewBox="0 0 24 24"
      >
        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
      </svg>
      <!-- No Project Slash Icon -->
      <svg
        v-else
        class="w-3.5 h-3.5 text-lx-muted shrink-0"
        fill="none"
        stroke="currentColor"
        viewBox="0 0 24 24"
      >
        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M18.364 18.364A9 9 0 005.636 5.636m12.728 12.728A9 9 0 015.636 5.636m12.728 12.728L5.636 5.636" />
      </svg>

      <!-- Label -->
      <span class="truncate max-w-[180px]">{{ currentWorkspaceName }}</span>

      <!-- Chevron Down -->
      <svg
        :class="['w-3.5 h-3.5 text-lx-muted transition-transform duration-200 shrink-0', isOpen ? 'rotate-180' : '']"
        fill="none"
        stroke="currentColor"
        viewBox="0 0 24 24"
      >
        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 9l-7 7-7-7" />
      </svg>
    </button>

    <!-- Dropdown Menu Card -->
    <div
      v-if="isOpen"
      data-slot="project-selector-menu"
      :class="[
        'absolute left-0 top-full mt-1.5 w-60 rounded-xl border shadow-2xl p-1.5 z-50 transition-all animate-in fade-in zoom-in-95 duration-150 backdrop-blur-2xl',
        isDark
          ? 'bg-lx-overlay-surface border-lx-border-subtle text-lx-primary-soft shadow-lx-3'
          : 'bg-lx-overlay-surface border-lx-border text-lx-primary-soft shadow-lx-2'
      ]"
    >
      <!-- 1. Existing Workspaces List -->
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
          <!-- Left: Folder Icon + Name -->
          <div class="flex items-center gap-2 truncate min-w-0 pr-2">
            <svg class="w-4 h-4 text-lx-muted group-hover:text-lx-info-hover shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
            </svg>
            <span class="truncate">{{ ws.name || ws.workDir }}</span>
          </div>

          <!-- Right: Selected checkmark -->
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

      <!-- Divider 1 -->
      <div :class="['h-px my-1 mx-1', isDark ? 'bg-lx-surface-hover' : 'bg-lx-surface-sunken']"></div>

      <!-- 2. Action Items: New Project & Quick Start -->
      <div class="space-y-0.5 px-0.5">
        <!-- New Project -->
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
          <span>New Project</span>
        </div>

        <!-- Quick Start -->
        <div
          @click="handleQuickStart"
          :class="[
            'flex items-center gap-2 px-2.5 py-1.5 rounded-xl cursor-pointer text-xs transition-colors',
            isDark ? 'hover:bg-lx-surface-hover text-lx-tertiary hover:text-lx-primary' : 'hover:bg-lx-surface-sunken/70 text-lx-secondary hover:text-lx-primary'
          ]"
        >
          <svg class="w-4 h-4 text-lx-muted shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M14 11l3 3m0 0l-3 3m3-3H9" />
          </svg>
          <span>Quick Start</span>
        </div>
      </div>

      <!-- Divider 2 -->
      <div :class="['h-px my-1 mx-1', isDark ? 'bg-lx-surface-hover' : 'bg-lx-surface-sunken']"></div>

      <!-- 3. No Project -->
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
          <span>No Project</span>
        </div>
      </div>
    </div>
  </div>
</template>
