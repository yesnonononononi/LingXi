<script setup lang="ts">
/**
 * 图片结果渲染器。
 *
 * <p>三类回执各有来路，别混成一条：</p>
 * <ol>
 *   <li><b>读图</b>：`{ok, images[{imageId, ext, path}]}`，回执里**没有** URL，
 *       要按 `/a/images/{sessionId}/{imageId}.{ext}` 拼 —— 与过程区读图组共用
 *       {@code resolveReadToolImages} 与 {@code ReadImageToolGroup}，不另写一套缩略图；</li>
 *   <li><b>生图</b>：`{ok, path, previewUrl, size, ...}`，URL 自带；</li>
 *   <li><b>读图失败</b>：也是 JSON `{ok:false, reason, detail}`，把 reason/detail 摆出来，
 *       比让用户读裸 JSON 有用。</li>
 * </ol>
 *
 * <p>{@code generate_image} 的模型可见正文通常已带 markdown 图片，这里的缩略图是
 * 「这次调了什么工具」的回执视图，尺寸压到 80px，不与正文抢版面。</p>
 */
import {computed} from 'vue';
import type {ToolResultRenderContext} from './toolResultRenderers';
import {resolveReadToolImages} from '../../../../utils/readImageTools';
import {fieldBool, fieldText} from '../../../../utils/toolResultFields';
import {resolveApiUrl} from '../../../../utils/apiConfig';
import {t} from '../../../../i18n';
import ReadImageToolGroup from '../../ReadImageToolGroup.vue';
import TextResult from './TextResult.vue';

const props = defineProps<ToolResultRenderContext>();

/** 读图组：会话标识缺失时拼不出取图地址，只能退回文本（此时过程区也没分组）。 */
const readGroup = computed(() => {
  const images = resolveReadToolImages(props.tool);
  return images.length && props.sessionId != null ? {images, sessionId: props.sessionId} : null;
});

/** 生图回执：`previewUrl` 是唯一必需项，其余有则显示。 */
const generated = computed(() => {
  const url = fieldText(props.payload.json, 'previewUrl');
  if (!url) return null;
  return {
    src: url.startsWith('/') ? resolveApiUrl(url) : url,
    path: fieldText(props.payload.json, 'path'),
    size: fieldText(props.payload.json, 'size'),
  };
});

/** 读图失败：`ok:false` 才是失败回执，不能靠「形状像不像」判。 */
const failure = computed(() => {
  if (fieldBool(props.payload.json, 'ok') !== false) return null;
  const detail = fieldText(props.payload.json, 'detail');
  return {reason: fieldText(props.payload.json, 'reason'), detail};
});
</script>

<template>
  <ReadImageToolGroup
    v-if="readGroup"
    :images="readGroup.images"
    :session-id="readGroup.sessionId"
    :is-dark="props.isDark"
  />
  <figure v-else-if="generated" class="flex items-start gap-3">
    <img
      :src="generated.src"
      :alt="t('chat.message.generatedImage')"
      class="h-20 w-20 shrink-0 rounded-xl border border-lx-border bg-lx-surface object-contain p-1.5"
      loading="lazy"
    />
    <figcaption class="min-w-0 font-mono text-lx-fs-md leading-relaxed select-text">
      <div :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'">{{ t('chat.message.generatedImage') }}</div>
      <div v-if="generated.path" class="truncate text-lx-muted" :title="generated.path">{{ generated.path }}</div>
      <div v-if="generated.size" class="text-lx-muted">{{ generated.size }}</div>
    </figcaption>
  </figure>
  <div v-else-if="failure" class="font-mono text-lx-fs-md leading-relaxed select-text">
    <div v-if="failure.reason" class="text-lx-danger">{{ failure.reason }}</div>
    <div v-if="failure.detail" class="mt-1 text-lx-muted">{{ failure.detail }}</div>
  </div>
  <TextResult v-else v-bind="props" />
</template>
