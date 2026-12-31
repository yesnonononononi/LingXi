<script setup lang="ts">
/**
 * 侧栏会话行的「多久没动过」标签（N 分钟 / N 小时 / N 天 / N 个月 / N 年）。
 *
 * <p><b>与状态指示互斥</b>：同一行行尾同时挂「状态点 + 时间」，在 260px 宽的侧栏里就是两团小字，
 * 看不出该看谁。所以有展示状态（未读完成 / 失败 / 进行中……）时这一行只留状态点，
 * 时间标签整体不渲染、也不占位，让状态点贴行尾。判据与状态点同源
 * （{@link resolveSessionIndicator}），不另立一套「有状态」判断。</p>
 *
 * <p><b>读数为什么需要时钟</b>：`lastActivityAt` 是不变的 props，靠 {@link useSessionAgeClock}
 * 驱动才能从「5分钟」走到「6分钟」。</p>
 */
import { computed } from 'vue';
import type { ChatSession } from '../../types/chat';
import { resolveSessionIndicator } from '../../utils/sessionIndicator';
import { formatSessionAge } from '../../utils/sessionAge';
import { useSessionAgeClock } from '../../composables/useSessionAgeClock';

const props = defineProps<{
  session: Pick<ChatSession, 'lastActivityAt' | 'isRead' | 'renderStatus' | 'subSessions' | 'hasRunningSideChat'>;
  /** 是否当前打开的会话：与状态指示同一口径（打开中的会话不算未读）。 */
  active?: boolean;
}>();

const clock = useSessionAgeClock();

/** 时间缺失、或这一行要显示状态点时为空 —— 空则整块不渲染。 */
const label = computed(() => {
  if (resolveSessionIndicator(props.session, props.active === true) !== null) return null;
  return formatSessionAge(props.session.lastActivityAt, clock.value);
});
</script>

<template>
  <span
    v-if="label"
    data-testid="session-age-badge"
    class="shrink-0 whitespace-nowrap text-[11px] leading-none tabular-nums text-lx-faint"
  >{{ label }}</span>
</template>
