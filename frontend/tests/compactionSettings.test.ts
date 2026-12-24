import assert from 'node:assert/strict';
import test from 'node:test';
import {createPinia, setActivePinia} from 'pinia';
import {UserConfigAPI} from '../src/services/userConfig';
import {ModelAPI} from '../src/services/model';
import {AgentAPI} from '../src/services/agent';
import {CompactionSettingsAPI} from '../src/services/compaction';
import {useCompactionTab} from '../src/views/settings/tabs/useCompactionTab';
import {CUSTOM_REASONING_EFFORT} from '../src/utils/enum';
import {t as translate} from '../src/i18n';
import {messages} from '../src/i18n/messages';
import {useToast} from '../src/composables/useToast';

function takeToast(): string | undefined {
  const {toasts, dismiss} = useToast();
  const message = toasts.value[toasts.value.length - 1]?.message;
  for (const item of [...toasts.value]) dismiss(item.id);
  return message;
}

test.beforeEach(() => {
  setActivePinia(createPinia());
  takeToast();
});

/** 一份「文本模型 + 无密钥模型 + 图片模型 + 朗读模型 + 转写模型」的目录：旁路下拉只该收下第一个。 */
const catalog = {
  code: 1,
  data: [{
    providerName: 'DeepSeek',
    models: [
      {id: 11, modelName: 'deepseek-flash', credentialConfigured: true},
      {id: 12, modelName: 'no-key', credentialConfigured: false},
      {id: 21, modelName: 'gpt-image', provider: 'default-image-model', credentialConfigured: true},
      // 旧数据只有框架 provider 名，按它回填成朗读
      {id: 31, modelName: 'tts-1', provider: 'default-audio-model', credentialConfigured: true},
      {id: 32, modelName: 'whisper-1', capability: 'AUDIO_TRANSCRIPTION', credentialConfigured: true},
    ],
  }],
};

function mockReads(t: any, config: Record<string, unknown>) {
  t.mock.method(UserConfigAPI, 'current', async () => ({code: 1, data: config}));
  // 全局配置载入要顺带对齐默认智能体的权限档位，这里给一份最小可用记录。
  t.mock.method(AgentAPI, 'defaultAgent', async () => ({code: 1, data: {id: 1, permissionMode: 'APPROVAL_REQUIRED'}}));
  t.mock.method(ModelAPI, 'catalog', async () => catalog);
  t.mock.method(CompactionSettingsAPI, 'params', async () => ({code: 1, data: {modelThreshold: 0.85}}));
}

test('旁路下拉只列凭据齐备的文本模型，「未配置」是空值项', async (t) => {
  mockReads(t, {});
  const state = useCompactionTab();
  await state.load();

  assert.deepEqual(state.bypassOptions.value.map(option => option.value), ['', '11']);
  assert.equal(state.bypassSelectedId.value, '');
  assert.equal(state.readyModelsEmpty.value, false);
});

test('选择旁路模型落库到 bypassModelId，选空则显式写 null', async (t) => {
  const writes: unknown[] = [];
  mockReads(t, {});
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useCompactionTab();
  await state.load();

  await state.chooseBypass('11');
  assert.deepEqual(writes[0], {bypassModelId: '11'});

  await state.chooseBypass('');
  assert.deepEqual(writes[1], {bypassModelId: null});
});

test('四个旁路开关各自独立落库，不与模型字段互相牵连', async (t) => {
  const writes: unknown[] = [];
  mockReads(t, {bypassModelId: '11'});
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useCompactionTab();
  await state.load();

  const byKey = new Map(state.bypassSwitches.value.map(item => [item.key, item]));
  await byKey.get('bypassCompaction')!.onToggle(true);
  await byKey.get('bypassPrediction')!.onToggle(true);
  await byKey.get('bypassSessionNaming')!.onToggle(true);
  await byKey.get('autoMemoryDistill')!.onToggle(true);

  assert.deepEqual(writes, [
    {bypassCompaction: true},
    {bypassPrediction: true},
    {bypassSessionNaming: true},
    {autoMemoryDistill: true},
  ]);
});

test('旁路思考强度：预设档位落值，「沿用全局」写回 null', async (t) => {
  const writes: unknown[] = [];
  mockReads(t, {bypassModelId: '11'});
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useCompactionTab();
  await state.load();

  // 首项是「沿用全局」（空值），预设档位与自定义入口都在同一张表里
  assert.equal(state.bypassEffortOptions.value[0].value, '');
  assert.equal(state.bypassEffortOptions.value.at(-1)?.value, CUSTOM_REASONING_EFFORT);
  assert.equal(state.bypassEffortMode.value, '', '未配旁路档位时回显沿用全局');

  await state.chooseBypassEffort('xhigh');
  await state.chooseBypassEffort('');
  assert.deepEqual(writes, [{bypassReasoningEffort: 'xhigh'}, {bypassReasoningEffort: null}]);
});

test('旁路思考强度：自定义强度按形态校验，合法才落库', async (t) => {
  const writes: unknown[] = [];
  mockReads(t, {bypassModelId: '11'});
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useCompactionTab();
  await state.load();

  await state.chooseBypassEffort(CUSTOM_REASONING_EFFORT);
  assert.equal(state.bypassEffortCustomVisible.value, true);

  state.bypassEffortDraft.value = 'two words';
  await state.confirmBypassEffortCustom();
  assert.equal(state.bypassEffortError.value, translate('reasoning.invalidWhitespace'));
  assert.deepEqual(writes, []);

  state.bypassEffortDraft.value = 'ultra';
  await state.confirmBypassEffortCustom();
  assert.deepEqual(writes, [{bypassReasoningEffort: 'ultra'}]);
  // 自定义强度不在选项表里：回显必须钉在「自定义…」，输入框继续展示存进去的值
  assert.equal(state.bypassEffortMode.value, CUSTOM_REASONING_EFFORT);
  assert.equal(state.bypassEffortCustomVisible.value, true);
  assert.equal(state.bypassEffortDraft.value, 'ultra');
});

test('旁路思考强度：已落库的自定义强度要能回显，切回预设后收起输入框', async (t) => {
  const writes: unknown[] = [];
  mockReads(t, {bypassModelId: '11', bypassReasoningEffort: 'ultra'});
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useCompactionTab();
  await state.load();

  assert.equal(state.bypassEffortMode.value, CUSTOM_REASONING_EFFORT, '自定义强度必须选中「自定义…」，否则下拉空白');
  assert.equal(state.bypassEffortCustomVisible.value, true);
  assert.equal(state.bypassEffortDraft.value, 'ultra');

  // 改输入框重新确认：覆盖旧的自定义强度
  state.bypassEffortDraft.value = 'high';
  await state.confirmBypassEffortCustom();
  assert.deepEqual(writes, [{bypassReasoningEffort: 'high'}]);
  assert.equal(state.bypassEffortMode.value, 'high', '输入命中预设后回到普通档位');
  assert.equal(state.bypassEffortCustomVisible.value, false);
});

test('开关开着但旁路模型没配：给出警告而不是拦截保存', async (t) => {
  mockReads(t, {bypassPrediction: true});
  const state = useCompactionTab();
  await state.load();

  assert.equal(state.bypassNotConfigured.value, true);
  assert.equal(translate('settings.compaction.bypassNotConfigured').length > 0, true);

  // 模型配好后警告消失：判据只有「模型是否配置」这一条。
  state.store.applyConfig({bypassModelId: '11', bypassPrediction: true});
  assert.equal(state.bypassNotConfigured.value, false);
});

test('选中的旁路模型缺少密钥或已不存在时分别提示', async (t) => {
  mockReads(t, {bypassModelId: '12'});
  const state = useCompactionTab();
  await state.load();
  assert.equal(state.bypassMissingKey.value, true);
  assert.equal(state.bypassUnavailable.value, true);

  state.store.applyConfig({bypassModelId: '999'});
  assert.equal(state.bypassMissingKey.value, false);
  assert.equal(state.bypassUnavailable.value, true);
});

test('生图模型与旁路模型互不串台，调用上限按 0~20 校验', async (t) => {
  const writes: unknown[] = [];
  mockReads(t, {imageModelId: '21', imageGenerationMaxCalls: 3});
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useCompactionTab();
  await state.load();

  assert.deepEqual(state.imageOptions.value.map(option => option.value), ['', '21']);
  await state.chooseImage('');
  assert.deepEqual(writes, [{imageModelId: null}]);
  state.imageLimitDraft.value = '2';
  await state.saveImageLimit();
  assert.deepEqual(writes[1], {imageGenerationMaxCalls: 2});
  state.imageLimitDraft.value = '21';
  await state.saveImageLimit();
  assert.equal(writes.length, 2);
  assert.equal(takeToast(), translate('settings.compaction.imageLimitError'));
});

test('语音模型两路各自落库，下拉只收本用途的模型', async (t) => {
  const writes: unknown[] = [];
  mockReads(t, {});
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useCompactionTab();
  await state.load();

  // 朗读只列「语音合成」行，转写只列「语音转写」行，两边不能互选
  assert.deepEqual(state.speechOptions.value.map(option => option.value), ['', '31']);
  assert.deepEqual(state.transcriptionOptions.value.map(option => option.value), ['', '32']);
  // 语音模型不得混进旁路下拉：一旦混进去，压缩就会拿一个念不了字的模型去跑
  assert.deepEqual(state.bypassOptions.value.map(option => option.value), ['', '11']);

  await state.chooseSpeech('31');
  await state.chooseTranscription('32');
  assert.deepEqual(writes, [{speechModelId: '31'}, {transcriptionModelId: '32'}]);
});

test('参数请求异常只影响高级设置，旁路模型仍可保存，重试能恢复', async (t) => {
  mockReads(t, {bypassModelId: '11'});
  let failure = false;
  t.mock.method(CompactionSettingsAPI, 'params', async () => {
    if (failure) throw new Error('HTTP 500');
    return {code: 1, data: {modelThreshold: 0.72, maxSummaryAttempts: 3, compactMaxTokens: 4096}};
  });
  const writes: unknown[] = [];
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useCompactionTab();
  await state.load();
  assert.equal(state.params.value?.compactMaxTokens, 4096);

  failure = true;
  await state.load();
  assert.equal(state.loadError.value, '');
  assert.equal(state.params.value, null);
  assert.equal(state.paramsError.value, translate('settings.compaction.loadFailed'));
  await state.chooseBypass('');
  assert.deepEqual(writes, [{bypassModelId: null}]);

  failure = false;
  await state.load();
  assert.equal(state.paramsError.value, '');
  assert.equal(state.params.value?.compactMaxTokens, 4096);
});

test('模型目录业务错误不能伪装成空目录', async (t) => {
  mockReads(t, {});
  const state = useCompactionTab();
  await state.load();
  assert.equal(state.loadError.value, '');
  t.mock.method(ModelAPI, 'catalog', async () => ({code: 0}));
  await state.load();
  assert.notEqual(state.loadError.value, '');
});

test('旁路配置的文案在中英两套里都有真值，没有漏键', () => {
  const keys = [
    'title', 'subtitle', 'back',
    'bypassTitle', 'bypassHelp', 'bypassChoose', 'bypassNone',
    'bypassNotConfigured', 'bypassUnavailable', 'bypassMissingKey',
    'bypassEffort', 'bypassEffortHelp', 'bypassEffortFollowGlobal',
    'switchCompaction', 'switchCompactionHelp',
    'switchPrediction', 'switchPredictionHelp',
    'switchSessionNaming', 'switchSessionNamingHelp',
    'switchMemoryDistill', 'switchMemoryDistillHelp',
    'sectionAdvanced', 'sectionAdvancedDesc',
    'threshold', 'thresholdHelp', 'attempts', 'attemptsHelp',
    'maxTokens', 'maxTokensHelp', 'unitTimes', 'unitTokens',
    'loading', 'loadFailed', 'retry', 'saveFailed', 'saved',
    'empty', 'emptyHelp', 'addModel',
    'imageTitle', 'imageHelp', 'imageChoose', 'imageDisabled',
    'imageLimit', 'imageLimitHelp', 'imageLimitError', 'imageUnavailable',
    'speechTitle', 'speechHelp', 'speechChoose', 'speechOff',
    'transcriptionChoose', 'transcriptionOff',
    'speechUnavailable', 'speechEmpty', 'speechEmptyHelp',
  ];
  for (const locale of ['zh-CN', 'en-US'] as const) {
    const dict = (messages[locale] as any).settings?.compaction as Record<string, string> | undefined;
    for (const key of keys) {
      assert.ok(dict && typeof dict[key] === 'string' && dict[key].length > 0,
        `${locale} 缺少 settings.compaction.${key}`);
    }
  }
});
