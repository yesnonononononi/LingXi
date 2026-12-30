<script setup lang="ts">
/**
 * 侧栏的一行会话（亮色自绘列表用）。
 *
 * <p>抽出来的原因：这段行模板原本在 SidebarWorkspaceTree 里复制了两份（工作区组内、历史分组），
 * 加置顶分区会变成三份，再加图钉按钮就是三份各自演化的 UI。行内容与子代理分支属同一个视觉单元，
 * 因此分支折叠也留在本组件里，父组件只提供状态与回调。</p>
 *
 * <p>暗色主题不走本组件（它是 BranchedMenu 的托管行），但两边的动作是同一条 emit 链，
 * 见 {@code SidebarTreeActions.onTogglePin}。</p>
 */
import type {ChatSession} from '../../types/chat';
import {computed} from 'vue';
import {t} from '../../i18n';
import {isSessionActive} from '../../utils/session';
import {sessionTooltipMeta} from '../../utils/sessionTooltip';
import {PIN_PATH} from '../../utils/sessionPinIcons';
import {BRANCH_PATH} from '../../utils/branchIcon';
import {EXTERNAL_SESSION_PATHS, externalSessionBadgeTitle} from '../../utils/externalSessionIcon';
import type {SplitDirection} from '../../types/splitView';
import SessionStateIndicator from './SessionStateIndicator.vue';
import SessionAgeBadge from './SessionAgeBadge.vue';
import SessionRowMenu from './SessionRowMenu.vue';
import SidebarSubSessions from './SidebarSubSessions.vue';
import BatchCheckbox from './BatchCheckbox.vue';
import CollapseTransition from '../common/CollapseTransition.vue';
import LxInput from '../common/LxInput.vue';
import LxMarqueeText from '../common/LxMarqueeText.vue';
import LxTooltip from '../common/LxTooltip.vue';

const props = defineProps<{
  session: ChatSession;
  activeId: string | null;
  activeSubSessionId?: string | null;
  editingSessionId: string | null;
  isBranchExpanded: (id: string) => boolean;
  toggleBranch: (id: string) => void;
  onSelect: (id: string) => void;
  onStartEdit: (session: ChatSession, event?: Event) => void;
  onSaveEdit: (session: ChatSession, event: Event) => void;
  onDelete: (id: string) => void;
  onTogglePin: (id: string) => void;
  /** 把该会话拆进新分屏（向右 / 向下）；与 `SidebarTreeActions.onSplitSession` 同一条链路。 */
  onSplitSession: (id: string, direction: SplitDirection) => void;
  /** 已在分屏里渲染的会话 id：会话菜单据此禁掉重复拆分。 */
  splitPaneSessionIds?: readonly string[];
  /**
   * 批量操作：该行是否参与勾选，缺省 `undefined` = 不参与（不渲染 checkbox）。
   *
   * <p>「是否禁用」不在这里传：活跃会话的判据在本组件已有（`isSessionActive` + `activeId`），
   * 传进来会让父层与行层各写一份判据，日后各改各的变成两个真源。</p>
   */
  batch?: { selected: boolean; onToggle: () => void };
}>();

// 重命名输入框的绑定值是父组件的 Ref：模板里 ref 会被自动解包，所以只能走 v-model 传值与回写，
// 直接把 Ref 当 prop 传会变成一个字符串快照 —— 输入框能显示，但改不动（线上表现为重命名失效）。
const editingTitle = defineModel<string>('editingTitle', {required: true});

/**
 * 批量模式下「当前打开的那条」不可勾选。
 *
 * <p>判据与行内删除按钮完全同源（`isSessionActive` + `activeId`）：同一个界面里
 * 一个按钮说「活跃会话不能删」、checkbox 却能勾上，是最容易被用户当成 bug 的不一致。</p>
 */
const batchDisabled = computed(() =>
  props.batch !== undefined && isSessionActive(props.session, {activeSessionId: props.activeId})
);

/** 侧栏二级分支展示团队委派子代理。 */
const visibleSubSessions = computed(() => props.session.subSessions ?? []);

/** 当前是否选中了该根会话下的某个子会话：仅高亮子会话胶囊，根会话退为父级文字强调，避免上下两块圆角底色紧贴撞边。 */
const isSubSessionActive = computed(() =>
  props.activeSubSessionId != null
  && visibleSubSessions.value.some(sub => String(sub.id) === String(props.activeSubSessionId))
);
const isRowActive = computed(() => props.activeId === props.session.id && !isSubSessionActive.value);

/**
 * 行点击语义分流：批量模式下点整行 = 勾选，不再切会话。
 *
 * <p>不拦截的话，用户点一下 checkbox 会先跳到那条会话，输入框、草稿、选中态全被抢走。</p>
 */
/** 行标题：未命名会话落到「新会话」文案，标题与悬浮提示共用这一份。 */
const sessionTitle = computed(() => props.session.title || t('session.newConversation'));

const onRowClick = (): void => {
  if (!props.batch) {
    props.onSelect(props.session.id);
    return;
  }
  if (batchDisabled.value) return;
  props.batch.onToggle();
};
</script>

<template>
  <div
    @click="onRowClick"
    data-slot="session-row"
    :data-active="isRowActive ? 'true' : undefined"
    :class="[
      'group/session relative flex h-[34px] items-center gap-2 px-2 rounded-md cursor-pointer text-[13px] leading-[1.2] transition-colors',
      isRowActive
        ? 'bg-lx-accent-soft text-lx-accent font-medium'
        : isSubSessionActive
          ? 'hover:bg-lx-surface-hover text-lx-primary font-medium'
          : 'hover:bg-lx-surface-hover text-lx-tertiary hover:text-lx-primary'
    ]"
  >
    <!--
      批量操作：左侧图标位让给 checkbox（就是「会话项左边的 svg 变成 checkbox」）。
      有子会话的行在这一态下不渲染折叠箭头 —— 子会话不参与勾选（删子会话会连整棵根会话树
      一起走），留着箭头只会让人以为能勾到子会话。
    -->
    <BatchCheckbox
      v-if="batch"
      data-slot="session-batch-checkbox"
      :checked="batch.selected"
      :disabled="batchDisabled"
      :title="batchDisabled ? t('chat.sidebar.batchSelectActiveBlocked') : t('chat.sidebar.batchSelectHint')"
      @toggle="batch.onToggle()"
    />

    <button
      v-else-if="visibleSubSessions.length"
      type="button"
      data-testid="toggle-sub-sessions"
      :aria-label="session.title"
      :aria-expanded="isBranchExpanded(session.id)"
      class="flex h-5 w-[15px] shrink-0 items-center justify-center rounded cursor-pointer hover:bg-lx-surface-active"
      @click.stop="toggleBranch(session.id)"
    >
      <svg
        class="h-3 w-3 transition-transform duration-200 motion-reduce:transition-none"
        :class="isBranchExpanded(session.id) ? 'rotate-90' : ''"
        viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"
      ><path d="m9 5 7 7-7 7" /></svg>
    </button>
    <svg v-else class="w-[15px] h-[15px] shrink-0 opacity-70" fill="none" stroke="currentColor" viewBox="0 0 24 24">
      <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M8 10h.01M12 10h.01M16 10h.01M9 16H5a2 2 0 01-2-2V6a2 2 0 012-2h14a2 2 0 012 2v8a2 2 0 01-2 2h-5l-5 5v-5z" />
    </svg>

    <!--
      标题在 hover 时必须给行内操作让位：`--lx-surface-hover` / `--lx-accent-soft` 都是 rgba
      半透明令牌，垫底挡不住文字，而且主题包会把会话行底色换成 accent 混 control-surface，
      垫底色与行底色本来就不是同一个色，标题尾巴就从图标底下透出来（液态玻璃下尤其明显）。
      宽度 = 1 个按钮 16px + 胶囊 px 8 = 24，再加 right-1 的 4px 取 28。
    -->
    <div
      data-slot="session-row-title"
      :class="[
        'min-w-0 flex-1 h-full flex items-center',
        editingSessionId === session.id || batch ? '' : 'group-hover/session:pr-[1.75rem]'
      ]"
    >
      <LxInput
        v-if="editingSessionId === session.id"
        v-model="editingTitle"
        @blur="onSaveEdit(session, $event)"
        @keyup.enter="onSaveEdit(session, $event)"
        variant="plain"
        size="sm"
        class="w-full px-0.5"
        autoFocus
      />
      <!--
        悬浮提示升替原来的原生 title：同一口气给出完整标题与创建时间。
        行尾只有状态点 / age 标签，创建时间静止态无处可放。
      -->
      <LxTooltip v-else :title="sessionTitle" :meta="sessionTooltipMeta(session)" class="h-full items-center">
        <LxMarqueeText :text="sessionTitle" />
      </LxTooltip>
    </div>

    <!--
      外部 ACP 会话标识：常驻显示（与分叉/置顶标识同一口径），判据只认后端 externalPeerKey。
      hover 时直接取消占位，不与行内 ⋯ 操作按钮冲突。
    -->
    <span
      v-if="session.externalPeerKey"
      data-slot="session-row-trailing"
      data-testid="session-external-badge"
      :title="externalSessionBadgeTitle(session)"
      :class="['flex shrink-0 items-center text-lx-muted', editingSessionId === session.id || batch ? '' : 'group-hover/session:hidden']"
    >
      <svg class="w-3 h-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <path v-for="(d, idx) in EXTERNAL_SESSION_PATHS" :key="idx" :d="d" />
      </svg>
    </span>

    <!--
      分叉标识：常驻显示（不 hover 也在），位置在标题之后、置顶标识之前。
      判据只认后端 branchSourceSessionId —— 会话名里的「（分叉）」是文案，用户改名就没了。
      hover 时**直接取消占位**（不是淡出）：行尾这几个标识只淡不撒仍抱着宽度，
      标题让出的 72px 就叠在它们那份空白上，标题右边会空出一条没人用的地带，
      跑马灯也只能在那条带子左边打转。
    -->
    <span
      v-if="session.branchSourceSessionId != null"
      data-slot="session-row-trailing"
      data-testid="session-branch-badge"
      :title="t('chat.sidebar.branchBadge')"
      :class="['flex shrink-0 items-center text-lx-accent', editingSessionId === session.id || batch ? '' : 'group-hover/session:hidden']"
    >
      <svg class="w-3 h-3" viewBox="0 0 1024 1024" fill="currentColor" aria-hidden="true">
        <path :d="BRANCH_PATH" />
      </svg>
    </span>

    <!--
      置顶标识：常驻显示，不 hover 也能一眼看出哪些会话被置顶了（此前只有 hover 出来的行内
      操作条里那枚橙色图钉，静止态完全看不出置顶状态）。它不参与点击，取消置顶仍走 hover
      胶囊里的那个按钮；hover 时取消占位（同分叉标识，只淡出会留出一块死空白）。
      位置放在状态点**之前**：这样状态点仍贴行尾，各行的状态点纵向对齐不受置顶与否影响。
    -->
    <span
      v-if="session.isPinned === true"
      data-slot="session-row-trailing"
      data-testid="session-pin-badge"
      :title="t('chat.sidebar.pinnedBadge')"
      :class="['flex shrink-0 items-center text-lx-warning', editingSessionId === session.id || batch ? '' : 'group-hover/session:hidden']"
    >
      <svg class="w-3 h-3" viewBox="0 0 1024 1024" fill="currentColor" aria-hidden="true">
        <path :d="PIN_PATH" />
      </svg>
    </span>

    <!--
      行尾「多久没动过」：与状态点互斥（有状态时本标签不渲染，见 SessionAgeBadge），
      排在状态点之前；hover 时与状态点一起取消占位，把宽度让给标题与操作条。
    -->
    <SessionAgeBadge :session="session" :active="isRowActive" data-slot="session-row-trailing" :class="editingSessionId === session.id || batch ? '' : 'group-hover/session:hidden'" />

    <SessionStateIndicator :session="session" :active="isRowActive"
      data-slot="session-row-trailing" :class="editingSessionId === session.id || batch ? '' : 'group-hover/session:hidden'" />

    <!--
      行内操作：**绝对定位覆盖，不参与 flex**。
      放进 flex 流里会 shrink-0 挤压标题并把行尾的距今天数与状态点顶左移，hover 一下整行就跟别的行错位；
      覆盖式渲染让每行的「图标 + 标题 + 时间 + 状态点」位置恒定。
      标题已在 hover 时让位，这里垫底只做视觉分组，不承担遮挡职责。
      置顶、重命名与删除全部收进 ⋯ 菜单（见 SessionRowMenu），行尾只留这一枚按钮。
    -->
    <!-- 批量模式下不渲染行内操作条：这一态里点行是勾选，留着 ⋯ 菜单入口
         会让「点哪里都是全选」的预期不断被打破。 -->
    <div v-if="editingSessionId !== session.id && !batch"
      data-slot="session-row-actions"
      :class="[
        'absolute right-1.5 top-1/2 flex -translate-y-1/2 items-center',
        'opacity-0 pointer-events-none transition-opacity',
        'group-hover/session:opacity-100 group-hover/session:pointer-events-auto'
      ]">
      <SessionRowMenu
        :session="session"
        :activeSessionId="activeId"
        :splitPaneSessionIds="splitPaneSessionIds"
        @togglePin="onTogglePin(session.id)"
        @rename="onStartEdit(session)"
        @split="onSplitSession(session.id, $event)"
        @remove="onDelete(session.id)"
      />
    </div>
  </div>

  <CollapseTransition>
    <!-- 批量模式下不展开子会话：它不参与勾选（删子会话会连整棵根会话树一起走）。 -->
    <SidebarSubSessions
      v-if="isBranchExpanded(session.id) && !batch"
      :sessions="visibleSubSessions"
      :activeId="activeSubSessionId"
      @select="onSelect"
    />
  </CollapseTransition>
</template>

<style scoped>
/*
 * 菜单打开后浮层已 Teleport 到 body，行不再 hover，操作条会跟着淡出。
 * 但触发按钮不能消失 —— 否则菜单像是从空行上浮出来的。原生 :has 读触发器的
 * `aria-expanded` 就能解除隐藏，不必给 ActionMenu 加一套 open 事件。
 */
[data-slot='session-row-actions']:has([aria-expanded='true']) {
  opacity: 1;
  pointer-events: auto;
}
/* 菜单展开且指针移入浮层后，行尾徽标/状态点同步保持隐藏、标题保持让位，避免与 ⋯ 按钮重叠。 */
[data-slot='session-row']:has([data-slot='session-row-actions'] [aria-expanded='true']) [data-slot='session-row-title'] {
  padding-right: 1.75rem;
}
[data-slot='session-row']:has([data-slot='session-row-actions'] [aria-expanded='true']) :deep([data-slot='session-row-trailing']) {
  display: none;
}
</style>
