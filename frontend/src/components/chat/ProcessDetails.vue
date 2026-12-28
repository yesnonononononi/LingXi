<script setup lang="ts">
/**
 * 过程段详情编排层。
 *
 * <p>职责只剩两件：① 建一个覆盖本段所有思考步骤的贴底 API；② 按注册表把每个过程项分发到对应
 * renderer（`:key="item.id"` 保持实例身份，折叠态与复制反馈都依赖它）。</p>
 *
 * <p>拆分契约：renderer 的根元素就是原来那一层元素、class 逐字复制，故 `data-testid` 与 DOM
 * 嵌套层级与拆分前等价（由 `tests/processDetailsSplit.test.cjs` 断言）。</p>
 */
import {type Component, computed, inject} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import type {ChatMessage} from '../../types/chat';
import {CHAT_MESSAGE_SLOTS_KEY} from '../../types/chatMessageSlots';
import type {ImageProcessItem} from '../../utils/readImageTools';
import {useStreamStickyScroll} from '../../composables/useStreamStickyScroll';
import type {ProcessRendererSpec, RendererContext, ThinkingScrollApi} from './process/processRenderers';
import {resolveRenderer} from './process/processRenderers';

const props = defineProps<{
  items: ImageProcessItem[];
  isDark: boolean;
  sessionId?: string | number;
  /** 消息上的权威编辑记录（工具行 diff 统计的最后一路数据源）。 */
  fileEdits?: ChatMessage['fileEdits'];
  /** 消息原始完成标记：`false` 才允许「运行中的思考默认展开」。 */
  isMessageComplete?: boolean;
  messageIsSuspended: boolean;
  /** 轮次是否仍在运行（`turn.status === 'RUNNING'`，无 turn 时取 `isComplete !== true`）。 */
  isRunningTurn: boolean;
}>();

const findSteps = () => props.items.flatMap(item => item.step ? [item.step] : []);

const isRunningThought = (id: string): boolean => findSteps()
  .some(step => String(step.id) === id && step.status === 'running');

const isLiveThought = (id: string): boolean =>
  !props.messageIsSuspended && props.isRunningTurn && isRunningThought(id);

// 思考内容展开框的流式贴底：判定规则与实现见 composables/useStreamStickyScroll.ts。
// 指纹覆盖**全部**思考步骤以及轮次运行/挂起态 —— ① 只盯「当前 running 的那一段」会漏：上一段
// 没收到完成通知时会一直占着 running，新一段增量就再也触发不了贴底；② 状态切到完成/挂起时即使
// 文本长度不再变化，也必须立即触发刷新以释放流式最小高度底线。
// 因此它必须留在编排层（只看得到自己那一步的 renderer 无法覆盖整段）。
const streamScroll = useStreamStickyScroll({
  streamSignature: () => {
    const steps = findSteps();
    if (!steps.length) return '';
    const livePrefix = `${props.isRunningTurn ? 1 : 0}:${props.messageIsSuspended ? 1 : 0}|`;
    return livePrefix + steps.map(step => `${step.id}:${step.status}:${step.content?.length ?? 0}`).join('|');
  },
  boxIds: () => findSteps().map(step => String(step.id)),
  // 只有还在跑的思考才从贴底开始：已定型的思考一旦展开，应当从头读，
  // 也不能被别处的增量顶到底部。
  shouldStickOnMount: isRunningThought,
  lockMinHeight: isLiveThought,
  observeContentResize: true,
});

/** 下推给思考 renderer 的贴底 API（形状即 `StreamStickyScroll`）。 */
const scroll: ThinkingScrollApi = {
  setBoxRef: streamScroll.setBoxRef,
  handleScroll: streamScroll.handleScroll,
  isFollowing: streamScroll.isFollowing,
  scrollToBottom: streamScroll.scrollToBottom,
  pauseFollowing: streamScroll.pauseFollowing,
};

const context = computed<RendererContext>(() => ({
  isDark: props.isDark,
  sessionId: props.sessionId,
  fileEdits: props.fileEdits,
  // 编排层只在可见时挂载（父级 `v-if="visible && expanded"`），故恒为 true。
  visible: true,
}));

const slotOverrides = inject(CHAT_MESSAGE_SLOTS_KEY, undefined);

const resolveSlotComponent = (spec: ProcessRendererSpec): Component => {
  if (spec.name === 'thought' && slotOverrides?.processThought) return slotOverrides.processThought;
  if (spec.name === 'tool' && slotOverrides?.processTool) return slotOverrides.processTool;
  return spec.component;
};

const resolveSlotName = (specName: ProcessRendererSpec['name']): string | undefined => {
  if (specName === 'thought') return 'conversation.process.thought';
  if (specName === 'tool') return 'conversation.process.tool';
  return undefined;
};

/** 一行的渲染描述：renderer 组件 + 该 renderer 真正读取的窄 props（显式白名单）。 */
interface ProcessRow {
  key: string;
  spec: ProcessRendererSpec;
  slotName?: string;
  component: Component;
  props: Record<string, unknown>;
}

/**
 * 首次挂载时已存在的行随外层过程段一起展开，不再叠加入场动画，
 * 避免与外层 CollapseTransition 的高度测量互相打架导致内部行向上挤压。
 */
const initialRowKeys = new Set(props.items.map(item => item.id));

/** 按 renderer 类型组装 props：只给对应 renderer 真正读的字段，禁止整包透传上下文。 */
function buildRowProps(spec: ProcessRendererSpec, item: ImageProcessItem): Record<string, unknown> {
  switch (spec.name) {
    case 'thought':
      return {
        item,
        isDark: props.isDark,
        isRunningTurn: props.isRunningTurn,
        isMessageComplete: props.isMessageComplete,
        messageIsSuspended: props.messageIsSuspended,
        scroll,
      };
    case 'image_group':
      return { item, isDark: props.isDark, sessionId: props.sessionId };
    case 'tool':
      return {
        item,
        isDark: props.isDark,
        sessionId: props.sessionId,
        fileEdits: props.fileEdits,
        isRunningTurn: props.isRunningTurn,
        animateEntrance: props.isRunningTurn && !initialRowKeys.has(item.id),
        ...(spec.matched !== undefined ? {matched: spec.matched} : {}),
      };
    default:
      return { item };
  }
}

const rows = computed<ProcessRow[]>(() => props.items.map(item => {
  const spec = resolveRenderer(item, context.value);
  return {
    key: item.id,
    spec,
    slotName: resolveSlotName(spec.name),
    component: resolveSlotComponent(spec),
    props: buildRowProps(spec, item),
  };
}));
</script>

<template>
<div class="space-y-1">
  <template v-for="row in rows" :key="row.key">
    <SlotOutlet v-if="row.slotName" :name="row.slotName" kind="single" :owner="row.props">
      <component :is="row.component" v-bind="row.props" />
    </SlotOutlet>
    <component v-else :is="row.component" v-bind="row.props" />
  </template>
</div>
</template>
