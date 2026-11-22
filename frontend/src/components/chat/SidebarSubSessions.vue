<script setup lang="ts">
import type {SubSessionVO} from '../../types/chat';
import {t} from '../../i18n';
import SessionStateIndicator from './SessionStateIndicator.vue';

defineProps<{ sessions?: SubSessionVO[]; activeId?: string | null }>();
const emit = defineEmits<{ select: [id: string] }>();
</script>

<template>
  <div v-if="sessions?.length" class="ml-5" data-testid="sidebar-sub-sessions">
      <div v-for="sub in sessions" :key="sub.id" class="sub-session-branch relative pl-5">
      <button type="button" :data-active="String(sub.id) === activeId ? '' : undefined"
        :aria-current="String(sub.id) === activeId ? 'true' : undefined"
        class="flex w-full min-w-0 items-center gap-2 rounded-lg py-1.5 pl-0 pr-2 text-left text-xs text-lx-tertiary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary data-[active]:bg-lx-accent-soft data-[active]:text-lx-accent"
        @click="emit('select', String(sub.id))">
        <svg class="h-3.5 w-3.5 shrink-0 opacity-60" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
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
  分支线：竖段落在行左缘，横段必须正好指到气泡图标左缘（pl-5 = 20px，横段 14px 留 6px 间隙）。
  垂直方向取行高一半 —— 行高由 py-1.5 内容决定，写死 16px 会随行高变化错开中心。
*/
.sub-session-branch::before { content: ''; position: absolute; left: 0; top: 0; bottom: 0; border-left: 1.2px solid var(--lx-border-subtle); }
.sub-session-branch:last-child::before { bottom: 50%; }
.sub-session-branch::after { content: ''; position: absolute; left: 0; top: 0; width: 14px; height: 50%; border-left: 1.2px solid var(--lx-border-subtle); border-bottom: 1.2px solid var(--lx-border-subtle); border-bottom-left-radius: 8px; }
</style>
