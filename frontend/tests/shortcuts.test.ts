import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createRenderer, defineComponent, nextTick} from 'vue';
import {
    canonicalShortcutText,
    DEFAULT_SHORTCUTS,
    findShortcutConflicts,
    formatShortcutLabel,
    GLOBAL_SHORTCUT_ACTIONS,
    matchesShortcut,
    normalizeShortcutMap,
    SHORTCUT_ACTIONS,
    SHORTCUT_SCOPES,
    shortcutFromEvent,
    validateShortcutText,
} from '../src/utils/shortcuts';
import {
    applyShortcutBindings,
    registerShortcutHandler,
    resetShortcutRuntime,
    runInputShortcut,
    setShortcutFallbackHandler,
    useGlobalShortcuts,
    useShortcuts
} from '../src/composables/useShortcuts';
import {declareShortcut, listShortcuts, pluginShortcutId, resetShortcutRegistry} from '../src/shortcuts/actionRegistry';
import {toSystemShortcutAccelerator} from '../src/shortcuts/systemShortcuts';
import type {PersonalizationVO} from '../src/services/personalization';
import {PersonalizationAPI} from '../src/services/personalization';
import {useToast} from '../src/composables/useToast';

function takeToast(): string | undefined {
  const {toasts, dismiss} = useToast();
  const message = toasts.value[toasts.value.length - 1]?.message;
  for (const item of [...toasts.value]) dismiss(item.id);
  return message;
}
import {usePersonalizationTab} from '../src/views/settings/tabs/usePersonalizationTab';

/** 造一个按键事件：只给出关心的字段，其余按「没按」处理。 */
function press(init: {key: string; ctrlKey?: boolean; metaKey?: boolean; altKey?: boolean; shiftKey?: boolean}) {
  return {ctrlKey: false, metaKey: false, altKey: false, shiftKey: false, ...init};
}

function stubRenderer() {
  return createRenderer<object, object>({
    createElement: () => ({}), createText: () => ({}), createComment: () => ({}),
    setText() {}, setElementText() {}, parentNode: () => null, nextSibling: () => null,
    patchProp() {}, insert() {}, remove() {},
  });
}

test('默认绑定覆盖全部动作，预览面板仍是历史行为 Ctrl+\\', () => {
  assert.deepEqual(Object.keys(DEFAULT_SHORTCUTS).sort(), [...SHORTCUT_ACTIONS].sort());
  assert.equal(DEFAULT_SHORTCUTS.togglePreview, 'Mod+\\');
  assert.equal(DEFAULT_SHORTCUTS.sendMessage, 'Enter');
  assert.equal(DEFAULT_SHORTCUTS.insertNewline, 'Shift+Enter');
  // 跳转定义不能再占 Mod+B：那是侧边栏开关的默认键
  assert.equal(DEFAULT_SHORTCUTS.goToDefinition, 'F12');
  // 全局分发清单必须与 scope 声明一致：漏一个动作，那个键就静默失效
  assert.deepEqual([...GLOBAL_SHORTCUT_ACTIONS].sort(),
    SHORTCUT_ACTIONS.filter(action => SHORTCUT_SCOPES[action] === 'global').sort());
});

test('后端脏数据与老档缺项一律回落默认值', () => {
  assert.deepEqual(normalizeShortcutMap(null), DEFAULT_SHORTCUTS);
  const dirty = normalizeShortcutMap({toggleSidebar: 'Mod', newSession: '不认识的键', togglePreview: 'ctrl+\\'});
  assert.equal(dirty.toggleSidebar, DEFAULT_SHORTCUTS.toggleSidebar);
  assert.equal(dirty.newSession, DEFAULT_SHORTCUTS.newSession);
  assert.equal(dirty.togglePreview, DEFAULT_SHORTCUTS.togglePreview);
});

test('绑定文本归一化：忽略大小写与修饰键顺序', () => {
  assert.equal(canonicalShortcutText('shift+mod+k'), 'Mod+Shift+K');
  assert.equal(canonicalShortcutText('CMD+,'), 'Mod+,');
  assert.equal(canonicalShortcutText('ctrl+alt+b'), 'Mod+Alt+B');
  assert.equal(canonicalShortcutText('space'), 'Space');
  assert.equal(canonicalShortcutText('Mod+'), null);
  assert.equal(canonicalShortcutText('Hyper+K'), null);
});

test('冲突按归一化文本判定', () => {
  assert.deepEqual(findShortcutConflicts(DEFAULT_SHORTCUTS), []);
  // ctrl+b 与默认的 Mod+B 是同一个键，写法不同不该被当成两回事
  const conflicts = findShortcutConflicts({...DEFAULT_SHORTCUTS, newSession: 'ctrl+b'});
  assert.equal(conflicts.length, 1);
  assert.equal(conflicts[0].text, 'Mod+B');
  assert.deepEqual(conflicts[0].actions, ['toggleSidebar', 'newSession']);
});

test('按键匹配精确到修饰键：Shift+Enter 不能触发 Enter 发送', () => {
  assert.equal(matchesShortcut(press({key: 'Enter'}), 'Enter'), true);
  assert.equal(matchesShortcut(press({key: 'Enter', shiftKey: true}), 'Enter'), false);
  assert.equal(matchesShortcut(press({key: 'Enter', shiftKey: true}), 'Shift+Enter'), true);
  assert.equal(matchesShortcut(press({key: 'b', ctrlKey: true}), 'Mod+B'), true);
  assert.equal(matchesShortcut(press({key: 'B', metaKey: true}), 'Mod+B'), true);
  assert.equal(matchesShortcut(press({key: 'b'}), 'Mod+B'), false);
  assert.equal(matchesShortcut(press({key: 'b', ctrlKey: true, altKey: true}), 'Mod+B'), false);
  assert.equal(matchesShortcut(press({key: 'Control', ctrlKey: true}), 'Mod+Control'), false);
});

test('录制按键：只按修饰键不产生组合键，输入法把标点改写成别的字符时按物理位置兜底', () => {
  assert.equal(shortcutFromEvent(press({key: 'Control', ctrlKey: true})), null);
  assert.equal(shortcutFromEvent(press({key: 'Shift', shiftKey: true})), null);
  assert.equal(shortcutFromEvent(press({key: 'b', ctrlKey: true, shiftKey: true})), 'Mod+Shift+B');
  assert.equal(shortcutFromEvent(press({key: ' '})), 'Space');
  // 中文输入法把反斜杠报成 '、'，靠 code 还原，预览面板的 Ctrl+\ 才不会失灵
  assert.equal(matchesShortcut({key: '、', code: 'Backslash', ctrlKey: true}, 'Mod+\\'), true);
  // 字母键不做 code 兜底：输入法处理中的 'Process' 不能被当成 KeyB
  assert.equal(matchesShortcut({key: 'Process', code: 'KeyB', ctrlKey: true}, 'Mod+B'), false);
});

test('非法绑定被拦：普通键必须带 Mod 或 Alt，输入框里的 Enter 例外', () => {
  assert.equal(validateShortcutText('', 'global'), 'empty');
  assert.equal(validateShortcutText('Hyper+K', 'global'), 'unparsable');
  assert.equal(validateShortcutText('B', 'global'), 'needs-modifier');
  assert.equal(validateShortcutText('Shift+B', 'input'), 'needs-modifier');
  assert.equal(validateShortcutText('Enter', 'global'), 'needs-modifier');
  assert.equal(validateShortcutText('Enter', 'input'), null);
  assert.equal(validateShortcutText('Shift+Enter', 'input'), null);
  assert.equal(validateShortcutText('Mod+Enter', 'input'), null);
  // 功能键自带独立语义：不需要修饰键就能录制与匹配
  assert.equal(validateShortcutText('F12', 'global'), null);
  assert.equal(canonicalShortcutText('f12'), 'F12');
  assert.equal(matchesShortcut(press({key: 'F12'}), 'F12'), true);
  assert.equal(matchesShortcut(press({key: 'F12', ctrlKey: true}), 'F12'), false);
});

test('展示文案按平台切换符号', () => {
  assert.equal(formatShortcutLabel('Mod+Shift+B', 'darwin'), '⌘+⇧+B');
  assert.equal(formatShortcutLabel('Mod+Shift+B', 'win32'), 'Ctrl+Shift+B');
  assert.equal(formatShortcutLabel('Mod+\\', 'win32'), 'Ctrl+\\');
  assert.equal(formatShortcutLabel('Enter', 'win32'), 'Enter');
});

/** 在假的 window 上挂载分发器，拿到真实注册的 keydown 监听。 */
function withWindow(run: (listeners: Set<(event: unknown) => void>) => void) {
  const listeners = new Set<(event: unknown) => void>();
  const globalScope = globalThis as unknown as {window?: unknown};
  const previous = globalScope.window;
  globalScope.window = {
    addEventListener: (type: string, handler: (event: unknown) => void) => {
      if (type === 'keydown') listeners.add(handler);
    },
    removeEventListener: (type: string, handler: (event: unknown) => void) => {
      if (type === 'keydown') listeners.delete(handler);
    },
  };
  try {
    run(listeners);
  } finally {
    globalScope.window = previous;
  }
}

function mountDispatcher(handlers: Record<string, () => void>) {
  const app = stubRenderer().createApp(defineComponent({
    setup() { useGlobalShortcuts(() => handlers); return () => null; },
  }));
  app.mount({});
  return app;
}

test('窗口级分发：命中即执行并阻断默认行为，输入框动作不参与分发', () => {
  withWindow(listeners => {
    const calls: string[] = [];
    const app = mountDispatcher({
      toggleSidebar: () => calls.push('sidebar'),
      togglePreview: () => calls.push('preview'),
      toggleSettings: () => calls.push('settings'),
      newSession: () => calls.push('newSession'),
      sendMessage: () => calls.push('send'),
      insertNewline: () => calls.push('newline'),
    });
    assert.equal(listeners.size, 1);
    const dispatch = [...listeners][0];
    const prevented: number[] = [];
    const send = (event: Record<string, unknown>) => dispatch({
      repeat: false, isComposing: false, defaultPrevented: false,
      preventDefault: () => prevented.push(1), ...event,
    });

    applyShortcutBindings(null);
    send(press({key: 'b', ctrlKey: true}));
    send(press({key: '\\', ctrlKey: true}));
    send(press({key: ',', ctrlKey: true}));
    send(press({key: 'n', ctrlKey: true}));
    assert.deepEqual(calls, ['sidebar', 'preview', 'settings', 'newSession']);
    assert.deepEqual(prevented, [1, 1, 1, 1]);

    // 输入框动作绝不能被窗口监听吃掉，否则 Enter 会发送两遍／压根不换行
    send(press({key: 'Enter'}));
    send(press({key: 'Enter', shiftKey: true}));
    assert.equal(calls.length, 4);

    // 长按重复、输入法组合中、已被别人处理过的事件一律跳过
    send({...press({key: 'b', ctrlKey: true}), repeat: true});
    send({...press({key: 'b', ctrlKey: true}), isComposing: true});
    send({...press({key: 'b', ctrlKey: true}), defaultPrevented: true});
    assert.equal(calls.length, 4);
    assert.equal(prevented.length, 4);

    // 设置页保存后覆盖绑定，无需重新挂监听
    applyShortcutBindings({...DEFAULT_SHORTCUTS, toggleSidebar: 'Mod+Shift+M'});
    send(press({key: 'b', ctrlKey: true}));
    assert.equal(calls.length, 4);
    send(press({key: 'm', ctrlKey: true, shiftKey: true}));
    assert.equal(calls.at(-1), 'sidebar');

    // 存进脏数据时两个动作撞同一个键：一次按键只允许触发第一个，不跟着连锁触发
    applyShortcutBindings({...DEFAULT_SHORTCUTS, newSession: 'Mod+B'});
    send(press({key: 'b', ctrlKey: true}));
    assert.deepEqual(calls.slice(-1), ['sidebar']);

    app.unmount();
    assert.equal(listeners.size, 0);
    applyShortcutBindings(null);
  });
});

const stubState = (shortcuts: Record<string, string> | null): PersonalizationVO => ({
  id: '1', title: '', commonAgentName: '', replyStyle: '', customInstruction: '', shortcuts,
});

async function mountTab() {
  let state!: ReturnType<typeof usePersonalizationTab>;
  const app = stubRenderer().createApp(defineComponent({setup() { state = usePersonalizationTab(); return () => null; }}));
  app.mount({});
  await new Promise(resolve => setImmediate(resolve));
  await nextTick();
  return {state, app};
}

test('设置页：快捷键冲突拦住保存，保存成功后运行时绑定立即生效', async t => {
  let stored: PersonalizationVO = stubState(null);
  t.mock.method(PersonalizationAPI, 'current', async () => ({code: 1, data: {...stored}}));
  t.mock.method(PersonalizationAPI, 'replyStyles', async () => ({code: 1, data: [{value: 'DEFAULT', label: '默认', content: ''}]}));
  const update = t.mock.method(PersonalizationAPI, 'update', async payload => {
    stored = {...stored, ...payload} as PersonalizationVO;
    return {code: 1};
  });
  const {state, app} = await mountTab();
  t.after(() => app.unmount());
  assert.deepEqual({...state.draft.shortcuts}, DEFAULT_SHORTCUTS);
  assert.equal(state.dirty.value, false);

  // 用 Ctrl 写法表达同一个键（Mod 在 Windows 上就是 Ctrl）→ 判冲突且不允许保存
  state.draft.shortcuts.newSession = 'ctrl+b';
  assert.equal(state.shortcutsBlocked.value, true);
  assert.equal(state.shortcutConflicts.value.length, 1);
  await state.save();
  assert.equal(update.mock.callCount(), 0);
  assert.ok(takeToast()?.includes('快捷键冲突'));

  // 改成不冲突的键就放行，并把新绑定写进运行时真源
  state.draft.shortcuts.newSession = 'Mod+Shift+O';
  assert.equal(state.shortcutsBlocked.value, false);
  await state.save();
  assert.equal(update.mock.callCount(), 1);
  assert.equal(update.mock.calls[0]?.arguments[0].shortcuts.newSession, 'Mod+Shift+O');
  assert.ok(takeToast());
  assert.equal(useShortcuts().bindings.value.newSession, 'Mod+Shift+O');
  applyShortcutBindings(null);
});

test('输入框的发送判定走配置绑定，不再硬编码 Enter', () => {
  const source = readFileSync(new URL('../src/components/chat/ChatInputArea.vue', import.meta.url), 'utf8');
  assert.match(source, /shortcutRuntime\.matches\('sendMessage', e\)/);
  assert.doesNotMatch(source, /e\.key === 'Enter' && !e\.shiftKey/);
});

test('ChatView 用统一分发器挂/摘窗口监听，按钮提示展示配置后的快捷键', () => {
  const source = readFileSync(new URL('../src/views/chat/ChatView.vue', import.meta.url), 'utf8');
  assert.match(source, /useGlobalShortcuts\(\(\) => \(\{/);
  assert.match(source, /void loadShortcutBindings\(\)/);
  assert.match(source, /:title="togglePreviewPanelTitle"/);
  // 旧的单键专用监听必须彻底下线，否则 Ctrl+\ 会被两条路径各处理一次
  assert.doesNotMatch(source, /handlePreviewShortcutKeydown/);
});

test('插件动作进入同一张注册表，与内置动作共用冲突检测', () => {
  resetShortcutRegistry();
  const actionId = pluginShortcutId('demo', 'reload');
  const dispose = declareShortcut({
    id: actionId, label: '重新加载', owner: 'demo', ownerLabel: 'Demo 插件', defaultKeys: 'Mod+R',
  });
  const declared = listShortcuts().find(descriptor => descriptor.id === actionId);
  assert.equal(declared?.label, '重新加载');
  assert.equal(declared?.ownerLabel, 'Demo 插件');
  assert.equal(declared?.system, false);

  // 插件键撞上宿主的 Mod+B：同一个检测函数一次就能抓到，不靠插件侧自查
  const conflicts = findShortcutConflicts({...DEFAULT_SHORTCUTS, [actionId]: 'ctrl+b'}, listShortcuts());
  assert.equal(conflicts.length, 1);
  assert.deepEqual([...conflicts[0].actions].sort(), [actionId, 'toggleSidebar'].sort());

  dispose();
  assert.equal(listShortcuts().some(descriptor => descriptor.id === actionId), false);
});

test('插件停用期间的绑定原样透传，重新启用即复原用户改过的键', () => {
  resetShortcutRegistry();
  const actionId = pluginShortcutId('demo', 'reload');
  const raw = {...DEFAULT_SHORTCUTS, [actionId]: 'Mod+Shift+R'};

  // 动作未声明：键原样保留（不参与冲突检测与展示，但绝不能丢）
  assert.equal(normalizeShortcutMap(raw, listShortcuts())[actionId], 'Mod+Shift+R');

  const dispose = declareShortcut({id: actionId, label: '重新加载', owner: 'demo', defaultKeys: 'Mod+R'});
  // 声明回来时用户改过的键优先于插件默认值
  assert.equal(normalizeShortcutMap(raw, listShortcuts())[actionId], 'Mod+Shift+R');
  dispose();
  assert.equal(normalizeShortcutMap(raw, listShortcuts())[actionId], 'Mod+Shift+R');
});

test('插件动作走同一个分发器：命中即阻断默认行为，未命中才降级给原始钩子', () => {
  resetShortcutRegistry();
  resetShortcutRuntime();
  withWindow(listeners => {
    const calls: string[] = [];
    const actionId = pluginShortcutId('demo', 'reload');
    const app = mountDispatcher({});
    const disposeDeclaration = declareShortcut({id: actionId, label: '重新加载', owner: 'demo', defaultKeys: 'Mod+R'});
    const disposeHandler = registerShortcutHandler(actionId, () => calls.push('plugin'));
    const hooked: string[] = [];
    setShortcutFallbackHandler(() => {
      hooked.push('hook');
      return true;
    });
    applyShortcutBindings(null);

    const dispatch = [...listeners][0];
    const prevented: number[] = [];
    const send = (event: Record<string, unknown>) => dispatch({
      repeat: false, isComposing: false, defaultPrevented: false,
      preventDefault: () => prevented.push(1), ...event,
    });

    send(press({key: 'r', ctrlKey: true}));
    assert.deepEqual(calls, ['plugin']);
    assert.deepEqual(prevented, [1]);
    // 命中注册表动作后不再惊动插件原始钩子，同一次按键只有一个赢家
    assert.deepEqual(hooked, []);

    // 注册表里没有的键才交给原始钩子
    send(press({key: 'j', ctrlKey: true}));
    assert.deepEqual(hooked, ['hook']);

    disposeHandler();
    disposeDeclaration();
    applyShortcutBindings(null);
    setShortcutFallbackHandler(null);
    app.unmount();
  });
  resetShortcutRuntime();
});

test('输入框范围的插件动作由 runInputShortcut 分发给插件处理器，内置发送键不受影响', () => {
  resetShortcutRegistry();
  resetShortcutRuntime();
  const actionId = pluginShortcutId('demo', 'insert');
  const disposeDeclaration = declareShortcut({
    id: actionId, label: '插入片段', owner: 'demo', scope: 'input', defaultKeys: 'Mod+Shift+V',
  });
  const calls: string[] = [];
  const disposeHandler = registerShortcutHandler(actionId, () => calls.push('plugin'));
  applyShortcutBindings(null);

  const prevented: number[] = [];
  const event = {
    ...press({key: 'v', ctrlKey: true, shiftKey: true}),
    preventDefault: () => prevented.push(1),
  } as unknown as KeyboardEvent;
  assert.equal(runInputShortcut(event), true);
  assert.deepEqual(calls, ['plugin']);
  assert.deepEqual(prevented, [1]);

  // 内置发送键的处理器在输入框自己手里，这里不能抢
  assert.equal(runInputShortcut({...press({key: 'Enter'}), preventDefault() {}} as unknown as KeyboardEvent), false);

  disposeHandler();
  disposeDeclaration();
  applyShortcutBindings(null);
  resetShortcutRuntime();
});

test('插件动作的默认组合非法时在声明期抛错，不把问题推给用户', () => {
  resetShortcutRegistry();
  assert.throws(() => declareShortcut({id: pluginShortcutId('x', 'bad'), label: 'Bad', owner: 'x', defaultKeys: 'K'}));
  assert.throws(() => declareShortcut({id: pluginShortcutId('x', 'hyper'), label: 'H', owner: 'x', defaultKeys: 'Hyper+K'}));
  assert.throws(() => declareShortcut({id: '   ', label: 'Empty', defaultKeys: 'Mod+K'}));
  // system 只对窗口级动作有意义：输入框范围的动作声明 system 是设计错误，直接拒绝
  assert.throws(() => declareShortcut({
    id: pluginShortcutId('x', 'sys'), label: 'S', owner: 'x', defaultKeys: 'Mod+K', scope: 'input', system: true,
  }));
});

test('系统级热键：规范文本翻成桌面宿主 accelerator', () => {
  assert.equal(toSystemShortcutAccelerator('Mod+Shift+K'), 'CommandOrControl+Shift+K');
  assert.equal(toSystemShortcutAccelerator('Alt+Enter'), 'Alt+Return');
  assert.equal(toSystemShortcutAccelerator('Mod+ArrowDown'), 'CommandOrControl+Down');
  assert.equal(toSystemShortcutAccelerator('Mod+\\'), 'CommandOrControl+\\');
  assert.equal(toSystemShortcutAccelerator('Hyper+K'), null);
});

test('manifest 声明式快捷键接到命令执行入口，不另造一套执行逻辑', () => {
  const source = readFileSync(new URL('../src/plugins/installedPlugins.ts', import.meta.url), 'utf8');
  assert.match(source, /manifest\.contributes\?\.keybindings/);
  assert.match(source, /runRegisteredCommand\(commandKey\)/);
  // 键与动作分离：keybinding 只引用 command，不复制 insertText 之类的执行语义
  assert.doesNotMatch(source, /keybindings[\s\S]{0,400}insertText/);
});

test('系统级热键：accelerator 同步给主进程，回调驱动同一处理器，窗口内不重复分发', async () => {
  resetShortcutRegistry();
  resetShortcutRuntime();
  const globalScope = globalThis as unknown as { window?: unknown };
  const previousWindow = globalScope.window;
  const listeners = new Set<(event: unknown) => void>();
  const synced: { id: string; accelerator: string }[][] = [];
  let trigger: ((actionId: string) => void) | null = null;
  globalScope.window = {
    addEventListener: (type: string, handler: (event: unknown) => void) => {
      if (type === 'keydown') listeners.add(handler);
    },
    removeEventListener: (type: string, handler: (event: unknown) => void) => {
      if (type === 'keydown') listeners.delete(handler);
    },
    desktopAPI: {
      shortcuts: {
        syncSystem: async (entries: { id: string; accelerator: string }[]) => {
          synced.push(entries);
          return { ok: true };
        },
        onTriggered: (callback: (actionId: string) => void) => {
          trigger = callback;
          return () => { trigger = null; };
        },
      },
    },
  };
  try {
    const calls: string[] = [];
    const actionId = pluginShortcutId('demo', 'global');
    const app = mountDispatcher({});
    const disposeDeclaration = declareShortcut({
      id: actionId, label: '全局动作', owner: 'demo', defaultKeys: 'Mod+Alt+G', system: true,
    });
    const disposeHandler = registerShortcutHandler(actionId, () => calls.push('system'));
    applyShortcutBindings(null);
    await new Promise(resolve => setImmediate(resolve));

    assert.deepEqual(synced.at(-1)?.find(entry => entry.id === actionId),
      { id: actionId, accelerator: 'CommandOrControl+Alt+G' });

    // 窗口内不分发：同一次按键不能既走 keydown 又被主进程回调再执行一遍
    const dispatch = [...listeners][0];
    dispatch({
      repeat: false, isComposing: false, defaultPrevented: false, preventDefault() {},
      ...press({ key: 'g', ctrlKey: true, altKey: true }),
    });
    assert.deepEqual(calls, []);

    const fire = trigger as unknown as (id: string) => void;
    fire(actionId);
    assert.deepEqual(calls, ['system']);

    disposeHandler();
    disposeDeclaration();
    applyShortcutBindings(null);
    app.unmount();
  } finally {
    globalScope.window = previousWindow;
    resetShortcutRuntime();
  }
});

test('已停用插件留下的绑定也算占位，冲突在保存前就能看见', async t => {
  let stored: PersonalizationVO = stubState(null);
  t.mock.method(PersonalizationAPI, 'current', async () => ({ code: 1, data: { ...stored } }));
  t.mock.method(PersonalizationAPI, 'replyStyles', async () => ({ code: 1, data: [{ value: 'DEFAULT', label: '默认', content: '' }] }));
  const { state, app } = await mountTab();
  t.after(() => app.unmount());

  // 插件动作已经不在注册表里（停用/卸载），但它的绑定仍在提交载荷中
  state.draft.shortcuts['plugin:gone:act'] = 'Mod+B';
  assert.equal(state.shortcutsBlocked.value, true);
  assert.deepEqual(state.shortcutConflicts.value[0]?.actions.sort(), ['plugin:gone:act', 'toggleSidebar'].sort());
});
