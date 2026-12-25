<!--
  会话行尾的「更多操作」入口：一枚 ⋯ 按钮 + 动作菜单。

  <p>亮色自绘行与暗色 BranchedMenu 行共用本组件，动作项与文案只有一处定义。</p>

  <p>置顶也在这份菜单里（首项，文案随 isPinned 切成「置顶会话 / 取消置顶」）：
  行尾只留一枚 ⋯ 按钮，静止态的置顶由行上的橙色标识表达。</p>

  <p>「拆分」带两个二级子项（向右 / 向下）：把该会话放进新分屏，作用于当前会话消息区。</p>

  <p>菜单里**没有归档**：后端没有归档语义，摆一个按不动的菜单项等于骗用户。
  点击事件不会冒泡到行上（整行点击是「切换到该会话」），见根节点的 `@click.stop`；
  浮层本身被 Teleport 到 body，不受影响。</p>
-->
<script setup lang="ts">
import {computed} from 'vue';
import ActionMenu from '../common/ActionMenu.vue';
import type {ActionMenuItem} from '../common/actionMenu';
import type {ChatSession} from '../../types/chat';
import {t} from '../../i18n';
import {isSessionActive} from '../../utils/session';
import {toast} from '../../composables/useToast';
import type {SplitDirection} from '../../types/splitView';

const props = defineProps<{
  session: ChatSession;
  /** 当前打开的会话 id：它的删除入口要挡住，判据与行内 checkbox、批量删除同源。 */
  activeSessionId: string | null;
  /** 已在分屏里渲染的会话 id：同一条会话不再拆一次（两个面板同看一条会话会互踩草稿）。 */
  splitPaneSessionIds?: readonly string[];
}>();

const emit = defineEmits<{
  (e: 'togglePin'): void;
  (e: 'rename'): void;
  (e: 'split', direction: SplitDirection): void;
  (e: 'remove'): void;
}>();

/** 复制会话 id：落剪贴板后给一条轻提示，失败只记日志（剪贴板被拒时用户重试即可）。 */
const copySessionId = async (): Promise<void> => {
  try {
    await navigator.clipboard.writeText(String(props.session.id));
    toast(t('chat.sidebar.sessionIdCopied'));
  } catch (err) {
    console.error('复制会话 id 失败:', err);
  }
};

const deleteBlocked = computed(() =>
  isSessionActive(props.session, {activeSessionId: props.activeSessionId})
);

/**
 * 拆分的拦截判据：菜单挂在这一行上，而拆分二项是「把该会话放进新分屏」——
 * 它已经在主视图里、或已经在某条分屏里时，再拆就是同一条会话的第二个面板（两边各持一份草稿，
 * 失焦 / 卸载时会互相覆写），故整项置灰并说清是哪种情况。
 */
const splitBlockedInMain = computed(() =>
  props.activeSessionId != null && String(props.session.id) === String(props.activeSessionId)
);
const splitBlocked = computed(() =>
  splitBlockedInMain.value || (props.splitPaneSessionIds ?? []).includes(String(props.session.id))
);
const splitBlockedHint = computed(() =>
  splitBlockedInMain.value ? t('chat.sidebar.splitActiveBlocked') : t('chat.sidebar.splitAlreadyOpen')
);

const items = computed<ActionMenuItem[]>(() => [
  {
    key: 'pin',
    label: props.session.isPinned === true ? t('chat.sidebar.unpin') : t('chat.sidebar.pin'),
    onSelect: () => emit('togglePin')
  },
  {
    key: 'rename',
    label: t('chat.sidebar.rename'),
    onSelect: () => emit('rename')
  },
  {
    key: 'copyId',
    label: t('chat.sidebar.copySessionId'),
    onSelect: copySessionId
  },
  {
    key: 'split',
    label: t('chat.sidebar.split'),
    hint: splitBlocked.value ? splitBlockedHint.value : undefined,
    disabled: splitBlocked.value,
    children: [
      {
        key: 'splitRight',
        label: t('chat.sidebar.splitRight'),
        onSelect: () => emit('split', 'right')
      },
      {
        key: 'splitDown',
        label: t('chat.sidebar.splitDown'),
        onSelect: () => emit('split', 'down')
      }
    ]
  },
  {
    key: 'remove',
    label: t('chat.sidebar.deleteSession'),
    hint: deleteBlocked.value ? t('chat.sidebar.deleteSessionActiveBlocked') : undefined,
    disabled: deleteBlocked.value,
    separatorBefore: true,
    onSelect: () => emit('remove')
  }
]);
</script>

<template>
  <span class="inline-flex items-center" @click.stop>
    <!-- 向右展开（面板左边贴着按钮）：行尾按钮右边已到侧栏边界，向左铺会盖住下面的会话列表。 -->
    <ActionMenu :items="items" :label="t('chat.sidebar.sessionActions')" triggerSize="sm" align="start" />
  </span>
</template>
