<script setup lang="ts">
/**
 * Agent 头像小圆标：图片 URL 走 `<img>`，Emoji 原样渲染，缺省取名称首字。
 *
 * <p>节点卡片头部与详情侧栏的 Agent 选择器共用同一形态，避免两处各写一套头像分流。</p>
 */
import {computed} from 'vue';
import {isImageAvatar} from '../../../utils/avatar';

const props = defineProps<{
  /** Agent 名称：头像缺省时取首字作占位 */
  name: string;
  /** 头像（Emoji 或图片 URL），可空 */
  avatar?: string | null;
}>();

const isImage = computed<boolean>(() => isImageAvatar(props.avatar));
const glyph = computed<string>(() => {
  if (props.avatar && !isImage.value) return props.avatar.trim();
  return props.name.trim().charAt(0).toUpperCase() || '?';
});
</script>

<template>
  <span class="workflow-agent-avatar" aria-hidden="true">
    <img v-if="isImage" :src="props.avatar ?? ''" alt="" />
    <template v-else>{{ glyph }}</template>
  </span>
</template>

<style scoped>
.workflow-agent-avatar {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  overflow: hidden;
  border-radius: 9999px;
  background: var(--lx-accent-soft, var(--lx-surface-active));
  color: var(--file-ink, var(--lx-text-primary));
  font-size: var(--lx-font-size-sm, 11px);
  font-weight: 600;
  line-height: 1;
  user-select: none;
}

.workflow-agent-avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
</style>
