<script setup lang="ts">
/**
 * 工具状态文字标记。
 *
 * <p>非成功态才渲染：工具行的状态不再用彩色圆点表达，改为文字标签；
 * 判定与配色由 {@link toolStatusText} 单点给出，主过程行与子会话轨迹行共用本组件。</p>
 */
import {computed} from 'vue';
import {toolStatusText} from '../../../utils/toolRowUi';

const props = defineProps<{ status?: string }>();
const text = computed(() => toolStatusText(props.status));
</script>

<template>
  <span v-if="text" data-slot="tool-status-tag" :class="['shrink-0 font-medium', text.toneClass]">{{ text.label }}</span>
</template>
