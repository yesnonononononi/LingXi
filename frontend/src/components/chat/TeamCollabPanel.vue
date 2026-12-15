<script setup lang="ts">
import {computed, ref, useId} from 'vue';
import type {SubSessionItem} from './SubAgentSidePanel.vue';
import type {SubItemStatus} from '../../types/chat';
import {subItemStatusDotClass} from '../../utils/asyncDelegation';
import {t} from '../../i18n';
import AgentAvatar from '../common/AgentAvatar.vue';
import './taskProgress.css';

/**
 * 团队协作胶囊 + 成员浮层。
 *
 * <p>对齐 `BackgroundTaskPanel` / `ChecklistPanel` 的胶囊与向上浮层样式，点击成员后收起浮层
 * 并通知宿主在右侧轨迹面板打开对应子会话。</p>
 */
const props = withDefaults(defineProps<{
  members: SubSessionItem[];
  activeSubId?: string | number | null;
  expanded?: boolean;
  isDark?: boolean;
}>(), { activeSubId: null, expanded: undefined });

const emit = defineEmits<{
  'update:expanded': [value: boolean];
  selectMember: [id: string | number];
}>();

const panelId = useId();
const localExpanded = ref(false);
const expanded = computed({
  get: () => props.expanded ?? localExpanded.value,
  set: (value: boolean) => { localExpanded.value = value; emit('update:expanded', value); },
});

const runningCount = computed(() => props.members.filter(member => member.status === 'running').length);
const suspendedCount = computed(() => props.members.filter(member => member.status === 'suspended').length);
const summary = computed(() => runningCount.value > 0
  ? t('chat.teamCollab.running', { count: runningCount.value })
  : suspendedCount.value > 0
    ? t('chat.teamCollab.suspended', { count: suspendedCount.value })
    : t('chat.teamCollab.members', { count: props.members.length }));

function statusLabel(status: SubItemStatus): string {
  if (status === 'running') return t('chat.subAgent.statusRunningShort');
  if (status === 'suspended') return t('chat.subAgent.statusSuspendedShort');
  if (status === 'failed') return t('chat.subAgent.statusFailedShort');
  if (status === 'cancelled') return t('chat.subAgent.statusCancelledShort');
  if (status === 'completed') return t('chat.subAgent.statusCompletedShort');
  if (status === 'idle') return t('chat.subAgent.statusIdleShort');
  return t('chat.subAgent.statusUnknownShort');
}

function isMemberActive(id: string | number): boolean {
  return props.activeSubId != null && String(props.activeSubId) === String(id);
}

function openMember(id: string | number): void {
  expanded.value = false;
  emit('selectMember', id);
}
</script>

<template>
  <div v-if="members.length" data-slot="team-collab" class="team-collab-tasks">
    <button
      type="button"
      class="task-pill"
      data-testid="team-collab-toggle"
      data-slot="team-collab-toggle"
      :aria-label="expanded ? t('common.collapse') : t('chat.teamCollab.expand')"
      :aria-expanded="expanded"
      :aria-controls="panelId"
      @click="expanded = !expanded"
    >
      <svg viewBox="0 0 20 20" aria-hidden="true">
        <circle cx="7.5" cy="7" r="2.5" />
        <path d="M3 15.5c.3-2.4 2.1-3.8 4.5-3.8s4.2 1.4 4.5 3.8" />
        <circle cx="13.8" cy="7.8" r="2" />
        <path d="M13.5 11.9c1.8.2 3.2 1.4 3.5 3.4" />
      </svg>
      <span aria-live="polite">{{ summary }}</span>
      <svg viewBox="0 0 20 20" aria-hidden="true"><path :d="expanded ? 'm5 7 5 5 5-5' : 'm5 12 5-5 5 5'" /></svg>
    </button>
    <Transition name="task-popup">
      <section
        v-if="expanded"
        :id="panelId"
        class="task-panel"
        data-testid="team-collab-panel"
        data-slot="team-collab-panel"
        :aria-label="t('chat.teamCollab.title')"
      >
        <header class="task-panel-header" data-slot="team-collab-header">
          <svg viewBox="0 0 20 20" aria-hidden="true">
            <circle cx="7.5" cy="7" r="2.5" />
            <path d="M3 15.5c.3-2.4 2.1-3.8 4.5-3.8s4.2 1.4 4.5 3.8" />
            <circle cx="13.8" cy="7.8" r="2" />
            <path d="M13.5 11.9c1.8.2 3.2 1.4 3.5 3.4" />
          </svg>
          <span aria-live="polite">{{ summary }}</span>
          <button
            type="button"
            class="task-icon-button"
            data-testid="team-collab-collapse"
            :title="t('common.collapse')"
            :aria-label="t('common.collapse')"
            @click="expanded = false"
          >
            <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m6 6 8 8M6 14l8-8" /></svg>
          </button>
        </header>
        <ul class="task-list" data-slot="team-collab-list">
          <li
            v-for="(member, idx) in members"
            :key="member.id"
            class="task-row"
            data-slot="team-collab-row"
            :data-status="member.status"
            :data-sub-session-id="member.id"
            :data-active="isMemberActive(member.id) ? 'true' : undefined"
          >
            <button
              type="button"
              class="task-open"
              :title="member.task || member.agentName"
              @click="openMember(member.id)"
            >
              <span class="team-dot" :class="subItemStatusDotClass(member.status)" aria-hidden="true" />
              <AgentAvatar :name="member.agentName" :size="18" />
              <span class="task-name">{{ member.agentName }}</span>
              <span class="team-index">#{{ idx + 1 }}</span>
              <span class="task-state">{{ statusLabel(member.status) }}</span>
            </button>
          </li>
        </ul>
      </section>
    </Transition>
  </div>
</template>

<style scoped>
button { cursor: pointer; font: inherit; }
button:focus-visible { outline: 2px solid var(--task-muted); outline-offset: 3px; }
svg { flex: none; width: 15px; height: 15px; fill: none; stroke: currentColor; stroke-width: 1.4; stroke-linecap: round; stroke-linejoin: round; }
.task-panel-header { display: flex; gap: 8px; align-items: center; margin-bottom: 13px; color: var(--task-muted); }
.task-panel-header > span { flex: 1; }
.task-icon-button { display: inline-grid; place-items: center; flex: none; width: 22px; height: 22px; border: 0; background: transparent; border-radius: 6px; color: var(--task-muted); }
.task-icon-button:hover { background: var(--task-hover); color: var(--task-ink); }
.task-list { display: flex; flex-direction: column; gap: 2px; max-height: 210px; overflow-y: auto; margin: 0; padding: 0; list-style: none; }
.task-row { display: flex; gap: 8px; align-items: center; min-width: 0; min-height: 30px; border-radius: 8px; padding: 2px 5px; }
.task-row:hover, .task-row[data-active='true'] { background: var(--task-hover); }
.task-open { display: flex; gap: 8px; align-items: center; flex: 1; min-width: 0; border: 0; background: transparent; padding: 0; color: inherit; text-align: left; }
.team-dot { flex: none; width: 7px; height: 7px; border-radius: 999px; }
.task-name { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.team-index { flex: none; font-size: var(--lx-font-size-xs); color: var(--task-muted); font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace; }
.task-state { flex: none; margin-left: auto; font-size: var(--lx-font-size-md); color: var(--task-muted); }
.task-row[data-status='failed'] .task-state,
.task-row[data-status='cancelled'] .task-state { color: var(--task-ink); font-weight: 500; }
@media (max-width: 480px) { .task-panel { padding: 10px; } }
</style>
