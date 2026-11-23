<script setup lang="ts">
/**
 * 上下文用量指示器默认实现（原 `ChatInputArea.vue` 1548–1572 的 `<svg>` + `<Transition>` 浮层，逐字搬家）。
 *
 * <p>外层容器（`relative inline-flex h-7 …`、`MUTED` 配色）仍归 `ChatInputArea` 所有 —— 插槽只替换
 * 容器内部，消费者改不掉「什么时候出现」。容器现在**常驻**：框架按 `usageReportInterval` 节流汇报用量，
 * 未采集时这里只画空底轨（`hasUsage === false`），浮层显示 `contextUsageTip` 的占位文案。
 * 浮层用 `absolute bottom-full` 定位，其包含块是外层那个带 `relative` 的容器，因此这里
 * **不能**再加 `relative` 包装，否则浮层会改成相对本组件定位。</p>
 *
 * <p>悬停状态（原 1542–1543 的两个行内处理器）随浮层一起搬入：浮层只由本组件拥有，
 * 状态留在外面会形成"两个 owner 管一个节点"。</p>
 */
import type {CSSProperties} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import type {ChatInputContextUsageSlotProps} from '../../types/chatInputSlots';

defineOptions({ inheritAttrs: false });

const props = defineProps<ChatInputContextUsageSlotProps & { tooltipId?: string; tooltipStyle?: CSSProperties }>();

/**
 * 悬浮浮层的显示状态**不在本组件**：触发区是外层容器（28px 高）的、归 `ChatInputArea` 所有，
 * 这里只按 `tooltipVisible` 渲染。把 mouseenter/mouseleave 搬进来会让触发区缩到 18×18 图标上，
 * 是行为漂移（见类型注释）。
 */
</script>

<template>
  <svg
    data-slot="context-usage"
    class="w-[18px] h-[18px] shrink-0 -rotate-90 -translate-y-[0.5px]"
    viewBox="0 0 16 16"
    aria-hidden="true"
  >
    <!-- 未占用底轨：浅色模式为浅白灰，深色模式为深灰 -->
    <circle
      cx="8" cy="8" r="6" fill="none" stroke-width="2.3"
      class="stroke-lx-border dark:stroke-lx-border-strong/60"
    />
    <!-- 已占用进度：浅色模式为黑色，深色模式为白色；未采集时 dash 为 0，只留底轨 -->
    <circle
      cx="8" cy="8" r="6" fill="none" stroke-width="2.3" stroke-linecap="round"
      class="stroke-lx-border-strong dark:stroke-lx-border-faint transition-[stroke-dasharray] duration-500"
      :class="props.hasUsage ? '' : 'opacity-40'"
      :stroke-dasharray="props.contextRingDash"
    />
  </svg>
  <Teleport to="body" :disabled="!props.tooltipStyle">
  <SlotOutlet name="conversation.input.popoverShell" kind="hoc" entry-key="usageTip" :owner="{ kind: 'usageTip' }">
  <Transition
    enter-active-class="transition duration-150 ease-out"
    enter-from-class="opacity-0 translate-y-1"
    enter-to-class="opacity-100 translate-y-0"
    leave-active-class="transition duration-100 ease-in"
    leave-from-class="opacity-100 translate-y-0"
    leave-to-class="opacity-0 translate-y-1"
  >
    <div
      v-if="props.tooltipVisible"
      :id="props.tooltipId"
      role="tooltip"
      data-slot="chat-input-usage-tip"
      :style="[
        props.tooltipStyle ?? {},
        { backdropFilter: 'var(--lx-material-popover-backdrop, blur(12px))', WebkitBackdropFilter: 'var(--lx-material-popover-backdrop, blur(12px))' },
      ]"
      :class="props.tooltipStyle ? 'fixed -translate-x-1/2' : 'absolute bottom-full left-1/2 -translate-x-1/2 mb-2'"
      class="pointer-events-none whitespace-nowrap rounded-lg border px-2.5 py-1.5 shadow-[var(--lx-material-popover-elevation)] z-50 bg-lx-popover-surface border-lx-border-subtle text-lx-primary text-xs"
    >
      {{ props.contextUsageTip }}
    </div>
  </Transition>
  </SlotOutlet>
  </Teleport>
</template>
