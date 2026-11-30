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
import {t} from '../../i18n';
import {isSessionActive} from '../../utils/session';
import {PIN_PATH} from '../../utils/sessionPinIcons';
import {BRANCH_PATH} from '../../utils/branchIcon';
import SessionStateIndicator from './SessionStateIndicator.vue';
import SessionPinButton from './SessionPinButton.vue';
import SidebarSubSessions from './SidebarSubSessions.vue';
import CollapseTransition from '../common/CollapseTransition.vue';
import LxInput from '../common/LxInput.vue';

defineProps<{
  session: ChatSession;
  activeId: string | null;
  activeSubSessionId?: string | null;
  editingSessionId: string | null;
  isBranchExpanded: (id: string) => boolean;
  toggleBranch: (id: string) => void;
  onSelect: (id: string) => void;
  onStartEdit: (session: ChatSession, event: Event) => void;
  onSaveEdit: (session: ChatSession, event: Event) => void;
  onDelete: (id: string) => void;
  onTogglePin: (id: string) => void;
}>();

// 重命名输入框的绑定值是父组件的 Ref：模板里 ref 会被自动解包，所以只能走 v-model 传值与回写，
// 直接把 Ref 当 prop 传会变成一个字符串快照 —— 输入框能显示，但改不动（线上表现为重命名失效）。
const editingTitle = defineModel<string>('editingTitle', {required: true});
</script>

<template>
  <div
    @click="onSelect(session.id)"
    data-slot="session-row"
    :data-active="activeId === session.id ? 'true' : undefined"
    :class="[
      'group/session relative flex items-center gap-2 px-2 py-1.5 rounded-lg cursor-pointer text-xs transition-colors',
      activeId === session.id
        ? 'bg-lx-accent-soft text-lx-accent font-medium'
        : 'hover:bg-lx-surface-hover text-lx-tertiary hover:text-lx-primary'
    ]"
  >
    <button
      v-if="session.subSessions?.length"
      type="button"
      data-testid="toggle-sub-sessions"
      :aria-label="session.title"
      :aria-expanded="isBranchExpanded(session.id)"
      class="flex h-4 w-3.5 shrink-0 items-center justify-center rounded cursor-pointer hover:bg-lx-surface-active"
      @click.stop="toggleBranch(session.id)"
    >
      <svg
        class="h-3 w-3 transition-transform duration-200 motion-reduce:transition-none"
        :class="isBranchExpanded(session.id) ? 'rotate-90' : ''"
        viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"
      ><path d="m9 5 7 7-7 7" /></svg>
    </button>
    <svg v-else class="w-3.5 h-3.5 shrink-0 opacity-60" fill="none" stroke="currentColor" viewBox="0 0 24 24">
      <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M8 10h.01M12 10h.01M16 10h.01M9 16H5a2 2 0 01-2-2V6a2 2 0 012-2h14a2 2 0 012 2v8a2 2 0 01-2 2h-5l-5 5v-5z" />
    </svg>

    <!--
      标题在 hover 时必须给行内操作让位：`--lx-surface-hover` / `--lx-accent-soft` 都是 rgba
      半透明令牌，垫底挡不住文字，而且主题包会把会话行底色换成 accent 混 control-surface，
      垫底色与行底色本来就不是同一个色，标题尾巴就从图标底下透出来（液态玻璃下尤其明显）。
      宽度 = 3 个按钮 16px×3 + gap 4×2 + 胶囊 px 8 = 64，再加 right-1 的 4px 与余量取 72。
    -->
    <div
      :class="[
        'min-w-0 flex-1 truncate',
        editingSessionId === session.id ? '' : 'group-hover/session:pr-[4.5rem]'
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
      <span v-else class="block truncate" :title="session.title || t('session.newConversation')">{{ session.title || t('session.newConversation') }}</span>
    </div>

    <!--
      分叉标识：常驻显示（不 hover 也在），位置在标题之后、置顶标识之前。
      判据只认后端 branchSourceSessionId —— 会话名里的「（分叉）」是文案，用户改名就没了。
      与置顶标识同样在 hover 时淡出，把位置让给行内操作条。
    -->
    <span
      v-if="session.branchSourceSessionId != null"
      data-testid="session-branch-badge"
      :title="t('chat.sidebar.branchBadge')"
      class="flex shrink-0 items-center text-lx-accent transition-opacity group-hover/session:opacity-0"
    >
      <svg class="w-3 h-3" viewBox="0 0 1024 1024" fill="currentColor" aria-hidden="true">
        <path :d="BRANCH_PATH" />
      </svg>
    </span>

    <!--
      置顶标识：常驻显示，不 hover 也能一眼看出哪些会话被置顶了（此前只有 hover 出来的行内
      操作条里那枚橙色图钉，静止态完全看不出置顶状态）。它不参与点击，取消置顶仍走 hover
      胶囊里的那个按钮；hover 时与状态点一起淡出，把位置让给操作条。
      位置放在状态点**之前**：这样状态点仍贴行尾，各行的状态点纵向对齐不受置顶与否影响。
    -->
    <span
      v-if="session.isPinned === true"
      data-testid="session-pin-badge"
      :title="t('chat.sidebar.pinnedBadge')"
      class="flex shrink-0 items-center text-lx-warning transition-opacity group-hover/session:opacity-0"
    >
      <svg class="w-3 h-3" viewBox="0 0 1024 1024" fill="currentColor" aria-hidden="true">
        <path :d="PIN_PATH" />
      </svg>
    </span>

    <SessionStateIndicator :session="session" :active="String(session.id) === activeId"
      class="transition-opacity group-hover/session:opacity-0" />
    <!--
      行内操作：**绝对定位覆盖，不参与 flex**。
      放进 flex 流里会 shrink-0 挤压标题并把状态指示器顶左移，hover 一下整行就跟别的行错位；
      覆盖式渲染让每行的「气泡 + 标题 + 指示器」位置恒定。
      标题已在 hover 时让位，这里垫底只做视觉分组，不承担遮挡职责。
    -->
    <div v-if="editingSessionId !== session.id"
      data-slot="session-row-actions"
      :class="[
        'absolute right-1 top-1/2 flex -translate-y-1/2 items-center gap-1 rounded-md px-1 py-0.5 bg-lx-surface-active',
        'opacity-0 pointer-events-none transition-opacity',
        'group-hover/session:opacity-100 group-hover/session:pointer-events-auto'
      ]">
      <SessionPinButton :pinned="session.isPinned === true" @toggle="onTogglePin(session.id)" />
      <button @click="onStartEdit(session, $event)" class="p-0.5 hover:text-lx-accent-hover transition cursor-pointer" :title="t('chat.sidebar.rename')">
        <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M11 5H6a2 2 0 00-2 2v11a2 2 0 002 2h11a2 2 0 002-2v-5m-1.414-9.414a2 2 0 112.828 2.828L11.828 15H9v-2.828l8.586-8.586z" />
        </svg>
      </button>
      <button
        :disabled="isSessionActive(session, { activeSessionId: activeId })"
        @click.stop="isSessionActive(session, { activeSessionId: activeId }) ? undefined : onDelete(session.id)"
        :class="[
          'p-0.5 transition',
          isSessionActive(session, { activeSessionId: activeId })
            ? 'opacity-30 cursor-not-allowed text-lx-muted'
            : 'hover:text-lx-danger-hover cursor-pointer'
        ]"
        :title="isSessionActive(session, { activeSessionId: activeId }) ? t('chat.sidebar.deleteSessionActiveBlocked') : t('common.remove')"
      >
        <svg class="w-3 h-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6m1-10V4a1 1 0 00-1-1h-4a1 1 0 00-1 1v3M4 7h16" />
        </svg>
      </button>
    </div>
  </div>

  <CollapseTransition>
    <SidebarSubSessions
      v-if="isBranchExpanded(session.id)"
      :sessions="session.subSessions"
      :activeId="activeSubSessionId"
      @select="onSelect"
    />
  </CollapseTransition>
</template>
