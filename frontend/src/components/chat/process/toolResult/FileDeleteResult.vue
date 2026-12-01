<script setup lang="ts">
/**
 * 文件删除结果渲染器。
 *
 * <p>回执是 `{path, deleted: true}`，本来只有"删了哪个文件"这一条信息，
 * 糊在 `<pre>` 里却要用户自己读 JSON。失败走 `err` 纯文本，没有该形状，退回文本兜底。</p>
 */
import {computed} from 'vue';
import type {ToolResultRenderContext} from './toolResultRenderers';
import {fieldBool, fieldText} from '../../../../utils/toolResultFields';
import {t} from '../../../../i18n';
import TextResult from './TextResult.vue';

const props = defineProps<ToolResultRenderContext>();

/** `deleted` 恒为 true（失败走纯文本），缺任一项就不认这条结构化回执。 */
const deletedPath = computed(() => {
  const path = fieldText(props.payload.json, 'path');
  return path && fieldBool(props.payload.json, 'deleted') === true ? path : null;
});
</script>

<template>
  <div
    v-if="deletedPath"
    class="flex items-start gap-2 font-mono text-lx-fs-md leading-relaxed select-text"
  >
    <span class="shrink-0 select-none text-lx-danger" aria-hidden="true">−</span>
    <span :class="['min-w-0 break-all', props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft']">
      {{ t('chat.message.fileDeleted', {path: deletedPath}) }}
    </span>
  </div>
  <TextResult v-else v-bind="props" />
</template>
