<script setup lang="ts">
/**
 * 图标型复制按钮的图标态：平时画剪贴板，复制成功后短暂换成 √（成功色）。
 *
 * <p><b>只画图标，不接管按钮</b>：`<button>` 的 testid、`data-slot` 锚点、排版类仍留在调用方，
 * 所以把三处零反馈的图标复制按钮（轮次底栏、用户气泡、子代理面板）收敛到这里，
 * 也不会把它们本来不同的外观统一掉 —— `message-action-copy` 这类锚点是插件公开契约。</p>
 *
 * <p><b>「短暂」不由本组件计时</b>：复位时点在 {@code useCopyFeedback} 的定时器里（默认 2000ms），
 * 本组件只读一个布尔。自己再起一个 setTimeout 就会出现两个复位时点，
 * 快速连点时前一个定时器把后一次反馈清掉。</p>
 */

interface Props {
  /** 是否处于「已复制」态，来源为 `useCopyFeedback` 的 `isCopied` / `copiedKey === key`。 */
  copied: boolean;
  /** 图标尺寸类：各处按钮大小不同（底栏 w-4、用户气泡 w-3.5、子代理面板 w-3），故由调用方指定。 */
  iconClass?: string;
}

const props = withDefaults(defineProps<Props>(), {iconClass: 'w-4 h-4'});
</script>

<template>
  <svg
    v-if="props.copied"
    data-testid="copy-icon-copied"
    :class="[props.iconClass, 'text-lx-success']"
    fill="none"
    stroke="currentColor"
    viewBox="0 0 24 24"
    aria-hidden="true"
  >
    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2" d="M5 13l4 4L19 7" />
  </svg>
  <svg
    v-else
    data-testid="copy-icon-idle"
    :class="props.iconClass"
    fill="none"
    stroke="currentColor"
    viewBox="0 0 24 24"
    aria-hidden="true"
  >
    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M8 16H6a2 2 0 01-2-2V6a2 2 0 012-2h8a2 2 0 012 2v2m-6 12h8a2 2 0 002-2v-8a2 2 0 00-2-2h-8a2 2 0 00-2 2v8a2 2 0 002 2z" />
  </svg>
</template>
