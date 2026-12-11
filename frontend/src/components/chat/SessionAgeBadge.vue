<script setup lang="ts">
/**
 * 侧栏会话行的「距今天数」标签：常驻在行尾，hover 时随状态点一起淡出，把位置让给行内操作条。
 *
 * <p><b>占位常驻（不是 v-if）</b>：这一列右对齐，各行文案宽度不同（「今天」/「11个月」）；
 * 若当天没有文案就不渲染，同一列里有的行有时间、有的行状态点直接贴边，纵向看就是一条歪列。
 * 因此宽度固定、内容缺失时留空 —— 空串也照常占位。</p>
 */
import { computed } from 'vue';
import type { ChatSession } from '../../types/chat';
import { formatSessionAge } from '../../utils/sessionAge';

const props = defineProps<{ session: Pick<ChatSession, 'updatedAt'> }>();

/** 时间是会话最近更新时间；解析不出时留空占位。 */
const label = computed(() => formatSessionAge(props.session.updatedAt) ?? '');
</script>

<template>
  <span
    data-testid="session-age-badge"
    class="w-12 shrink-0 text-right text-[11px] leading-none tabular-nums text-lx-faint"
  >{{ label }}</span>
</template>
