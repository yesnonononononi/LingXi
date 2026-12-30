<script setup lang="ts">
import type {SubSessionVO} from '../../types/chat';
import {t} from '../../i18n';
import SessionStateIndicator from './SessionStateIndicator.vue';

defineProps<{ sessions?: SubSessionVO[]; activeId?: string | null }>();
const emit = defineEmits<{ select: [id: string] }>();
</script>

<template>
  <div v-if="sessions?.length" class="ml-[15px]" data-testid="sidebar-sub-sessions">
    <div v-for="sub in sessions" :key="sub.id" class="sub-session-branch relative pl-4">
      <button type="button" :data-active="String(sub.id) === activeId ? '' : undefined"
        :aria-current="String(sub.id) === activeId ? 'true' : undefined"
        class="flex h-[34px] w-full min-w-0 items-center gap-2 rounded-md px-2 text-left text-[13px] leading-[1.2] text-lx-tertiary cursor-pointer transition-colors hover:bg-lx-surface-hover hover:text-lx-primary data-[active]:bg-lx-accent-soft data-[active]:text-lx-accent data-[active]:font-medium"
        @click="emit('select', String(sub.id))">
        <svg class="h-[15px] w-[15px] shrink-0 opacity-70" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" d="M8 10h.01M12 10h.01M16 10h.01M9 16H5a2 2 0 01-2-2V6a2 2 0 012-2h14a2 2 0 012 2v8a2 2 0 01-2 2h-5l-5 5v-5z" />
        </svg>
        <span class="min-w-0 flex-1 truncate" :title="sub.name || t('chat.subSessions.fallbackName')">{{ sub.name || (sub.agentId ? `Agent #${sub.agentId}` : t('chat.subSessions.fallbackName')) }}</span>
        <SessionStateIndicator :session="sub" :active="String(sub.id) === activeId" />
      </button>
    </div>
  </div>
</template>

<style scoped>
/*
  分支线：竖段对齐根会话折叠箭头中心（ml-[15px]），横段留 4px 间隙指到子会话胶囊左缘（pl-4 = 16px，横段 12px）。
  子项对称 py-px 让相邻胶囊保持 2px 间距且不打断竖线，50% 仍严格落在行中心。
*/
.sub-session-branch::before { content: ''; position: absolute; left: 0; top: 0; bottom: 0; border-left: 1.2px solid var(--lx-border-subtle); }
.sub-session-branch:last-child::before { bottom: 50%; }
.sub-session-branch::after { content: ''; position: absolute; left: 0; top: 0; width: 12px; height: 50%; border-left: 1.2px solid var(--lx-border-subtle); border-bottom: 1.2px solid var(--lx-border-subtle); border-bottom-left-radius: 8px; }
</style>
