import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {nextTick, reactive} from 'vue';
import {cleanupMutantTemp, type MutationTable, readMutantSource, readMutationFlag} from './support/mutantSource';

const requireCjs = createRequire(import.meta.url);
/** 真实 SFC 挂载 harness（内存 renderer + 唯一 stub 清单）。 */
const harness = requireCjs('./support/chatProcessHarness.cjs') as {
  componentFromSrc: (relative: string, options?: Record<string, unknown>) => unknown;
  mountComponent: (t: unknown, component: unknown, props: Record<string, unknown>,
    options?: Record<string, unknown>) => MemoryNode;
  findAll: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode[];
};

interface MemoryNode {
  tag: string;
  text: string;
  props: Record<string, unknown>;
  children: MemoryNode[];
}

/**
 * 工具行入场动画「一次发放」契约。
 *
 * <p>缺陷现场：虚拟滚动（过程行 ≥ 30）会把滚出视口的工具行卸载、滚回视口再挂一个全新实例。
 * 入场判据若按「轮次还在跑 + 不是初始行」推导，重挂载就会重播 `0fr → 1fr` 的 420ms 行高展开：
 * 首帧行高塌陷被 `useVirtualScroll.measure` 量进行高缓存，还会逐帧推动锚点补偿，表现为滚动时
 * 行被从底部裁切、列表漂移。因此入场动画按行 id 发放一次，重挂载静默以完整行高进入。</p>
 *
 * <p>变异自检：`--mutation=remount-replays-entrance`（判据退回按轮次推导，行可无限次领取）、
 * `--mutation=initial-rows-animate`（初始行不预先登记，随外层展开的既有行也叠动画）、
 * `--mutation=turn-finished-animates`（不看轮次是否仍在跑，历史段展开也在播动画）。</p>
 */

/** 被测源文件（相对前端根目录，供变异加载器读）。 */
const PROCESS_DETAILS = 'src/components/chat/ProcessDetails.vue';
/** 同一个文件相对 `src/` 的路径（供 harness 挂载）。 */
const PROCESS_DETAILS_MODULE = 'components/chat/ProcessDetails.vue';

const MUTATIONS: MutationTable = {
  // 注回原缺陷：不登记已领过的行 → 每次重挂载都重播入场动画
  'remount-replays-entrance': source => {
    const normalized = source.replace(/\r\n/g, '\n');
    const anchor = '  if (entranceClaimedRowIds.has(id)) return false;\n'
      + '  entranceClaimedRowIds.add(id);\n'
      + '  return props.isRunningTurn;';
    assert.ok(normalized.includes(anchor), '补丁锚点失效：找不到入场领取函数体');
    return normalized.replace(anchor, '  return props.isRunningTurn && !entranceClaimedRowIds.has(id);');
  },
  // 注回缺陷：初始行不预先登记 → 随外层过程段一起展开的既有行也叠入场动画
  'initial-rows-animate': source => {
    const normalized = source.replace(/\r\n/g, '\n');
    const anchor = 'const entranceClaimedRowIds = new Set(props.items.map(item => item.id));';
    assert.ok(normalized.includes(anchor), '补丁锚点失效：找不到入场领取表的初始登记');
    return normalized.replace(anchor, 'const entranceClaimedRowIds = new Set<string>();');
  },
  // 注回缺陷：不看轮次是否仍在跑 → 已收尾的历史段展开也在播动画
  'turn-finished-animates': source => {
    const normalized = source.replace(/\r\n/g, '\n');
    const anchor = '  return props.isRunningTurn;';
    assert.ok(normalized.includes(anchor), '补丁锚点失效：找不到入场领取的轮次判据');
    return normalized.replace(anchor, '  return true;');
  },
};

const mutation = readMutationFlag();

test.after(() => {
  cleanupMutantTemp();
});

test('变异名必须在变异表内（防止变异静默失效）', () => {
  if (!mutation) return;
  assert.ok(MUTATIONS[mutation], `未知变异: ${mutation}`);
});

/** 造一条普通工具行过程项。 */
function toolRow(id: string, path: string, order: number) {
  return {id, type: 'tool', order, tool: {id, toolName: 'read_file', order, status: 'success', args: {path}}};
}

/**
 * 挂载真实 `ProcessDetails`（过程段展开后那一层编排），源码按当前变异重写。
 *
 * @param t 用例上下文
 * @param items 过程项（响应式数组，供用例模拟流式追加与虚拟滚动卸载）
 * @param isRunningTurn 轮次是否仍在运行
 * @returns 内存根节点
 */
function mountDetails(t: unknown, items: unknown[], isRunningTurn = true): MemoryNode {
  const component = harness.componentFromSrc(PROCESS_DETAILS_MODULE, {
    compileId: 'tool-row-entrance-claim',
    sourceOverrides: [{
      test: /ProcessDetails\.vue$/,
      source: readMutantSource(PROCESS_DETAILS, mutation, MUTATIONS),
    }],
  });
  return harness.mountComponent(t, component, {
    items, isDark: true, sessionId: '7', messageIsSuspended: false, isRunningTurn,
  }, {raf: true});
}

/** 当前渲染出的工具行节点（按出现顺序）。 */
const toolRows = (root: MemoryNode): MemoryNode[] =>
  harness.findAll(root, node => node.props['data-slot'] === 'process-tool');

/** 每行的入场动画标记：`'true'` 表示这次挂载会播入场动画。 */
const liveFlags = (root: MemoryNode): unknown[] => toolRows(root).map(row => row.props['data-tool-live']);

test('初始就存在的工具行不播入场动画（随外层过程段一起展开）', async t => {
  const items = reactive([toolRow('run-1', 'a.md', 0), toolRow('run-2', 'b.md', 1)]);
  const root = mountDetails(t, items);
  await nextTick();

  assert.deepEqual(liveFlags(root), [undefined, undefined],
    '展开时已经存在的行只跟着外层展开，不得再叠一层 0fr → 1fr 的行高动画');
});

test('流式新到达的工具行首次挂载领到入场动画', async t => {
  const items = reactive([toolRow('run-1', 'a.md', 0)]);
  const root = mountDetails(t, items);
  await nextTick();

  items.push(toolRow('run-2', 'b.md', 1));
  await nextTick();

  assert.deepEqual(liveFlags(root), [undefined, 'true'], '过程段展开后新到的行才播入场动画，既有行不受影响');
});

test('同一行 id 卸载重挂载（虚拟滚动滚出再滚回）不再重播入场动画', async t => {
  const items = reactive([toolRow('run-1', 'a.md', 0)]);
  const root = mountDetails(t, items);
  await nextTick();

  const streamed = toolRow('run-2', 'b.md', 1);
  items.push(streamed);
  await nextTick();
  const firstMount = toolRows(root)[1]!;
  assert.equal(firstMount.props['data-tool-live'], 'true', '首次挂载领到入场动画');

  // 虚拟滚动：滚出视口的行被卸载，滚回视口时同 id 的全新实例挂载。
  items.splice(1, 1);
  await nextTick();
  assert.equal(toolRows(root).length, 1, '滚出视口的行应被卸载');
  items.push(streamed);
  await nextTick();

  const remounted = toolRows(root)[1]!;
  assert.notEqual(remounted, firstMount, '重挂载必须是全新的 renderer 实例（否则本用例没测到重挂载）');
  assert.equal(remounted.props['data-tool-live'], undefined,
    '重挂载不得重播入场展开：首帧塌陷的行高会被量进行高缓存，并逐帧推动滚动锚点');

  // 动画发放按行 id 记账，不是「整段只发一次」。
  items.push(toolRow('run-3', 'c.md', 2));
  await nextTick();
  assert.equal(toolRows(root)[2]!.props['data-tool-live'], 'true', '之后新到的行仍领得到入场动画');
});

test('轮次已结束时首次挂载的行不播入场动画', async t => {
  const items = reactive([toolRow('run-1', 'a.md', 0)]);
  const root = mountDetails(t, items, false);
  await nextTick();

  items.push(toolRow('run-2', 'b.md', 1));
  await nextTick();

  assert.deepEqual(liveFlags(root), [undefined, undefined], '历史消息展开是在读记录，不得再给行播入场动画');
});

test('入场动画播完即摘掉 data-tool-live，不留常驻 will-change', async t => {
  const items = reactive([toolRow('run-1', 'a.md', 0)]);
  const root = mountDetails(t, items);
  await nextTick();

  items.push(toolRow('run-2', 'b.md', 1));
  await nextTick();
  const row = toolRows(root)[1]!;
  assert.equal(row.props['data-tool-live'], 'true');

  const onAnimationend = row.props['onAnimationend'];
  assert.equal(typeof onAnimationend, 'function', '入场行必须挂 animationend 处理，否则标记只增不减');
  (onAnimationend as (event: unknown) => void)({target: row, currentTarget: row});
  await nextTick();

  assert.equal(toolRows(root)[1]!.props['data-tool-live'], undefined,
    '动画结束后必须摘掉 data-tool-live，别让 will-change 常驻在每一行上');
});
