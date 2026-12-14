/**
 * 模型页高级设置（流式输出 + 重试策略）单测。
 *
 * <p>盯三件事：输入区间不静默夹紧、两项配置一次请求落库（失败整体回滚）、
 * 以及「高级设置默认折叠、流式开关不再占列表主位」这条布局契约。</p>
 */
import assert from 'node:assert/strict';
import test from 'node:test';
import {readFileSync} from 'node:fs';
import {createPinia, setActivePinia} from 'pinia';
import {UserConfigAPI} from '../src/services/userConfig';
import {useUserConfigStore} from '../src/stores/userConfigStore';
import {
    parseRetryCount,
    parseRetryDelayMs,
    toDelaySeconds,
    useModelAdvancedSettings,
} from '../src/views/settings/tabs/useModelAdvancedSettings';
import {t as translate} from '../src/i18n';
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

test('重试输入只接受区间内的整数，越界返回 null 而不是夹紧', () => {
  assert.equal(parseRetryCount('0'), 0);
  assert.equal(parseRetryCount('10'), 10);
  assert.equal(parseRetryCount('11'), null);
  assert.equal(parseRetryCount('-1'), null);
  assert.equal(parseRetryCount('1.5'), null);
  assert.equal(parseRetryCount(''), null);

  assert.equal(parseRetryDelayMs('1'), 1000);
  assert.equal(parseRetryDelayMs('60'), 60000);
  assert.equal(parseRetryDelayMs('0'), null);
  assert.equal(parseRetryDelayMs('61'), null);
  assert.equal(toDelaySeconds(10000), 10);

  // `<input type="number">` 的 v-model 写回 number（清空才是空串），
  // 曾经按字符串实现对 number 调 trim() 直接抛 TypeError。
  assert.equal(parseRetryCount(5), 5);
  assert.equal(parseRetryCount(11), null);
  assert.equal(parseRetryCount(1.5), null);
  assert.equal(parseRetryDelayMs(10), 10000);
});

test('数字输入框回填的 number 草稿照样能保存', async (t) => {
  const writes: unknown[] = [];
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useModelAdvancedSettings();
  // 模拟用户在 number 输入框里改值：v-model 给到草稿的就是 number。
  state.retriesDraft.value = 4;
  state.delayDraft.value = 5;

  assert.equal(await state.saveRetries(), true);

  assert.deepEqual(writes, [{modelMaxRetries: 4, modelMaxRetryDelayMs: 5000}]);
});

test('保存重试配置只发一次请求，两个字段同批落库', async (t) => {
  const writes: unknown[] = [];
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useModelAdvancedSettings();
  state.retriesDraft.value = '5';
  state.delayDraft.value = '2';

  assert.equal(await state.saveRetries(), true);

  assert.deepEqual(writes, [{modelMaxRetries: 5, modelMaxRetryDelayMs: 2000}]);
  const store = useUserConfigStore();
  assert.equal(store.modelMaxRetries, 5);
  assert.equal(store.modelMaxRetryDelayMs, 2000);
  assert.equal(takeToast(), translate('settings.models.retrySaved'));
});

test('保存失败时两项一起回滚，不留下半套配置', async (t) => {
  t.mock.method(UserConfigAPI, 'updateCurrent', async () => ({code: 0}));
  const state = useModelAdvancedSettings();
  state.retriesDraft.value = '7';
  state.delayDraft.value = '3';

  assert.equal(await state.saveRetries(), false);

  const store = useUserConfigStore();
  assert.equal(store.modelMaxRetries, 3);
  assert.equal(store.modelMaxRetryDelayMs, 10000);
  assert.equal(takeToast(), translate('settings.models.retrySaveFailed'));
  // 草稿必须回到后端真值，否则输入框里还留着没生效的数字。
  assert.equal(state.retriesDraft.value, '3');
  assert.equal(state.delayDraft.value, '10');
});

test('非法输入不发请求，只给可见文案', async (t) => {
  const writes: unknown[] = [];
  t.mock.method(UserConfigAPI, 'updateCurrent', async (payload: unknown) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useModelAdvancedSettings();
  state.retriesDraft.value = '99';

  assert.equal(await state.saveRetries(), false);

  assert.deepEqual(writes, []);
  assert.equal(takeToast(), translate('settings.models.retryInvalid'));
});

test('高级设置默认折叠，流式开关不再占列表主位', () => {
  const advanced = readFileSync(
    new URL('../src/views/settings/tabs/ModelsAdvancedSettings.vue', import.meta.url), 'utf8');
  const tab = readFileSync(
    new URL('../src/views/settings/tabs/ModelsTab.vue', import.meta.url), 'utf8');

  const detailsTag = advanced.match(/<details[\s\S]*?data-testid="models-advanced-settings"[\s\S]*?>/);
  assert.ok(detailsTag, '高级设置区必须是 details 元素');
  assert.doesNotMatch(detailsTag[0], /\bopen\b/, '高级设置默认必须折叠');

  assert.match(advanced, /data-testid="stream-chat-switch"/);
  assert.match(advanced, /data-testid="model-retry-count"/);
  assert.match(advanced, /data-testid="model-retry-delay-seconds"/);

  assert.match(tab, /<ModelsAdvancedSettings \/>/);
  assert.doesNotMatch(tab, /data-testid="stream-chat-card"/, '列表顶部不再有独立流式卡片');
});
