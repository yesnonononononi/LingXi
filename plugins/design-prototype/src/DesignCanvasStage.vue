<template>
  <!-- 内容区的占位：真正的画布挂在常驻层（overlay）上，这里只占住槽位、把高度撑起来 -->
  <div :class="$style.stage" data-testid="design-prototype-stage"></div>
</template>

<style module>
.stage { flex: 1 1 0%; min-height: 0; min-width: 0; }
</style>
