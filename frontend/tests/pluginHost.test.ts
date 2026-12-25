import assert from 'node:assert/strict';
import {beforeEach, test} from 'node:test';
import {type Component, createRenderer, defineComponent, h, nextTick, reactive, ref} from 'vue';
import {loadComponent} from './helpers/sfcModule';
import {
    activateInputCommandContext,
    bindPluginPrefsStore,
    flushPluginPrefsNow,
    forgetPluginActivation,
    pluginSlots,
    provideInputCommandContext,
    registerPlugin,
    resetPluginHost,
    resolvePluginProcessRenderer,
    runBeforeSendHooks,
    runGlobalShortcutHooks,
    runInputKeydownHooks,
    runRegisteredCommand,
    runSessionChangeHooks,
    runTurnFinishedHooks,
    setSingleSlotSelection,
    syncPluginPrefsFromUserConfig,
    togglePlugin,
    usePluginHost,
} from '../src/plugins/pluginHost';
import {globalSlotRegistry, globalThemeService} from '../src/extensions';
import type {ImageProcessItem} from '../src/utils/readImageTools';
import {listShortcuts, pluginShortcutId} from '../src/shortcuts/actionRegistry';
import {
    applyShortcutBindings,
    resetShortcutRuntime,
    runInputShortcut,
    useShortcuts
} from '../src/composables/useShortcuts';

const DummyComp = defineComponent({ template: '<div />' });
const HighPriorityComp = defineComponent({ template: '<span />' });

beforeEach(() => {
  resetPluginHost();
});

test('插件注册、停用与热重载自动回收命令和过程渲染器', async () => {
  const host = usePluginHost();

  await registerPlugin({
    id: 'test.alpha',
    name: 'Alpha',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerCommand({
        id: 'test.alpha.cmd',
        name: 'alpha',
        desc: 'alpha cmd',
        run() {},
      });
      ctx.registerProcessRenderer({
        id: 'test.alpha.renderer',
        priority: 200,
        match: item => item.tool?.toolName === 'alpha_tool',
        component: DummyComp,
      });
    },
  }, { autoActivate: true });

  assert.equal(host.commands.length, 1);
  assert.equal(host.processRenderers.length, 1);
  assert.equal(host.plugins.value[0]?.active, true);
  assert.equal(host.plugins.value[0]?.commandCount, 1);
  assert.equal(host.plugins.value[0]?.rendererCount, 1);

  const toolItem = {
    type: 'tool',
    tool: { toolName: 'alpha_tool', status: 'DONE' },
  } as unknown as ImageProcessItem;

  const matched = resolvePluginProcessRenderer(toolItem, { isDark: true });
  assert.equal(matched?.component, DummyComp);

  // 停用后应彻底释放全部贡献点，resolvePluginProcessRenderer 不再命中
  await togglePlugin('test.alpha');
  assert.equal(host.commands.length, 0);
  assert.equal(host.processRenderers.length, 0);
  assert.equal(host.plugins.value[0]?.active, false);
  const fallback = resolvePluginProcessRenderer(toolItem, { isDark: true });
  assert.equal(fallback, undefined);

  // 再次启用应恢复全部贡献点
  await togglePlugin('test.alpha');
  assert.equal(host.commands.length, 1);
  assert.equal(host.processRenderers.length, 1);
  assert.equal(host.plugins.value[0]?.active, true);

  // 高优先级插件渲染器应覆盖低优先级匹配
  await registerPlugin({
    id: 'test.beta',
    name: 'Beta',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerProcessRenderer({
        id: 'test.beta.renderer',
        priority: 300,
        match: item => item.tool?.toolName === 'alpha_tool',
        component: HighPriorityComp,
      });
    },
  }, { autoActivate: true });
  assert.equal(resolvePluginProcessRenderer(toolItem, { isDark: true })?.component, HighPriorityComp);
});

test('跨插件注册同名斜杠命令冲突装载即抛，不静默抢占', async () => {
  const host = usePluginHost();

  await registerPlugin({
    id: 'test.cmd.alpha',
    name: 'CmdAlpha',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerCommand({ id: 'export', name: 'export', desc: 'alpha export', run() {} });
    },
  }, { autoActivate: true });

  await registerPlugin({
    id: 'test.cmd.beta',
    name: 'CmdBeta',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerCommand({ id: 'export', name: 'export', desc: 'beta export', run() {} });
    },
  }, { autoActivate: true });

  const beta = host.plugins.value.find(p => p.id === 'test.cmd.beta');
  assert.equal(beta?.active, false);
  assert.match(beta?.error ?? '', /命令冲突/);
  assert.equal(host.commands.length, 1);
  assert.equal(host.commands[0]?.desc, 'alpha export');
});

test('插件激活抛错时自动回滚部分注册并记录错误', async () => {
  const host = usePluginHost();

  await registerPlugin({
    id: 'test.broken',
    name: 'Broken',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerCommand({
        id: 'test.broken.cmd',
        name: 'broken',
        desc: 'should rollback',
        run() {},
      });
      throw new Error('boom');
    },
  }, { autoActivate: true });

  assert.equal(host.commands.length, 0);
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(host.plugins.value[0]?.error, 'boom');
  assert.equal(host.plugins.value[0]?.commandCount, 0);
});

test('斜杠命令插件可应用并执行，停用后自动回收命令', async () => {
  const host = usePluginHost();
  await registerPlugin({
    id: 'test.cmd',
    name: 'Command',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerCommand({
        id: 'test.cmd.hello',
        name: 'hello',
        desc: 'insert hello',
        run(cmdCtx) {
          cmdCtx.appendText('hello ');
          cmdCtx.focusInput();
        },
      });
    },
  }, { autoActivate: true });

  let buffer = '';
  const helloCmd = host.commands.find(c => c.name === 'hello');
  assert.ok(helloCmd);
  await helloCmd.run({
    getText: () => buffer,
    setText: text => { buffer = text; },
    appendText: text => { buffer += text; },
    focusInput: () => {},
  });
  assert.equal(buffer, 'hello ');

  await togglePlugin('test.cmd');
  assert.equal(host.commands.length, 0);
});

function installFakeLocalStorage(): { data: Map<string, string>; restore: () => void } {
  const prev = (globalThis as Record<string, unknown>).localStorage;
  const data = new Map<string, string>();
  (globalThis as Record<string, unknown>).localStorage = {
    getItem: (k: string) => data.get(k) ?? null,
    setItem: (k: string, v: string) => { data.set(k, String(v)); },
    removeItem: (k: string) => { data.delete(k); },
  };
  return {
    data,
    restore: () => {
      if (prev === undefined) delete (globalThis as Record<string, unknown>).localStorage;
      else (globalThis as Record<string, unknown>).localStorage = prev;
    },
  };
}

test('多插件同用 theme.overrideTokens 叠层互不覆盖，停用时仅移除各自令牌层', async () => {
  await registerPlugin({
    id: 'style.alpha',
    name: 'Alpha',
    version: '1.0.0',
    activate(ctx) {
      ctx.theme.overrideTokens({
        'accent': { light: '#111111', dark: '#222222' },
        'canvas': { light: '#fafafa', dark: '#050505' },
      });
    },
  }, { autoActivate: true });
  await registerPlugin({
    id: 'style.beta',
    name: 'Beta',
    version: '1.0.0',
    activate(ctx) {
      ctx.theme.overrideTokens({
        'accent': { light: '#333333', dark: '#444444' },
      });
    },
  }, { autoActivate: true });

  assert.equal(globalThemeService.getSnapshot().overrides['accent'], '#444444');
  assert.equal(globalThemeService.getSnapshot().overrides['canvas'], '#050505');

  await togglePlugin('style.beta');
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], '#222222');

  await togglePlugin('style.alpha');
  assert.equal(globalThemeService.getSnapshot().overrides['accent'], undefined);
  assert.equal(globalThemeService.getSnapshot().overrides['canvas'], undefined);
});

test('多插件覆盖同一槽位域按优先级生效，停用后回退，undefined 不擦除已有槽位', async () => {
  const host = usePluginHost();
  const SlotCompA = defineComponent({ template: '<div />' });
  const SlotCompB = defineComponent({ template: '<span />' });
  const SlotContextC = defineComponent({ template: '<i />' });

  await registerPlugin({
    id: 'slot.a',
    name: 'Slot A',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerSlot('chatInput', { sendButton: SlotCompA, contextUsage: SlotContextC }, 10);
    },
  }, { autoActivate: true });
  await registerPlugin({
    id: 'slot.b',
    name: 'Slot B',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerSlot('chatInput', { sendButton: SlotCompB, contextUsage: undefined }, 20);
    },
  }, { autoActivate: true });

  assert.equal(host.pluginSlots.chatInput.sendButton, SlotCompB);
  assert.equal(host.pluginSlots.chatInput.contextUsage, SlotContextC);

  await togglePlugin('slot.b');
  assert.equal(host.pluginSlots.chatInput.sendButton, SlotCompA);
});

test('registerSettingsTab 按 order 排序并自动回收，同时执行 activate 返回的清理函数', async () => {
  const host = usePluginHost();
  let disposedCount = 0;

  await registerPlugin({
    id: 'tab.second',
    name: 'Second',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerSettingsTab({ id: 'b', title: '外观高级', component: DummyComp, order: 20 });
      return () => { disposedCount += 1; };
    },
  }, { autoActivate: true });
  await registerPlugin({
    id: 'tab.first',
    name: 'First',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerSettingsTab({ id: 'a', title: '界面美化', component: HighPriorityComp, order: 5 });
    },
  }, { autoActivate: true });

  assert.deepEqual(
    host.settingsTabs.map(t => ({ key: t.key, title: t.title })),
    [
      { key: 'plugin:tab.first:a', title: '界面美化' },
      { key: 'plugin:tab.second:b', title: '外观高级' },
    ],
  );
  assert.equal(host.plugins.value.find(p => p.id === 'tab.second')?.settingsTabCount, 1);

  await togglePlugin('tab.second');
  assert.equal(disposedCount, 1);
  assert.equal(host.settingsTabs.length, 1);
  assert.equal(host.settingsTabs[0]?.key, 'plugin:tab.first:a');
});

test('ctx.storage 按插件 id 隔离读写与删除', async () => {
  const storageStub = installFakeLocalStorage();
  try {
    let readFromB = 'none';
    await registerPlugin({
      id: 'store.a',
      name: 'Store A',
      version: '1.0.0',
      activate(ctx) {
        ctx.storage.set('accent', '#ff00aa');
        assert.equal(ctx.storage.get('accent', ''), '#ff00aa');
        ctx.storage.remove('missing');
      },
    }, { autoActivate: true });
    await registerPlugin({
      id: 'store.b',
      name: 'Store B',
      version: '1.0.0',
      activate(ctx) {
        readFromB = ctx.storage.get('accent', 'fallback');
        ctx.storage.set('accent', '#00aaff');
        ctx.storage.remove('accent');
        assert.equal(ctx.storage.get('accent', 'removed'), 'removed');
      },
    }, { autoActivate: true });
    assert.equal(readFromB, 'fallback');
  } finally {
    storageStub.restore();
  }
});

test('插件注册默认不自动激活，togglePlugin 持久化启停状态，forgetPluginActivation 清除记录', async () => {
  const storageStub = installFakeLocalStorage();
  try {
    const host = usePluginHost();
    let activations = 0;
    const pluginDef = {
      id: 'installed.theme',
      name: 'Installed Theme',
      version: '1.0.0',
      activate() {
        activations += 1;
      },
    };

    await registerPlugin(pluginDef);
    assert.equal(activations, 0);
    assert.equal(host.plugins.value[0]?.active, false);

    await togglePlugin('installed.theme');
    assert.equal(activations, 1);
    assert.equal(host.plugins.value[0]?.active, true);

    // 模拟重启重新注册：已保存为启用，这次应自动激活
    resetPluginHost();
    await registerPlugin(pluginDef);
    assert.equal(activations, 2);
    assert.equal(host.plugins.value[0]?.active, true);

    forgetPluginActivation('installed.theme');
    resetPluginHost();
    await registerPlugin(pluginDef);
    assert.equal(activations, 2);
    assert.equal(host.plugins.value[0]?.active, false);
  } finally {
    storageStub.restore();
  }
});

test('输入按键钩子与发送前钩子可热启停并彻底回收', async () => {
  await registerPlugin({
    id: 'test.input-hooks',
    name: 'Input Hooks',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerInputKeydown((event, inputCtx) => {
        if (event.altKey && event.key === 'k') {
          inputCtx.setText(`\`\`\`\n${inputCtx.getText()}\n\`\`\``);
          return true;
        }
        return false;
      });
      ctx.onBeforeSend(sendCtx => {
        sendCtx.setText(sendCtx.text.replace(/\n{3,}/g, '\n\n'));
      });
    },
  }, { autoActivate: true });

  let text = 'const x = 1;';
  const ctx = {
    getText: () => text,
    setText: (next: string) => { text = next; },
    appendText: (next: string) => { text += next; },
    focusInput: () => {},
  };

  assert.equal(runInputKeydownHooks({ key: 'k', altKey: true } as KeyboardEvent, ctx), true);
  assert.equal(text, '```\nconst x = 1;\n```');

  const polished = runBeforeSendHooks('hello\n\n\n\nworld');
  assert.equal(polished.cancelled, false);
  assert.equal(polished.text, 'hello\n\nworld');

  await togglePlugin('test.input-hooks');
  text = 'keep';
  assert.equal(runInputKeydownHooks({ key: 'k', altKey: true } as KeyboardEvent, ctx), false);
  assert.equal(text, 'keep');
  assert.equal(runBeforeSendHooks('a\n\n\nb').text, 'a\n\n\nb');
});

test('全局快捷键、回合结束与会话切换生命周期钩子可触发并回收', async () => {
  let shortcutHits = 0;
  await registerPlugin({
    id: 'test.global-shortcut',
    name: 'Shortcut',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerGlobalShortcut(event => {
        if (event.altKey && event.key.toLowerCase() === 'p') {
          shortcutHits += 1;
          return true;
        }
        return false;
      });
    },
  }, { autoActivate: true });

  assert.equal(
    runGlobalShortcutHooks({ key: 'p', altKey: true, ctrlKey: false, metaKey: false } as KeyboardEvent),
    true,
  );
  assert.equal(shortcutHits, 1);

  const events: string[] = [];
  await registerPlugin({
    id: 'test.lifecycle',
    name: 'Lifecycle',
    version: '1.0.0',
    activate(ctx) {
      ctx.onTurnFinished(e => events.push(`turn:${e.sessionId}`));
      ctx.onSessionChange(e => events.push(`session:${e.previousSessionId}->${e.sessionId}`));
    },
  }, { autoActivate: true });

  runTurnFinishedHooks({ sessionId: 42 });
  runSessionChangeHooks({ previousSessionId: 42, sessionId: 99 });
  assert.deepEqual(events, ['turn:42', 'session:42->99']);

  await togglePlugin('test.lifecycle');
  await togglePlugin('test.global-shortcut');
  runTurnFinishedHooks({ sessionId: 100 });
  assert.deepEqual(events, ['turn:42', 'session:42->99']);
  assert.equal(
    runGlobalShortcutHooks({ key: 'p', altKey: true, ctrlKey: false, metaKey: false } as KeyboardEvent),
    false,
  );
});

test('C5 启停与 singleSelections 同步到 user_configs，防写回环与去抖落库', async () => {
  const persisted: string[] = [];
  syncPluginPrefsFromUserConfig(
    JSON.stringify({
      active: {'test.persisted': true},
      singleSelections: {'conversation.input.shell': 'test.persisted/glass'},
    }),
    json => persisted.push(json),
  );

  assert.equal(
    globalSlotRegistry.readSingleSelection('conversation.input.shell'),
    'test.persisted/glass',
  );

  await registerPlugin({
    id: 'test.persisted',
    name: 'Persisted',
    version: '1.0.0',
    activate() {},
  });
  assert.equal(usePluginHost().plugins.value[0]?.active, true);

  setSingleSlotSelection('conversation.input.shell', 'host/default');
  await togglePlugin('test.persisted');
  // 去抖窗口内尚未立即打后端
  assert.equal(persisted.length, 0);

  // 去抖期间即使收到旧的后端回读，也不得覆盖本地更新后的启停与 singleSelections
  syncPluginPrefsFromUserConfig(
    JSON.stringify({
      active: {'test.persisted': true},
      singleSelections: {'conversation.input.shell': 'test.persisted/glass'},
    }),
    json => persisted.push(json),
  );
  assert.equal(globalSlotRegistry.readSingleSelection('conversation.input.shell'), 'host/default');

  flushPluginPrefsNow();
  assert.equal(persisted.length, 1);
  const latest = JSON.parse(persisted[0]);
  assert.equal(latest.active['test.persisted'], false);
  assert.equal(latest.singleSelections['conversation.input.shell'], 'host/default');
});

test('D1 bindPluginPrefsStore：通过装配层绑定 store，不反向耦合 userConfigStore', async () => {
  const patches: string[] = [];
  const fakeStore = reactive({
    loaded: false,
    pluginPrefsJson: null as string | null,
    async patch(_field: 'pluginPrefsJson', _value: string, payload: { pluginPrefsJson: string }) {
      patches.push(payload.pluginPrefsJson);
      return true;
    },
  });

  const stop = bindPluginPrefsStore(fakeStore);
  try {
    fakeStore.pluginPrefsJson = JSON.stringify({
      active: {'test.bound': true},
      singleSelections: {'conversation.input.shell': 'test.bound/shell'},
    });
    fakeStore.loaded = true;
    await Promise.resolve();

    assert.equal(
      globalSlotRegistry.readSingleSelection('conversation.input.shell'),
      'test.bound/shell',
    );
    setSingleSlotSelection('conversation.input.shell', 'host/default');
    flushPluginPrefsNow();
    assert.equal(patches.length, 1);
    assert.equal(
      JSON.parse(patches[0]).singleSelections['conversation.input.shell'],
      'host/default',
    );
  } finally {
    stop();
  }
});

test('ctx.registerShortcut 声明即进入动作注册表，停用后动作与绑定一起回落', async () => {
  const actionId = pluginShortcutId('test.keys', 'reload');
  const fired: string[] = [];

  await registerPlugin({
    id: 'test.keys',
    name: 'Keys',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerShortcut({
        id: 'reload',
        label: '重新加载',
        keys: 'Mod+Shift+R',
        run: () => fired.push('reload'),
      });
    },
  }, { autoActivate: true });

  const descriptor = listShortcuts().find(item => item.id === actionId);
  assert.equal(descriptor?.owner, 'test.keys');
  assert.equal(descriptor?.ownerLabel, 'Keys');
  assert.equal(descriptor?.defaultKeys, 'Mod+Shift+R');
  // 插件动作和内置动作吃同一份绑定真源
  applyShortcutBindings(null);
  assert.equal(useShortcuts().bindings.value[actionId], 'Mod+Shift+R');

  await togglePlugin('test.keys');
  assert.equal(listShortcuts().some(item => item.id === actionId), false);
  assert.equal(useShortcuts().bindings.value[actionId], undefined);
  assert.deepEqual(fired, []);

  await togglePlugin('test.keys');
  assert.equal(listShortcuts().some(item => item.id === actionId), true);

  applyShortcutBindings(null);
  resetShortcutRuntime();
});

test('legacy 投影槽位条目崩溃退位后同步清除 pluginSlots，不再回落挂载崩溃组件', async () => {
  await registerPlugin({
    id: 'test.sendbtn',
    name: 'SendBtn',
    version: '1.0.0',
    activate(ctx) {
      ctx.slots.contribute('conversation.input.sendButton', {
        key: 'broken-send',
        component: DummyComp,
      });
    },
  }, { autoActivate: true });

  assert.equal(pluginSlots.chatInput.sendButton, DummyComp);
  globalSlotRegistry.reportEntryError('conversation.input.sendButton', 'test.sendbtn/broken-send', new Error('boom'), true);
  assert.equal(pluginSlots.chatInput.sendButton, undefined);
});

test('ctx.events.on 在 bail 与 waterfall 中抛错被隔离，不阻断输入按键、发送链路与快捷键', async () => {
  const beforeSendTrace: string[] = [];

  await registerPlugin({
    id: 'test.bad-events',
    name: 'BadEvents',
    version: '1.0.0',
    activate(ctx) {
      ctx.events.on('composer/keydown', () => {
        throw new Error('keydown boom');
      });
      ctx.events.on('app/shortcut', () => {
        throw new Error('shortcut boom');
      });
      ctx.events.on('composer/before-send', () => {
        throw new Error('before-send boom');
      });
    },
  }, { autoActivate: true });

  await registerPlugin({
    id: 'test.good-events',
    name: 'GoodEvents',
    version: '1.0.0',
    activate(ctx) {
      ctx.events.on('composer/before-send', (ctxArg, next) => {
        beforeSendTrace.push(ctxArg.text);
        ctxArg.setText(`${ctxArg.text}!`);
        return next();
      });
    },
  }, { autoActivate: true });

  const origError = console.error;
  console.error = () => {};
  try {
    const keyRes = runInputKeydownHooks({key: 'Enter'} as KeyboardEvent, {
      getText: () => '',
      setText: () => {},
      appendText: () => {},
      focusInput: () => {},
    });
    assert.equal(keyRes, false);

    const shortcutRes = runGlobalShortcutHooks({key: 'k'} as KeyboardEvent);
    assert.equal(shortcutRes, false);

    const sendRes = runBeforeSendHooks('hello');
    assert.equal(sendRes.cancelled, false);
    assert.equal(sendRes.text, 'hello!');
    assert.deepEqual(beforeSendTrace, ['hello']);
  } finally {
    console.error = origError;
  }
});

test('ctx.theme.subscribe、registerShortcut 与 runRegisteredCommand 抛错不阻断宿主与其它订阅', async () => {
  const seenSchemes: string[] = [];

  await registerPlugin({
    id: 'test.bad-callbacks',
    name: 'BadCallbacks',
    version: '1.0.0',
    activate(ctx) {
      ctx.theme.subscribe(() => {
        throw new Error('theme listener boom');
      });
      ctx.registerShortcut({
        id: 'explode',
        label: '爆炸快捷键',
        scope: 'input',
        keys: 'Ctrl+K',
        run() {
          throw new Error('shortcut run boom');
        },
      });
      ctx.commands.register({
        key: 'explode-cmd',
        name: 'explode-cmd',
        desc: 'boom command',
        run() {
          throw new Error('command run boom');
        },
      });
    },
  }, { autoActivate: true });

  await registerPlugin({
    id: 'test.good-theme',
    name: 'GoodTheme',
    version: '1.0.0',
    activate(ctx) {
      ctx.theme.subscribe(snap => seenSchemes.push(snap.scheme));
    },
  }, { autoActivate: true });

  applyShortcutBindings(null);
  const disposeInputCtx = provideInputCommandContext(() => ({
    getText: () => '',
    setText: () => {},
    appendText: () => {},
    focusInput: () => {},
  }));

  const origError = console.error;
  console.error = () => {};
  try {
    globalThemeService.setPreference('light');
    assert.deepEqual(seenSchemes, ['light']);

    let prevented = false;
    const handled = runInputShortcut({
      key: 'k',
      ctrlKey: true,
      metaKey: false,
      altKey: false,
      shiftKey: false,
      preventDefault: () => {
        prevented = true;
      },
    } as unknown as KeyboardEvent);
    assert.equal(handled, true);
    assert.equal(prevented, true);

    assert.equal(runRegisteredCommand('test.bad-callbacks/explode-cmd'), true);
  } finally {
    console.error = origError;
    disposeInputCtx();
    applyShortcutBindings(null);
    resetShortcutRuntime();
  }
});

test('PluginErrorBoundary 捕获崩溃插件组件并在 resetKey 变更后重置恢复', async (t) => {
  const PluginErrorBoundary = (await loadComponent('plugins/PluginErrorBoundary.vue', t)) as Component;

  interface TestNode {
    tag: string;
    text?: string;
    children: TestNode[];
  }
  const root: TestNode = {tag: 'root', children: []};
  const {render} = createRenderer<TestNode, TestNode>({
    createElement: tag => ({tag, children: []}),
    createText: text => ({tag: '#text', text, children: []}),
    createComment: text => ({tag: '#comment', text, children: []}),
    setElementText(el, text) {
      el.children = text ? [{tag: '#text', text, children: []}] : [];
    },
    setText(node, text) {
      node.text = text;
    },
    insert(child, parent, anchor) {
      const prevParent = (child as unknown as {parent?: TestNode}).parent;
      if (prevParent) {
        const oldIdx = prevParent.children.indexOf(child);
        if (oldIdx >= 0) prevParent.children.splice(oldIdx, 1);
      }
      (child as unknown as {parent?: TestNode}).parent = parent;
      if (anchor) {
        const idx = parent.children.indexOf(anchor);
        if (idx >= 0) {
          parent.children.splice(idx, 0, child);
          return;
        }
      }
      parent.children.push(child);
    },
    remove(child) {
      const parent = (child as unknown as {parent?: TestNode}).parent;
      if (!parent) return;
      const idx = parent.children.indexOf(child);
      if (idx >= 0) parent.children.splice(idx, 1);
    },
    parentNode: node => (node as unknown as {parent?: TestNode}).parent ?? null,
    nextSibling(node) {
      const parent = (node as unknown as {parent?: TestNode}).parent;
      if (!parent) return null;
      const idx = parent.children.indexOf(node);
      return idx >= 0 && idx + 1 < parent.children.length ? parent.children[idx + 1] : null;
    },
    patchProp() {},
  });
  const collectText = (node: TestNode = root): string => {
    if (node.tag === '#text') return node.text ?? '';
    if (node.tag === '#comment') return '';
    return node.children.map(collectText).join('');
  };

  const BrokenTab = defineComponent({
    setup() {
      throw new Error('tab setup crashed');
    },
  });
  const HealthyTab = defineComponent({
    render: () => h('span', 'HEALTHY-TAB'),
  });

  const currentKey = ref('tab-bad');
  const currentComp = ref<Component>(BrokenTab);

  const Host = defineComponent({
    setup() {
      return () =>
        h(
          PluginErrorBoundary,
          {pluginId: 'bad.plugin', resetKey: currentKey.value, label: '问题页签'},
          {default: () => h(currentComp.value)},
        );
    },
  });

  const origError = console.error;
  console.error = () => {};
  try {
    render(h(Host), root);
    await nextTick();
    await nextTick();
    assert.match(collectText(), /问题页签 渲染失败/);
    assert.match(collectText(), /tab setup crashed/);

    currentComp.value = HealthyTab;
    currentKey.value = 'tab-good';
    await nextTick();
    await nextTick();
    assert.equal(collectText(), 'HEALTHY-TAB');
  } finally {
    console.error = origError;
    render(null, root);
  }
});


test('输入区命令上下文按栈登记：后挂载的分屏先接管，卸载回退，聚焦可提升栈顶', async () => {
  const seen: string[] = [];
  await registerPlugin({
    id: 'test.input-context-stack',
    name: 'InputContextStack',
    version: '1.0.0',
    activate(ctx) {
      ctx.commands.register({
        key: 'probe',
        name: 'probe',
        desc: '探测当前活跃输入区',
        run(context) {
          seen.push(context.getText());
        },
      });
    },
  }, { autoActivate: true });

  const contextOf = (label: string) => () => ({
    getText: () => label,
    setText: () => {},
    appendText: () => {},
    focusInput: () => {},
  });
  const main = contextOf('main');
  const pane = contextOf('pane');
  const disposeMain = provideInputCommandContext(main);
  const disposePane = provideInputCommandContext(pane);

  assert.equal(runRegisteredCommand('test.input-context-stack/probe'), true);
  assert.deepEqual(seen, ['pane'], '后挂载的分屏输入区先接管');

  activateInputCommandContext(main);
  runRegisteredCommand('test.input-context-stack/probe');
  assert.deepEqual(seen, ['pane', 'main'], '主视图输入区获得焦点后接管');

  disposePane();
  runRegisteredCommand('test.input-context-stack/probe');
  assert.deepEqual(seen, ['pane', 'main', 'main'], '分屏卸载不会把主视图的上下文一起清掉');

  disposeMain();
  assert.equal(runRegisteredCommand('test.input-context-stack/probe'), false, '全部卸载后没有上下文，命令不执行');
});
