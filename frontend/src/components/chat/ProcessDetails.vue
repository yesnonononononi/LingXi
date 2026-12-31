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
import {type Component, computed, inject, ref, watch} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import type {ChatMessage} from '../../types/chat';
import {CHAT_MESSAGE_SLOTS_KEY} from '../../types/chatMessageSlots';
import type {ImageProcessItem} from '../../utils/readImageTools';
import {useStreamStickyScroll} from '../../composables/useStreamStickyScroll';
import VirtualList from '../common/VirtualList.vue';
import type {ProcessRendererSpec, RendererContext, ThinkingScrollApi} from './process/processRenderers';
import {resolveRenderer} from './process/processRenderers';

/** 过程行达到该数量后启用公共 VirtualList 窗口化，避免大列表展开首帧同步挂载全部行造成掉帧。 */
const PROCESS_VIRTUALIZE_THRESHOLD = 30;
/** 与 `space-y-1` 对齐的虚拟行距（px）。 */
const PROCESS_ROW_GAP_PX = 4;
/** 未测过程行的兜底高度（px，单行摘要高）。 */
const PROCESS_FALLBACK_ROW_HEIGHT_PX = 28;
/** 过程滚动框视口上下缓冲高度（px）。 */
const PROCESS_OVERSCAN_PX = 240;
/** 过程滚动框 `max-h-[min(480px,70dvh)]` 的首帧估算高度（px）。 */
const PROCESS_INITIAL_VIEW_HEIGHT_PX = 480;

const props = withDefaults(defineProps<{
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
  /** 外部滚动容器（由 ChatProcessSegment 的 detailsBox 传入，用于大列表虚拟滚动）。 */
  scrollContainer?: HTMLElement | null;
  /** 外部滚动容器当前是否处于贴底跟随态。 */
  followBottom?: boolean;
}>(), {
  followBottom: true,
});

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
 * 入场动画领取表：一条工具行的入场动画在它自己的生命周期里只发一次。
 *
 * <p>谁置位：工具行 renderer 挂载时调用 {@link claimToolRowEntrance}，以及数据到达帧结束时由本文件的
 * post 钩子把已到达的行一次性过账；谁清除：只随本过程段实例销毁。
 * 初始就存在的行预先登记 —— 它们随外层过程段一起展开，再叠入场动画会与外层 CollapseTransition
 * 的高度测量互相打架导致内部行向上挤压。</p>
 */
const entranceClaimedRowIds = new Set(props.items.map(item => item.id));

/**
 * 领取本行的一次入场动画。
 *
 * <p>发放依据是「这条 id 领过没有」，不是「轮次还在不在跑」：过程行超过
 * {@link PROCESS_VIRTUALIZE_THRESHOLD} 后由 VirtualList 卸载离屏行，滚回视口时 renderer 是全新实例。
 * 若按轮次推导判据，重挂载会重播 `0fr → 1fr` 的行高展开：半截行高被虚拟列表量进行高缓存，
 * 还会逐帧推动滚动锚点。领过之后，卸载重挂载一律以完整行高静默进入。</p>
 *
 * <p>用户已上滑看历史（`followBottom === false`）时不发放：新行可能恰好落进底部缓冲区内挂载，
 * 此时的高度动画会把阅读位置与滚动锚点一并抽动。</p>
 *
 * @param id 行 id
 * @returns 首次挂载、轮次仍在跑且用户仍在贴底跟随时为 true
 */
const claimToolRowEntrance = (id: string): boolean => {
  if (entranceClaimedRowIds.has(id)) return false;
  entranceClaimedRowIds.add(id);
  return props.isRunningTurn && props.followBottom;
};

/**
 * 到达即过账：本帧渲染结束后，把已到达的全部行 id 记为已领过。
 *
 * <p>虚拟窗口外的行在到达当帧并不挂载，若不留这笔账，用户后来把视口滚到它们时，
 * 首次挂载会按「首次领取」补播 `0fr → 1fr` 的行高展开 —— 半截行高被量进行高缓存，
 * 并逐帧推动滚动锚点。到达当帧就在视口内的行仍走 renderer 挂载期领取（早于本钩子），
 * 照常播一次入场动画。</p>
 */
watch(
  () => props.items.map(item => item.id).join('|'),
  () => {
    for (const item of props.items) entranceClaimedRowIds.add(item.id);
  },
  {flush: 'post'},
);

/**
 * 托管工具行与思考行的展开状态：虚拟滚动卸载离屏行、再滚回视口时展开态不会丢失。
 */
const expandedRowIds = ref<Set<string>>(new Set());
const setRowExpanded = (id: string, next: boolean): void => {
  const current = expandedRowIds.value;
  if (next === current.has(id)) return;
  const updated = new Set(current);
  if (next) updated.add(id);
  else updated.delete(id);
  expandedRowIds.value = updated;
};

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
        expanded: expandedRowIds.value.has(item.id),
        onToggleExpanded: (next: boolean) => setRowExpanded(item.id, next),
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
        claimEntrance: () => claimToolRowEntrance(item.id),
        expanded: expandedRowIds.value.has(item.id),
        onToggleExpanded: (next: boolean) => setRowExpanded(item.id, next),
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

const virtualListRef = ref<{handleScroll: () => boolean} | null>(null);
const getRowKey = (row: ProcessRow): string => row.key;

defineExpose({
  handleScroll: (): boolean => virtualListRef.value?.handleScroll() ?? false,
});
</script>

<template>
  <VirtualList
    ref="virtualListRef"
    :items="rows"
    :get-key="getRowKey"
    :container="scrollContainer ?? null"
    :follow-bottom="followBottom"
    :row-gap="PROCESS_ROW_GAP_PX"
    :fallback-row-height="PROCESS_FALLBACK_ROW_HEIGHT_PX"
    :overscan="PROCESS_OVERSCAN_PX"
    :min-virtualize-count="PROCESS_VIRTUALIZE_THRESHOLD"
    :initial-view-height="PROCESS_INITIAL_VIEW_HEIGHT_PX"
    list-class="space-y-1"
  >
    <template #default="{ item: row }">
      <SlotOutlet v-if="row.slotName" :name="row.slotName" kind="single" :owner="row.props">
        <component :is="row.component" v-bind="row.props" />
      </SlotOutlet>
      <component v-else :is="row.component" v-bind="row.props" />
    </template>
  </VirtualList>
</template>
