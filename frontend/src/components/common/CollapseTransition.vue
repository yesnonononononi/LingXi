<script setup lang="ts">
/**
 * 平滑折叠展开过渡组件 (Collapse / Accordion Transition)
 * 基于 Vue 原生 Transition 系统与 CSS transition 监听，
 * 动态测量 scrollHeight，实现平滑的高度与透明度渐变。
 */
import {computed} from 'vue';

const props = withDefaults(
  defineProps<{
    duration?: number;
    disabled?: boolean;
  }>(),
  {
    duration: 250,
    disabled: false
  }
);

const emit = defineEmits<{ 'after-leave': [] }>();

const onBeforeEnter = (el: Element) => {
  const elem = el as HTMLElement;
  elem.dataset.oldPaddingTop = elem.style.paddingTop;
  elem.dataset.oldPaddingBottom = elem.style.paddingBottom;
  const cs = getComputedStyle(elem);
  const padTop = parseFloat(cs.paddingTop) || 0;
  const padBottom = parseFloat(cs.paddingBottom) || 0;
  const borderY = (parseFloat(cs.borderTopWidth) || 0) + (parseFloat(cs.borderBottomWidth) || 0);
  elem.dataset.collapseTargetExtra = cs.boxSizing === 'border-box'
    ? String(padTop + padBottom + borderY)
    : '0';
  elem.style.height = '0px';
  elem.style.opacity = '0';
  elem.style.paddingTop = '0px';
  elem.style.paddingBottom = '0px';
};

const onEnter = (el: Element) => {
  const elem = el as HTMLElement;
  void elem.offsetHeight; // 先提交 0px 起始帧，避免首帧直接跳到目标高度
  // 在恢复 padding 前量纯内容高度：恢复后因 transition: padding-top 生效，
  // 同步读 scrollHeight 仍按 0px padding 计，border-box 下会少算目标 padding 导致尾端硬跳。
  const contentHeight = elem.scrollHeight;
  const extra = parseFloat(elem.dataset.collapseTargetExtra || '0') || 0;
  elem.style.paddingTop = elem.dataset.oldPaddingTop || '';
  elem.style.paddingBottom = elem.dataset.oldPaddingBottom || '';
  if (contentHeight !== 0) {
    elem.style.height = `${contentHeight + extra}px`;
  } else {
    elem.style.height = '';
  }
  elem.style.opacity = '1';
};

const onAfterEnter = (el: Element) => {
  const elem = el as HTMLElement;
  elem.style.height = '';
  elem.style.opacity = '';
  elem.style.paddingTop = elem.dataset.oldPaddingTop || '';
  elem.style.paddingBottom = elem.dataset.oldPaddingBottom || '';
  delete elem.dataset.collapseTargetExtra;
};

const onBeforeLeave = (el: Element) => {
  const elem = el as HTMLElement;
  elem.dataset.oldPaddingTop = elem.style.paddingTop;
  elem.dataset.oldPaddingBottom = elem.style.paddingBottom;
  elem.style.height = `${elem.scrollHeight}px`;
  elem.style.opacity = '1';
};

const onLeave = (el: Element) => {
  const elem = el as HTMLElement;
  if (elem.scrollHeight !== 0) {
    void elem.offsetHeight; // 强制回流记录当前高度
    elem.style.height = '0px';
    elem.style.opacity = '0';
    elem.style.paddingTop = '0px';
    elem.style.paddingBottom = '0px';
  }
};

const onAfterLeave = (el: Element) => {
  const elem = el as HTMLElement;
  elem.style.height = '';
  elem.style.opacity = '';
  elem.style.paddingTop = elem.dataset.oldPaddingTop || '';
  elem.style.paddingBottom = elem.dataset.oldPaddingBottom || '';
  emit('after-leave');
};
const transitionHooks = computed(() => (props.disabled
  ? {}
  : {
      onBeforeEnter,
      onEnter,
      onAfterEnter,
      onBeforeLeave,
      onLeave,
      onAfterLeave,
    }));
</script>

<template>
  <Transition
    :name="props.disabled ? undefined : 'collapse-transition'"
    :css="!props.disabled"
    v-bind="transitionHooks"
  >
    <slot />
  </Transition>
</template>

<style>
/* 裁剪一律用 clip-path 而不是 overflow: hidden。
   overflow: hidden 会让折叠块在动画期间变成 BFC，块内子元素的上下 margin 不再塌陷：
   onEnter 量到的 scrollHeight 因此比展开结束后的稳态高度多出这些 margin（实测多 16px），
   动画走完、Transition 类被移除的瞬间高度回落 —— 展开等于先撑高再缩回，就是那个「弹跳」；
   leave 方向同理，收起开始时块内内容会先整体下移一次。
   clip-path 只裁剪绘制、不建立 BFC，动画期间与稳态的盒模型完全一致，两个方向都不再有跳变。 */
/* enter 方向同样需要 overflow: clip（且只能是 clip，不能是 hidden/scroll/auto）：
   只靠 clip-path 时，动画首帧高度为 0 但子树已是自然高度，会直接撑高外层滚动容器的
   scrollHeight；处于最底部时 ResizeObserver 会当帧把 scrollTop 拽走，导致整段对话
   向上瞬跳再填内容。overflow: clip 既能兜住子树溢出让 scrollHeight 随高度平滑增长，
   又不会像 hidden 那样建立 BFC 破坏内部 margin 塌陷与 scrollHeight 测量。 */
.collapse-transition-enter-active {
  transition: height 240ms cubic-bezier(0.22, 1, 0.36, 1),
              opacity 200ms ease,
              padding-top 240ms cubic-bezier(0.22, 1, 0.36, 1),
              padding-bottom 240ms cubic-bezier(0.22, 1, 0.36, 1) !important;
  clip-path: inset(0) !important;
  overflow: clip;
  will-change: height, opacity;
}

/* leave 方向在 clip-path 之外还必须加 overflow: clip。
   只靠 clip-path 时，动画把元素高度缩到 0，但子树仍是自然高度 —— clip-path 只裁绘制、
   不参与祖先的滚动溢出计算，子树会一直撑着滚动容器的 scrollHeight；等 Transition 结束、
   Vue 摘掉元素的那一刻，这份溢出瞬间消失（实测单帧掉 128px），吸底逻辑同帧跟着拽
   scrollTop，整条消息列表就是「瞬一下」。overflow: clip 把子树挡进元素的溢出裁剪区，
   scrollHeight 跟着动画平滑下降，摘元素时不再有突降。
   ⚠️ 必须是 clip 而不是 hidden：hidden 会建 BFC，块内 margin 不再塌陷（实测内部溢出
   从 244px 变 252px），收起开始时内容会先位移、底部还被裁掉一截；clip 不建 BFC，
   实测内部溢出与不写 overflow 完全一致。 */
.collapse-transition-leave-active {
  transition: height 200ms cubic-bezier(0.22, 1, 0.36, 1),
              opacity 160ms ease,
              padding-top 200ms cubic-bezier(0.22, 1, 0.36, 1),
              padding-bottom 200ms cubic-bezier(0.22, 1, 0.36, 1) !important;
  clip-path: inset(0) !important;
  overflow: clip;
  will-change: height, opacity;
}
</style>
