<!--
  默认背景表面（无插件接管时的实现）。

  <p>什么都不画：画布底色由外层 `ChatBackground` 的 `background-color: var(--lx-canvas)` 一元承担，
  暗色即纯色 #0a0a0b —— 不再叠任何环境光晕/渐变装饰。</p>

  <p><b>为什么保留空载体而不删组件：</b>`app.background.surface` 槽位与 `ChatView` 的
  「壁纸 > 插件表面 > 内置表面」优先级链都以「有没有 surface 组件」为判据，删掉会让各处回落成
  `<component :is="undefined">`。载体同时是「内置表面生效」的 DOM 锚点，smoke 判据与插件排查都查它。</p>
-->
<template>
  <div class="lx-chat-background__surface"></div>
</template>

<script setup lang="ts">
/**
 * 默认背景表面：无 props、无状态、无装饰。
 *
 * <p>明暗差异 100% 由 tokens.css 两套作用域里的 `--lx-canvas` 承担，这里不读主题，
 * 也不引入第四条主题通道（约束同 `ChatBackground`）。</p>
 */
</script>
