<script setup lang="ts">
import {computed, onMounted, onScopeDispose, ref, watch} from 'vue';
import type {BackgroundTasksState} from '../../views/chat/useBackgroundTasks';
import type {BackgroundTask} from '../../types/backgroundTask';
import type {ChecklistState} from '../../views/chat/useChecklist';
import type {SubSessionItem} from './SubAgentSidePanel.vue';
import type {WorkflowRunVO} from '../../types/workflow';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import BackgroundTaskPanel from './BackgroundTaskPanel.vue';
import ChecklistPanel from './ChecklistPanel.vue';
import TeamCollabPanel from './TeamCollabPanel.vue';
import WorkflowRunPanel from './WorkflowRunPanel.vue';
import './taskProgress.css';

const props = withDefaults(defineProps<{
  background: BackgroundTasksState;
  checklist: ChecklistState;
  subAgents?: SubSessionItem[];
  activeSubSessionId?: string | number | null;
  workflowRuns?: WorkflowRunVO[];
  isDark?: boolean;
  executing: boolean;
  /** 后台任务输出落点：交宿主的右侧预览面板，或留在列表下方。 */
  backgroundOutput?: 'preview' | 'inline';
}>(), { backgroundOutput: 'inline', subAgents: undefined, activeSubSessionId: null, workflowRuns: undefined });
const emit = defineEmits<{
  openTask: [task: BackgroundTask];
  selectSubSession: [id: string | number];
  openWorkflowRun: [run: WorkflowRunVO];
}>();
type Panel = 'background' | 'checklist' | 'team' | 'workflow';
const activePanel = ref<Panel | null>(null);
const dock = ref<HTMLElement>();
const order = ref<Panel[]>([]);
const backgroundVisible = computed(() => props.background.tasks.value.length > 0 || !!props.background.error.value);
const checklistVisible = computed(() => !!props.checklist.snapshot.value || !!props.checklist.error.value);
const teamVisible = computed(() => (props.subAgents?.length ?? 0) > 0);
const workflowVisible = computed(() => (props.workflowRuns?.length ?? 0) > 0);
function close() { activePanel.value = null; }
function setExpanded(panel: Panel, expanded: boolean) { activePanel.value = expanded ? panel : null; }
watch([backgroundVisible, checklistVisible, teamVisible, workflowVisible], ([background, checklist, team, workflow]) => {
  const visible = (panel: Panel) => {
    if (panel === 'background') return background;
    if (panel === 'checklist') return checklist;
    if (panel === 'team') return team;
    return workflow;
  };
  // 新出现的胶囊追加在右侧，已有入口不因异步回查而跳位。
  order.value = order.value.filter(visible);
  for (const panel of ['background', 'checklist', 'team', 'workflow'] as const) {
    if (visible(panel) && !order.value.includes(panel)) order.value.push(panel);
  }
  if (activePanel.value && !visible(activePanel.value)) close();
}, { immediate: true, flush: 'sync' });
watch(props.background.sessionId, () => { close(); order.value = []; }, { flush: 'sync' });
watch(() => props.checklist.snapshot.value?.checklistId, close);
watch(() => props.checklist.snapshot.value?.status, (status, previous) => {
  if (previous === 'ACTIVE' && status !== 'ACTIVE' && activePanel.value === 'checklist') close();
});
function onPointer(event: PointerEvent) { if (event.target instanceof Node && !dock.value?.contains(event.target)) close(); }
const toggleIds: Record<Panel, string> = {
  background: 'background-task-toggle',
  checklist: 'checklist-toggle',
  team: 'team-collab-toggle',
  workflow: 'workflow-runs-toggle',
};
function onKey(event: KeyboardEvent) {
  if (event.key !== 'Escape' || !activePanel.value) return;
  const trigger = dock.value?.querySelector<HTMLButtonElement>(`[data-testid="${toggleIds[activePanel.value]}"]`);
  close(); trigger?.focus();
}
onMounted(() => { document.addEventListener('pointerdown', onPointer); document.addEventListener('keydown', onKey); });
onScopeDispose(() => { document.removeEventListener('pointerdown', onPointer); document.removeEventListener('keydown', onKey); });
</script>

<template>
  <Transition name="task-dock" appear>
  <div v-if="backgroundVisible || checklistVisible || teamVisible || workflowVisible" ref="dock" data-slot="task-progress-dock" class="task-progress-dock task-progress-surface w-full max-w-lx-chat mx-auto px-4"
    :data-theme="isDark ? 'dark' : 'light'" data-testid="task-progress-dock">
    <SlotOutlet
      name="taskProgress.dock"
      kind="single"
      :owner="{ isDark, backgroundVisible, checklistVisible, teamVisible, workflowVisible }"
    >
    <!-- TransitionGroup 的子节点必须是「带 key 的单个元素」：`template v-for` + v-if 会让它只看到
         Fragment，SlotOutlet 的默认插槽内容同样是数组 —— 两种情况都拿不到元素，单个胶囊移除就没有
         leave 过渡（胶囊直接消失）。所以 v-for 挂在容器 div 上（key 在 div），DOM 顺序即 order 顺序。 -->
    <TransitionGroup name="task-capsule" tag="div" class="task-progress-row" data-slot="task-progress-row" appear>
      <div v-for="panel in order" :key="panel" class="task-capsule-slot">
        <SlotOutlet
          v-if="panel === 'background'"
          name="taskProgress.backgroundPanel"
          kind="single"
          :owner="{ feed: background, isDark, embedded: true, expanded: activePanel === 'background', outputTarget: backgroundOutput }"
        >
          <BackgroundTaskPanel :feed="background" :is-dark="isDark" embedded :output-target="backgroundOutput"
            :expanded="activePanel === 'background'" @update:expanded="setExpanded('background', $event)"
            @open-task="emit('openTask', $event)" />
        </SlotOutlet>
        <SlotOutlet
          v-else-if="panel === 'checklist'"
          name="taskProgress.checklistPanel"
          kind="single"
          :owner="{ feed: checklist, executing, isDark, expanded: activePanel === 'checklist' }"
        >
          <ChecklistPanel :feed="checklist" :executing="executing" :is-dark="isDark" :expanded="activePanel === 'checklist'"
            @update:expanded="setExpanded('checklist', $event)" />
        </SlotOutlet>
        <SlotOutlet
          v-else-if="panel === 'team'"
          name="taskProgress.teamCollabPanel"
          kind="single"
          :owner="{ members: subAgents ?? [], activeSubId: activeSubSessionId, expanded: activePanel === 'team', isDark }"
        >
          <TeamCollabPanel :members="subAgents ?? []" :active-sub-id="activeSubSessionId"
            :expanded="activePanel === 'team'" :is-dark="isDark"
            @update:expanded="setExpanded('team', $event)" @select-member="emit('selectSubSession', $event)" />
        </SlotOutlet>
        <SlotOutlet
          v-else
          name="taskProgress.workflowRunPanel"
          kind="single"
          :owner="{runs: workflowRuns ?? [], expanded: activePanel === 'workflow', isDark}"
        >
          <WorkflowRunPanel
            :runs="workflowRuns ?? []"
            :expanded="activePanel === 'workflow'" :is-dark="isDark"
            @update:expanded="setExpanded('workflow', $event)" @open-run="emit('openWorkflowRun', $event)" />
        </SlotOutlet>
      </div>
    </TransitionGroup>
    </SlotOutlet>
  </div>
  </Transition>
</template>
