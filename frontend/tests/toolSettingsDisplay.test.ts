import test from 'node:test';
import assert from 'node:assert/strict';
import {resolve} from 'node:path';
import {pathToFileURL} from 'node:url';
import type {App} from 'vue';
import {createRenderer, h, nextTick, reactive} from 'vue';
import {AgentAPI} from '../src/services/agent';
import {ToolAPI} from '../src/services/tool';
import {ModelAPI} from '../src/services/model';
import {AgentToolName} from '../src/utils/toolNames';
import {resolveToolGroups, toggleGroupSelection} from '../src/utils/toolGroups';
import {setPreference, t as translate} from '../src/i18n';
import {frontendRoot, compileVueModule} from './helpers/sfcModule';

interface Node {
  tag: string; text: string; props: Record<string, any>; children: Node[]; parent: Node | null;
  addEventListener: (...args: any[]) => void;
  classList: { add: (...names: string[]) => void; remove: (...names: string[]) => void; contains: (name: string) => boolean };
  options: Node[];
  /** `<Transition>` 的折叠钩子会读写 dataset / style / scrollHeight，缺一项就在挂载期抛错。 */
  dataset: Record<string, string | undefined>;
  style: Record<string, string | undefined>;
  scrollHeight: number;
  offsetHeight: number;
}
/**
 * 合成节点的 classList。
 *
 * <p>为什么必须有：`dd853da` 把四处弹窗收敛到 LxModal 后，弹窗内容被 `<Transition>` 包了一层，
 * 而 Transition 的入场钩子（@vue/runtime-dom runtime-dom.cjs 的 addTransitionClass）会执行
 * {@code el.classList.add(cls)}。真实 DOM 元素天然有这个属性，合成节点没有 ⇒ 钩子抛
 * `TypeError: Cannot read properties of undefined (reading 'add')`，mountElement 中途失败，
 * 子树根本没挂上 —— 表现为「断言找不到元素」，看起来像组件把内容吃掉，实则桩不足。</p>
 */
const makeClassList = () => {
  const names = new Set<string>();
  return {
    add: (...list: string[]) => list.forEach(name => names.add(name)),
    remove: (...list: string[]) => list.forEach(name => names.delete(name)),
    contains: (name: string) => names.has(name),
  };
};
/**
 * 合成节点。
 *
 * <p>{@code dataset} / {@code style} / {@code scrollHeight} 是 `CollapseTransition` 折叠钩子的最小依赖：
 * 组标题展开时会走 beforeEnter/enter，钩子读 `elem.dataset.oldPaddingTop` 与 `elem.scrollHeight`。
 * 缺这几项时钩子抛 TypeError，Vue 只打一条 "Unhandled error during execution of transition hook"，
 * 子树根本没挂上 —— 表现为「点了展开但内容不出现」，看起来像组件把内容吃掉，实则桩不足。</p>
 */
const node = (tag: string, text = ''): Node => ({ tag, text, props: {}, children: [], parent: null, addEventListener() {},
  classList: makeClassList(), dataset: {}, style: {}, scrollHeight: 0, offsetHeight: 0,
  get options() { return this.children.filter(child => child.tag === 'option'); } });
const text = (value: Node): string => value.tag === '#comment' ? '' : value.text + value.children.map(text).join('');
function find(value: Node, predicate: (item: Node) => boolean): Node | undefined {
  if (predicate(value)) return value;
  for (const child of value.children) { const result = find(child, predicate); if (result) return result; }
}
/** 深度优先收集全部命中节点：分组下拉条有多个，`find` 只取第一个。 */
function findAll(value: Node, predicate: (item: Node) => boolean, found: Node[] = []): Node[] {
  if (predicate(value)) found.push(value);
  for (const child of value.children) findAll(child, predicate, found);
  return found;
}
async function settle() { await new Promise(resolve => setImmediate(resolve)); await nextTick(); }
let activeApp: App | null = null;

async function mount(context: test.TestContext, path: string, props: Record<string, unknown>) {
  const componentPath = resolve(frontendRoot, 'src', path);
  const temporary = compileVueModule(componentPath, context);
  const renderer = createRenderer<Node, Node>({
    createElement: tag => node(tag), createText: value => node('#text', value), createComment: value => node('#comment', value),
    setText: (item, value) => { item.text = value; }, setElementText: (item, value) => { item.text = value; item.children = []; },
    parentNode: item => item.parent, nextSibling: item => item.parent?.children[item.parent.children.indexOf(item) + 1] ?? null,
    patchProp: (item, key, _old, value) => { item.props[key] = value; Object.assign(item, { [key]: value }); },
    insert: (item, parent, anchor = null) => {
      if (item.parent) item.parent.children.splice(item.parent.children.indexOf(item), 1);
      item.parent = parent; const index = anchor ? parent.children.indexOf(anchor) : -1;
      if (index < 0) parent.children.push(item); else parent.children.splice(index, 0, item);
    },
    remove: item => { if (item.parent) item.parent.children.splice(item.parent.children.indexOf(item), 1); item.parent = null; },
    // DropUpSelect 用 Teleport to="body" 建浮层。提供 querySelector 让它挂到根节点上，
    // 否则 Vue 会告警 "Current renderer does not support string target for Teleports"
    // 并丢弃浮层内容（对被测断言无影响，但告警会淹没真实失败）。
    querySelector: () => root,
    // 模板里全静态的子树会被编译器提升成 static vnode（如工具分组内的纯样式容器），
    // 挂载时走 hostInsertStaticContent。桩缺它会以
    // "hostInsertStaticContent is not a function" 抛在异步阶段，表现为测试结束后才报错。
    insertStaticContent: (content: string, parent: Node, anchor: Node | null) => {
      const first = node('#static', content);
      first.parent = parent;
      const index = anchor ? parent.children.indexOf(anchor) : -1;
      if (index < 0) parent.children.push(first); else parent.children.splice(index, 0, first);
      return [first, first];
    },
  });
  const component = (await import(pathToFileURL(temporary).href)).default;
  const state = reactive({ ...props, isOpen: false });
  const root = node('root'); const app = renderer.createApp({ render: () => h(component, state) });
  activeApp = app; app.mount(root); state.isOpen = true;
  await settle(); return root;
}

/**
 * 零时长的 computed style。
 *
 * <p>Transition 结束判定（runtime-dom 的 getTransitionInfo）会读 `transitionDelay` 等四个属性；
 * 返回空串即可判定「无过渡」，钩子立刻收尾。桩缺这一项时 `<Transition>` 会以
 * `ReferenceError: window is not defined / getComputedStyle is not a function` 打断挂载。</p>
 */
const ZERO_TRANSITION_STYLE: Record<string, string> = {
  transitionDelay: '', transitionDuration: '', animationDelay: '', animationDuration: '',
};

function prepare(context: test.TestContext) {
  const previousGlobals = new Map<string, PropertyDescriptor | undefined>();
  /**
   * 环境桩。
   *
   * <p>材料到「真实子组件的最小 DOM 面」：被测组件会引入 DropUpSelect.vue
   * （{@code AgentsTab.vue:4} 的模型下拉），它在 onMounted 里注册 window/document 的
   * resize、scroll、mousedown、keydown 监听，计算定位时读 innerWidth/innerHeight；
   * 而 useTheme 在模块加载期就会写 {@code document.documentElement} 与 {@code document.body} 的
   * classList。桩缺一项就会在挂载期抛 TypeError，看起来像组件缺陷，实则是桩不足。</p>
   */
  for (const [key, value] of Object.entries({
    document: {
      activeElement: null,
      body: { classList: { toggle() {}, add() {}, remove() {} }, appendChild() {}, removeChild() {} },
      documentElement: { classList: { toggle() {}, add() {}, remove() {} }, dataset: {}, style: {} },
      addEventListener() {}, removeEventListener() {},
      createElement() { return { style: {}, setAttribute() {}, appendChild() {} }; },
      querySelector() { return null; },
    },
    window: {
      setTimeout, clearTimeout,
      addEventListener() {}, removeEventListener() {},
      innerWidth: 1280, innerHeight: 800,
      // Transition 结束判定读 window.getComputedStyle；缺它会以 ReferenceError 打断挂载。
      getComputedStyle() { return ZERO_TRANSITION_STYLE; },
      requestAnimationFrame: (cb: (time: number) => void) => setTimeout(() => cb(0), 0),
      cancelAnimationFrame: (id: any) => clearTimeout(id),
    },
    // Transition 的入场走 nextFrame（双 rAF），裸全局缺它会 ReferenceError。
    requestAnimationFrame: (cb: (time: number) => void) => setTimeout(() => cb(0), 0),
    cancelAnimationFrame: (id: any) => clearTimeout(id),
    Document: class {}, ShadowRoot: class {},
  })) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, key);
    previousGlobals.set(key, previous);
    Object.defineProperty(globalThis, key, { value, configurable: true });
  }
  context.after(async () => {
    activeApp?.unmount(); activeApp = null;
    // 折叠过渡的 rAF / 结束计时器由 window.requestAnimationFrame → setTimeout 驱动，卸载后仍在队列里。
    // 必须等它们跑完再还原全局，否则钩子在测试结束后访问 window 会抛 "window is not defined"，
    // 表现得像整份用例文件失败（实际断言早已通过）。
    await new Promise(resolve => setTimeout(resolve, 350));
    for (const [key, previous] of previousGlobals) {
      if (previous) Object.defineProperty(globalThis, key, previous); else Reflect.deleteProperty(globalThis, key);
    }
  });
  setPreference('zh-CN');
  const agent = { id: '9', name: '测试助手', modelId: '7', prompt: '认真回答', toolList: [AgentToolName.ExecuteCommand, AgentToolName.ReadFile] };
  context.mock.method(AgentAPI, 'list', async () => ({ code: 1, data: { records: [agent], total: 1 } }));
  context.mock.method(AgentAPI, 'findById', async () => ({ code: 1, data: agent }));
  context.mock.method(ModelAPI, 'list', async () => ({ code: 1, data: { records: [{ id: '7', modelName: '测试模型' }] } }));
  context.mock.method(ToolAPI, 'list', async () => ({ code: 1, data: [
    { name: AgentToolName.ExecuteCommand, readOnly: false, category: 'command' },
    { name: AgentToolName.ReadSkill, readOnly: true, category: 'skill' },
    { name: AgentToolName.ReadFile, readOnly: true, category: 'file-system' },
    { name: AgentToolName.SearchWiki, readOnly: true, category: 'memory-wiki' },
  ] }));
  return context.mock.method(AgentAPI, 'update', async () => ({ code: 1 }));
}

for (const mode of ['settings', 'team'] as const) {
  test(`${mode} 实际组件：工具名映射显示，选中和保存仍使用原始标识`, async context => {
    const update = prepare(context);
    const root = await mount(context, mode === 'settings' ? 'views/settings/tabs/AgentsTab.vue' : 'components/chat/TeamModal.vue',
      { isDark: true, isOpen: true, models: [{ id: '7', modelName: '测试模型' }] });
    // 卡片不再展示已分配工具，工具名映射的断言统一由下方编辑面板的分配网格承担
    if (mode === 'team') assert.ok(find(root, item => item.props.title === '执行命令、读取文件'), '工具数量悬浮提示也必须映射完整名');
    const edit = find(root, item => item.tag === 'button' && item.props.title === translate(mode === 'settings' ? 'settings.agents.editAction' : 'chat.team.editAgentTip'));
    assert.ok(edit); await edit.props.onClick({ stopPropagation() {} }); await settle();
    if (mode === 'settings') {
      const prompt = find(root, item => item.tag === 'textarea');
      assert.ok(prompt, '编辑智能体时应显示提示词输入框');
      assert.match(String(prompt.props.class), /(?:^|\s)resize-y(?:\s|$)/, '提示词输入框应允许用户纵向拖拽调节高度');
    }
    // 工具分配面板的分组默认全部收起（见 ToolAssignGrid 的 openCodes 初值），
    // 先逐个展开组标题，工具行才在 DOM 里 —— 收起态只显示组名与已选计数。
    // 判据：组标题是 ToolAssignGrid 里 `<section>` 的第一行下拉条 —— 别把弹窗里其它 role=button 的块算进来。
    const groupHeaders = findAll(root, item => item.tag === 'div' && item.props.role === 'button'
      && item.parent?.tag === 'section');
    assert.ok(groupHeaders.length > 0, '编辑面板应渲染工具分组下拉条');
    for (const header of groupHeaders) {
      header.props.onClick();
    }
    await settle();
    // 展开是否生效由下面的工具名断言承担：收起态 DOM 里没有任何工具行。
    assert.ok(text(root).includes('执行命令')); assert.ok(text(root).includes('读取技能'));
    assert.ok(text(root).includes('读取文件')); assert.ok(text(root).includes('检索项目记忆'));
    // 分组标题按后端下发的判别码分段，工具不再平铺成一个列表
    assert.ok(text(root).includes(translate('toolCategory.command')), '应有「终端命令」分组标题');
    assert.ok(text(root).includes(translate('toolCategory.fileSystem')), '应有「文件系统」分组标题');
    assert.ok(text(root).includes(translate('toolCategory.selectGroup')), '组标题应有组级全选按钮');
    for (const name of [AgentToolName.ExecuteCommand, AgentToolName.ReadSkill]) assert.ok(!text(root).includes(name));
    const option = find(root, item => item.tag === 'div' && typeof item.props.onClick === 'function' && text(item).includes('读取技能') && !text(item).includes('执行命令') && find(item, child => child.tag === 'input' && child.props.type === 'checkbox') !== undefined);
    assert.ok(option); option.props.onClick(); await nextTick();
    const selected = find(option, item => item.tag === 'input' && item.props.type === 'checkbox');
    assert.equal(selected?.props.checked, true);
    const save = find(root, item => item.tag === 'button' && text(item).trim() === translate('common.save'));
    assert.ok(save); await save.props.onClick(); await settle();
    assert.equal(update.mock.callCount(), 1);
    assert.deepEqual(update.mock.calls[0]?.arguments[0].toolList, [AgentToolName.ExecuteCommand, AgentToolName.ReadFile, AgentToolName.ReadSkill]);
  });
}

test('工具分组：未知判别码并入「其它」组，组级勾选只影响本组', () => {
  setPreference('zh-CN');
  const groups = resolveToolGroups([
    { name: AgentToolName.ReadFile, category: 'file-system' },
    { name: AgentToolName.EditFile, category: 'file-system' },
    { name: AgentToolName.ExecuteCommand, category: 'command' },
    { name: 'mcp_browser_click' },
  ]);
  assert.deepEqual(groups.map(group => group.code), ['file-system', 'command', 'other']);
  assert.deepEqual(groups[0]?.tools.map(tool => tool.name), [AgentToolName.ReadFile, AgentToolName.EditFile]);
  assert.equal(groups[2]?.label, translate('toolCategory.other'));

  const files = groups[0]!;
  assert.deepEqual(toggleGroupSelection(files, [AgentToolName.ReadFile]),
    [AgentToolName.ReadFile, AgentToolName.EditFile], '补齐本组缺失项');
  assert.deepEqual(toggleGroupSelection(files, [AgentToolName.ReadFile, AgentToolName.EditFile, AgentToolName.ReadSkill]),
    [AgentToolName.ReadSkill], '已全选则整组取消，不动其它组');
});
