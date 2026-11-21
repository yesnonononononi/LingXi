<script setup lang="ts">
/**
 * 消息发送意图标签（`/plan`、目标）。
 *
 * <p><b>视觉与输入区行内标签同口径</b>：蓝字、无背景、无边框、不参与点击 ——
 * 对话流里的标签是「当时是这么发的」这一事实的投影，不是可操作控件（要改模式就去输入区）。
 * 因此共用 {@code utils/messageOriginTag} 里的类名常量，两处不要各写一套。</p>
 */
import {MESSAGE_ORIGIN_TAG_CLASS} from '../../utils/messageOriginTag';

defineProps<{
  label: string;
  title?: string;
  testId?: string;
}>();
</script>

<template>
  <span :data-testid="testId" :class="MESSAGE_ORIGIN_TAG_CLASS" :title="title">{{ label }}</span>
</template>
