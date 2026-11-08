/**
 * 编辑通道状态机单测（纯 node，无 Electron）。
 *
 * <p>覆盖任务 T04 列出的四条关键行为：地址校验、三层失败归属、旧代事件丢弃、
 * `exitEdit` 的收尾（含在途写入未确认）。以及设计 D6 的成功口径：
 * 「已保存」只在 `success===true && changedFiles.length>0` 时出现。</p>
 *
 * 运行：`npx tsx --test tests/glideEditor.test.ts`
 */
import assert from 'node:assert/strict';
import test from 'node:test';
import {setPreference, t} from '../src/i18n';
import {messages} from '../src/i18n/messages';
import {
  buildProxyPath,
  useGlideEditor,
  validateEditableAddress,
} from '../src/composables/useGlideEditor';
import type {
  GlideIpcResult,
  GlidePrefillRequest,
  GlidePrefillResult,
  GlideStartRequest,
  GlideStartResult,
  GlideStatusSnapshot,
  GlideStopResult,
} from '../src/types/glideEditor';
import type {ElectronGlideAPI} from '../src/utils/platform';

// 文案断言固定用中文：node 里 navigator.language 是 en-US，不固定就断不到中文串。
setPreference('zh-CN');

/** 测试用的假桥接：默认启动成功、停服成功、预填成功。 */
interface FakeBridgeOptions {
  start?: (request: GlideStartRequest) => Promise<GlideIpcResult<GlideStartResult>>;
  stop?: () => Promise<GlideIpcResult<GlideStopResult>>;
  prefill?: (request: GlidePrefillRequest) => Promise<GlideIpcResult<GlidePrefillResult>>;
}

interface FakeBridge extends ElectronGlideAPI {
  /** 记录调用过的通道名，便于断言「有没有真的走 stop」。 */
  readonly calls: string[];
  /** 记录启动请求。 */
  readonly startRequests: GlideStartRequest[];
  /** 记录预填请求。 */
  readonly prefillRequests: GlidePrefillRequest[];
}

/**
 * 造一个假桥接。
 *
 * @param options 逐通道覆写。
 * @returns 带调用记录的桥接。
 */
function createFakeBridge(options: FakeBridgeOptions = {}): FakeBridge {
  const calls: string[] = [];
  const startRequests: GlideStartRequest[] = [];
  const prefillRequests: GlidePrefillRequest[] = [];
  let counter = 0;
  const bridge: FakeBridge = {
    calls,
    startRequests,
    prefillRequests,
    async start(request) {
      calls.push('start');
      startRequests.push(request);
      if (options.start) {
        return options.start(request);
      }
      counter += 1;
      return {
        ok: true,
        data: {
          editorUrl: `http://127.0.0.1:${7800 + counter}/`,
          editorPort: 7800 + counter,
          targetPort: Number(new URL(request.targetUrl).port),
          workspaceRoot: 'D:\\work\\sample',
          pid: 1000 + counter,
          version: '1.1.2',
          runtimeSource: 'electron',
        },
      };
    },
    async stop() {
      calls.push('stop');
      if (options.stop) {
        return options.stop();
      }
      return {ok: true, data: {stopped: true, writesUnconfirmed: false}};
    },
    async status() {
      calls.push('status');
      return {ok: true, data: []};
    },
    async prefill(request) {
      calls.push('prefill');
      prefillRequests.push(request);
      if (options.prefill) {
        return options.prefill(request);
      }
      return {ok: true, data: {applied: true}};
    },
    onState() {
      calls.push('onState');
      return () => undefined;
    },
  };
  return bridge;
}

/** 固定的编辑入口地址与会话上下文。 */
const ADDRESS = 'http://localhost:5199/notes?tab=theme#section';
const CONTEXT = {baseUrl: 'http://localhost:8088', sessionId: '7'};

/**
 * 造一个编辑状态机（桥接由测试注入）。
 *
 * @param bridge 假桥接。
 * @param overrides 其它选项覆写。
 * @returns 状态机实例。
 */
function createEditor(bridge: ElectronGlideAPI, overrides: Record<string, unknown> = {}) {
  return useGlideEditor({bridge: () => bridge, timeoutMs: 60, stopTimeoutMs: 200, ...overrides});
}

/** 让出事件循环，等异步迁移落地。 */
const flush = (ms = 0) => new Promise((resolve) => setTimeout(resolve, ms));

// ────────────────────────── 地址校验 ──────────────────────────

test('validateEditableAddress：只接受 http 回环 + 端口', () => {
  const ok = validateEditableAddress(ADDRESS);
  assert.equal(ok.ok, true);
  if (ok.ok) {
    assert.equal(ok.port, 5199);
  }
  const cases: Array<[string, string]> = [
    ['', 'projectPagePreview.rejectEmpty'],
    ['not a url', 'projectPagePreview.rejectMalformed'],
    ['https://localhost:5199/', 'glideEditor.rejectHttps'],
    ['file:///D:/x.html', 'projectPagePreview.rejectProtocol'],
    ['http://example.com:5199/', 'projectPagePreview.rejectHost'],
    ['http://localhost/', 'projectPagePreview.rejectPort'],
    ['http://user:pw@localhost:5199/', 'projectPagePreview.rejectCredentials'],
  ];
  for (const [input, key] of cases) {
    const result = validateEditableAddress(input);
    assert.equal(result.ok, false, `${input} 必须被拒`);
    if (!result.ok) {
      assert.equal(result.key, key, `${input} 的原因码应为 ${key}`);
    }
  }
});

test('buildProxyPath：保留 path / query / hash（绝对 URL 会丢 hash）', () => {
  assert.equal(buildProxyPath(ADDRESS), '/__glide_proxy__/notes?tab=theme#section');
  assert.equal(buildProxyPath('http://127.0.0.1:5199/'), '/__glide_proxy__/');
  assert.equal(buildProxyPath('http://127.0.0.1:5199/a/b/'), '/__glide_proxy__/a/b/');
  assert.equal(buildProxyPath('不是地址'), '');
});

// ──────────────────── 宿主不复述「已保存」（T06-E） ────────────────────

test('T06-E 宿主没有「已保存」通道：不暴露 applyWriteReceipt / savedNotice', () => {
  const editor = createEditor(createFakeBridge());
  const surface = editor as unknown as Record<string, unknown>;
  // 反向守卫：允许出现「写入未确认」，但不允许出现任何「已保存」字样通道。
  // 谁想把预留函数加回来，这条会先红（自指涉的假守卫就是这么被拦住的）。
  assert.equal('applyWriteReceipt' in surface, false, '宿主不得暴露写入回执入口（上游回执拿不到）');
  assert.equal('savedNotice' in surface, false, '宿主不得暴露「已保存」提示');
  assert.equal('isWriteConfirmed' in surface, false, '宿主不得暴露写入确认判据');
  assert.equal(
    (editor as unknown as {writeUnconfirmedText: {value: string}}).writeUnconfirmedText.value,
    '',
    '默认没有在途写入未确认提示',
  );
});

test('i18n：任何文案都不出现「已写入 / 已成功写入源码」类断言', () => {
  /** 递归收集所有文案字符串。 */
  const collect = (node: unknown, bucket: string[]): void => {
    if (typeof node === 'string') {
      bucket.push(node);
      return;
    }
    if (node && typeof node === 'object') {
      for (const value of Object.values(node as Record<string, unknown>)) {
        collect(value, bucket);
      }
    }
  };
  const texts: string[] = [];
  collect(messages, texts);
  assert.ok(texts.length > 100, '应当收集到整份文案');
  for (const text of texts) {
    assert.doesNotMatch(text, /已写入(?!源码$)/, `文案不得声称已写入: ${text}`);
    assert.doesNotMatch(text, /written to source/i, `文案不得声称已写入源文件: ${text}`);
  }
  // 设计模式说明是「允许写盘」的声明，不是「已经写成功」的断言，必须仍然存在且措辞不同。
  assert.match(t('glideEditor.designModeNotice'), /直接落到源码文件/);
  assert.notEqual(t('glideEditor.designModeNotice'), t('glideEditor.versionLabel'), '设计模式说明必须是独立文案');
  // 「已保存」通道整体删除（T06-E）：文案表里也不得再留 key。
  const glideMessages = (messages as Record<string, Record<string, unknown>>).glideEditor || {};
  assert.equal(glideMessages.savedFiles, undefined, '文案表里不得再留 savedFiles（宿主不显示「已保存」）');
});

// ────────────────────────── 三层失败归属 ──────────────────────────

test('服务层失败：start 报 READY_TIMEOUT → failureLayer=service 且文案独立', async () => {
  const bridge = createFakeBridge({
    start: async () => ({ok: false, error: 'Glide 服务 60s 内未就绪', code: 'READY_TIMEOUT'}),
  });
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  assert.equal(editor.phase.value, 'failed');
  assert.equal(editor.failureLayer.value, 'service');
  assert.equal(editor.editorUrl.value, '', '服务没起来就不该有编辑器实例');
  assert.match(editor.serviceError.value, /READY_TIMEOUT/);
  assert.equal(editor.failureTitle.value, t('glideEditor.failureServiceTitle'));
  assert.equal(editor.canRetry.value, true);
});

test('编辑器层失败：layer=editor 的 -27 → failureLayer=editor，实例保留可重试', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  assert.equal(editor.phase.value, 'loadingEditor');
  assert.notEqual(editor.editorUrl.value, '');

  editor.applyEvent({type: 'did-fail-load', layer: 'editor', errorCode: -27, errorDescription: 'ERR_BLOCKED_BY_RESPONSE', generation: editor.generation.value});
  assert.equal(editor.phase.value, 'failed');
  assert.equal(editor.failureLayer.value, 'editor');
  assert.equal(editor.failureCode.value, -27);
  assert.equal(editor.failureTitle.value, t('glideEditor.failureEditorTitle'));
  assert.match(editor.failureHint.value, /ERR_BLOCKED_BY_RESPONSE/);
  // 三层文案必须互不相同
  assert.notEqual(editor.failureTitle.value, t('glideEditor.failurePageTitle'));
  assert.notEqual(editor.failureTitle.value, t('glideEditor.failureServiceTitle'));
});

test('页面层失败：内层 dev server 挂了 → failureLayer=page，编辑器仍可用', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  editor.applyEvent({type: 'did-finish-load', layer: 'editor', generation: editor.generation.value});
  assert.equal(editor.phase.value, 'editorReady');

  editor.applyEvent({type: 'did-fail-load', layer: 'page', errorCode: -102, errorDescription: 'ERR_CONNECTION_REFUSED', generation: editor.generation.value});
  assert.equal(editor.failureLayer.value, 'page');
  assert.equal(editor.failureTitle.value, t('glideEditor.failurePageTitle'));
  assert.notEqual(editor.editorUrl.value, '', '页面层失败不得销毁编辑器实例');
  assert.match(editor.failureHint.value, /5199/);
  assert.match(editor.failureHint.value, /ERR_CONNECTION_REFUSED/);
});

test('完整阶段迁移：starting → loadingEditor → editorReady → editing', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  assert.equal(editor.phase.value, 'loadingEditor');
  editor.applyEvent({type: 'did-finish-load', layer: 'editor', generation: editor.generation.value});
  assert.equal(editor.phase.value, 'editorReady');
  editor.applyEvent({type: 'did-finish-load', layer: 'page', generation: editor.generation.value});
  assert.equal(editor.phase.value, 'editing');
  assert.equal(editor.failureLayer.value, '');
  assert.equal(editor.phaseText.value, t('glideEditor.phaseEditing'));
});

test('编辑器就绪后才预填，且用相对代理路径（保 hash）', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  assert.equal(bridge.prefillRequests.length, 0, '编辑器还没就绪时不得预填（DOM 钩子不存在）');

  editor.applyEvent({type: 'did-finish-load', layer: 'editor', generation: editor.generation.value});
  await flush();
  assert.equal(bridge.prefillRequests.length, 1);
  assert.equal(bridge.prefillRequests[0].proxyPath, '/__glide_proxy__/notes?tab=theme#section');
  assert.equal(bridge.prefillRequests[0].editorOrigin, editor.editorOrigin.value);
  assert.equal(editor.prefillApplied.value, true);
  assert.equal(editor.prefillHint.value, '');
});

test('预填失败是 fail-soft：给手工粘贴提示，不改失败归属', async () => {
  const bridge = createFakeBridge({prefill: async () => ({ok: true, data: {applied: false}})});
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  editor.applyEvent({type: 'did-finish-load', layer: 'editor', generation: editor.generation.value});
  await flush();
  assert.equal(editor.prefillApplied.value, false);
  assert.match(editor.prefillHint.value, /\/__glide_proxy__\/notes\?tab=theme#section/);
  assert.equal(editor.phase.value, 'editorReady', '预填失败不得把阶段打回失败');
});

test('同一代重复编辑器完成事件只预填一次，包含预填在途的重复事件', async () => {
  let finishPrefill!: (result: GlideIpcResult<GlidePrefillResult>) => void;
  const bridge = createFakeBridge({prefill: () => new Promise((resolve) => { finishPrefill = resolve; })});
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  const attempt = editor.generation.value;
  editor.applyEvent({type: 'did-finish-load', layer: 'editor', generation: attempt});
  editor.applyEvent({type: 'did-finish-load', layer: 'editor', generation: attempt});
  assert.equal(bridge.prefillRequests.length, 1, '在途预填不能因重复完成事件重入');
  finishPrefill({ok: true, data: {applied: true}});
  await flush();
  editor.applyEvent({type: 'did-finish-load', layer: 'page', generation: attempt});
  editor.applyEvent({type: 'did-finish-load', layer: 'editor', generation: attempt});
  await flush();
  assert.equal(bridge.prefillRequests.length, 1, '成功后的重复事件不能重载画布');
  assert.equal(editor.phase.value, 'editing');

  await editor.enterEdit(ADDRESS, CONTEXT);
  editor.applyEvent({type: 'did-finish-load', layer: 'editor', generation: editor.generation.value});
  assert.equal(bridge.prefillRequests.length, 2, '显式换代后仍需初始化新编辑器');
  finishPrefill({ok: true, data: {applied: true}});
  await flush();
});

// ────────────────────────── 代次守卫 ──────────────────────────

test('旧代事件不改状态（变异靶点：删掉 generation 判断本用例必须变红）', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  const firstGeneration = editor.generation.value;
  const firstUrl = editor.editorUrl.value;

  // 第二次进入：换代，且换新的编辑器地址
  await editor.enterEdit(ADDRESS, CONTEXT);
  const secondGeneration = editor.generation.value;
  assert.notEqual(secondGeneration, firstGeneration);
  assert.notEqual(editor.editorUrl.value, firstUrl);

  // 上一代的迟到失败事件必须被丢弃
  editor.applyEvent({type: 'did-fail-load', layer: 'editor', errorCode: -27, generation: firstGeneration});
  assert.equal(editor.phase.value, 'loadingEditor', '旧代失败事件不得改当前阶段');
  assert.equal(editor.failureLayer.value, '');

  // 上一代的迟到成功事件同样无效
  editor.applyEvent({type: 'did-finish-load', layer: 'page', generation: firstGeneration});
  assert.equal(editor.phase.value, 'loadingEditor');
  assert.equal(editor.phase.value === 'editing', false);
});

test('浏览通道下的诊断事件不进入编辑状态机', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge);
  editor.applyEvent({type: 'did-fail-load', layer: 'editor', errorCode: -27, generation: editor.generation.value});
  assert.equal(editor.channel.value, 'browse');
  assert.equal(editor.phase.value, 'idle');
  assert.equal(editor.failureLayer.value, '');
});

// ────────────────────────── 退出与在途回执 ──────────────────────────

test('exitEdit：清空实例、换代、回到浏览，并调用一次 stop', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  const before = editor.generation.value;
  await editor.exitEdit();

  assert.equal(editor.channel.value, 'browse');
  assert.equal(editor.phase.value, 'idle');
  assert.equal(editor.editorUrl.value, '');
  assert.equal(editor.editorOrigin.value, '');
  assert.equal(editor.generation.value, before + 1, '退出必须换代');
  assert.ok(bridge.calls.includes('stop'));
  assert.equal(editor.writeUnconfirmedText.value, '');
});

test('exitEdit：stop 超时 → 明说「写入未确认」，不给成功字样', async () => {
  const bridge = createFakeBridge({
    stop: () => new Promise<GlideIpcResult<GlideStopResult>>(() => undefined),
  });
  const editor = createEditor(bridge, {stopTimeoutMs: 40});
  await editor.enterEdit(ADDRESS, CONTEXT);
  await editor.exitEdit();
  assert.notEqual(editor.writeUnconfirmedText.value, '');
  assert.match(editor.writeUnconfirmedText.value, /未确认/);
  assert.equal(editor.channel.value, 'browse');
});

test('exitEdit：主进程回报 writesUnconfirmed 时同样给未确认提示', async () => {
  const bridge = createFakeBridge({
    stop: async () => ({ok: true, data: {stopped: true, writesUnconfirmed: true}}),
  });
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  await editor.exitEdit();
  assert.match(editor.writeUnconfirmedText.value, /未确认/);
});

test('exitEdit 幂等：重复调用不会重复停服', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  const first = editor.exitEdit();
  const second = editor.exitEdit();
  await Promise.all([first, second]);
  assert.equal(bridge.calls.filter((call) => call === 'stop').length, 1);
});

// ────────────────────────── 服务状态推送 ──────────────────────────

test('applyServiceSnapshot：只认本实例 workspaceRoot，失败即归服务层', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  const snapshot = (overrides: Partial<GlideStatusSnapshot>): GlideStatusSnapshot => ({
    workspaceRoot: 'D:\\work\\sample',
    editorPort: editor.editorPort.value,
    editorUrl: editor.editorUrl.value,
    targetPort: editor.targetPort.value,
    state: 'ready',
    pid: 1234,
    version: '1.1.2',
    runtimeSource: 'electron',
    startedAt: 0,
    lastError: '',
    logPath: 'x.log',
    logTail: [],
    ...overrides,
  });

  // 别的实例的失败不得影响本实例
  editor.applyServiceSnapshot([snapshot({workspaceRoot: 'D:\\other', state: 'failed', lastError: 'SPAWN_FAILED'})]);
  assert.equal(editor.failureLayer.value, '');

  editor.applyServiceSnapshot([snapshot({state: 'failed', lastError: 'SPAWN_FAILED', logTail: ['line-1', 'line-2']})]);
  assert.equal(editor.serviceState.value, 'failed');
  assert.equal(editor.failureLayer.value, 'service');
  assert.equal(editor.phase.value, 'failed');
  assert.deepEqual([...editor.logTail.value], ['line-1', 'line-2']);
});

// ────────────────────────── 超时与重试 ──────────────────────────

test('编辑器层等待超时：只改提示、不销毁实例', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge, {timeoutMs: 20});
  await editor.enterEdit(ADDRESS, CONTEXT);
  await flush(40);
  assert.equal(editor.phase.value, 'timeout');
  assert.notEqual(editor.editorUrl.value, '', '超时不得销毁编辑器实例');
  assert.equal(editor.phaseText.value, t('glideEditor.phaseTimeout'));
  // 迟到的成功仍可推进状态（粘性口径，与阶段一一致）
  editor.applyEvent({type: 'did-finish-load', layer: 'editor', generation: editor.generation.value});
  assert.equal(editor.phase.value, 'editorReady');
});

test('retry：按上次的地址与会话重新进入一次', async () => {
  let attempt = 0;
  const bridge = createFakeBridge({
    start: async (request) => {
      attempt += 1;
      if (attempt === 1) {
        return {ok: false, error: 'boom', code: 'SPAWN_FAILED'};
      }
      return {
        ok: true,
        data: {
          editorUrl: 'http://127.0.0.1:7805/',
          editorPort: 7805,
          targetPort: Number(new URL(request.targetUrl).port),
          workspaceRoot: 'D:\\work\\sample',
          pid: 4242,
          version: '1.1.2',
          runtimeSource: 'electron',
        },
      };
    },
  });
  const editor = createEditor(bridge);
  await editor.enterEdit(ADDRESS, CONTEXT);
  assert.equal(editor.failureLayer.value, 'service');
  await editor.retry();
  assert.equal(editor.failureLayer.value, '');
  assert.equal(editor.phase.value, 'loadingEditor');
  assert.equal(bridge.startRequests.length, 2);
  assert.equal(bridge.startRequests[1].targetUrl, ADDRESS);
});

test('switchChannel：切 browse 走 exitEdit，切 edit 用注入的地址来源', async () => {
  const bridge = createFakeBridge();
  const editor = createEditor(bridge, {addressProvider: () => ADDRESS});
  await editor.enterEdit(ADDRESS, CONTEXT);
  await editor.switchChannel('browse');
  assert.equal(editor.channel.value, 'browse');
  await editor.switchChannel('edit', CONTEXT);
  assert.equal(editor.channel.value, 'edit');
  assert.equal(editor.phase.value, 'loadingEditor');
});

test('地址不合法 / 无会话：不进入编辑通道，交给宿主展示地址错误', async () => {
  const rejected: string[] = [];
  const bridge = createFakeBridge();
  const editor = createEditor(bridge, {onAddressRejected: (message: string) => rejected.push(message)});

  await editor.enterEdit('https://localhost:5199/', CONTEXT);
  assert.equal(editor.channel.value, 'browse');
  assert.equal(rejected.length, 1);
  assert.match(rejected[0], /https/);

  await editor.enterEdit(ADDRESS, {baseUrl: 'http://localhost:8088', sessionId: ''});
  assert.equal(editor.channel.value, 'browse');
  assert.match(rejected[1], /会话/);
  assert.equal(bridge.startRequests.length, 0, '校验不通过不得启动服务');
});

test('没有桥接（Web 端）：明确给「编辑通道不可用」，不假装成功', async () => {
  const editor = useGlideEditor({bridge: () => undefined, timeoutMs: 50});
  await editor.enterEdit(ADDRESS, CONTEXT);
  assert.equal(editor.phase.value, 'failed');
  assert.equal(editor.failureLayer.value, 'service');
  assert.match(editor.serviceError.value, /浏览通道不受影响/);
  assert.equal(editor.editorUrl.value, '');
});
