/**
 * 模型 / 提供商「自定义请求头」的表单契约守卫。
 *
 * <p>盯四件事：编辑行与接口映射之间的双向转换（脱敏占位原样回传、「屏蔽同名头」提交空串）、
 * 提交前的名称 / 重复 / 取值校验、变量从菜单插到光标处（用户不必知道占位符写法），
 * 以及两份语言字典里都备齐了每个失败原因的文案。</p>
 */
import assert from 'node:assert/strict';
import test from 'node:test';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {MODEL_HEADER_MASKED_VALUE} from '../src/types/chat';
import {ModelAPI, ProviderAPI} from '../src/services/api';
import {t as translate} from '../src/i18n';
import {useModelsTab} from '../src/views/settings/tabs/useModelsTab';
import {
  HEADER_ERROR_MESSAGE_KEYS,
  ModelHeaderError,
  insertHeaderVariable,
  rowsFromHeaders,
  rowsToHeaders,
  variablesIn,
} from '../src/utils/modelRequestHeaders';

const read = (rel: string): string => readFileSync(resolve(process.cwd(), rel), 'utf8');

const stripComments = (source: string): string =>
  source.replace(/\/\*[\s\S]*?\*\//g, '').replace(/<!--[\s\S]*?-->/g, '');

const codeOf = (run: () => unknown): string => {
  try {
    run();
  } catch (error) {
    assert.ok(error instanceof ModelHeaderError, `应抛 ModelHeaderError，实际：${String(error)}`);
    return error.code;
  }
  assert.fail('应当抛出校验错误');
};

test('编辑行与接口映射双向转换：脱敏占位原样回传，空串还原成屏蔽开关', () => {
  assert.deepEqual(rowsFromHeaders(undefined), []);
  assert.deepEqual(rowsFromHeaders({'X-Tenant': 'acme', 'X-Api-Token': MODEL_HEADER_MASKED_VALUE}), [
    {name: 'X-Tenant', value: 'acme', suppressed: false},
    {name: 'X-Api-Token', value: MODEL_HEADER_MASKED_VALUE, suppressed: false},
  ]);
  assert.deepEqual(rowsFromHeaders({'X-Route': ''}), [{name: 'X-Route', value: '', suppressed: false}]);
  // 只有模型表单把空串认作「屏蔽同名头」；提供商表单里的空值就是空值，不让用户碰上改不了的开关。
  assert.deepEqual(rowsFromHeaders({'X-Route': ''}, {allowSuppress: true}),
    [{name: 'X-Route', value: '', suppressed: true}]);

  // 未改动的脱敏行原样回传；用户新加的空行与只填了空格的行直接忽略。
  const rows = rowsFromHeaders({'X-Api-Token': MODEL_HEADER_MASKED_VALUE, 'X-Tenant': 'acme'}, {allowSuppress: true});
  rows.push({name: '   ', value: '  ', suppressed: false});
  rows.push({name: 'X-Dynamic', value: 'exec-{{executionId}}', suppressed: false});
  assert.deepEqual(rowsToHeaders(rows), {
    'X-Api-Token': MODEL_HEADER_MASKED_VALUE,
    'X-Tenant': 'acme',
    'X-Dynamic': 'exec-{{executionId}}',
  });
});

test('「屏蔽同名头」只在模型表单提交空串，提供商表单不认这条语义', () => {
  const suppressed = [{name: 'X-Route', value: '', suppressed: true}];
  assert.deepEqual(rowsToHeaders(suppressed, {allowSuppress: true}), {'X-Route': ''});
  assert.equal(codeOf(() => rowsToHeaders(suppressed)), 'valueRequired');
  assert.equal(codeOf(() => rowsToHeaders([{name: 'X-Empty', value: '', suppressed: false}], {allowSuppress: true})),
    'valueRequired');
});

test('名称、重复与取值在提交前就被拦住', () => {
  assert.equal(codeOf(() => rowsToHeaders([{name: 'X Tenant', value: 'a', suppressed: false}])), 'nameFormat');
  assert.equal(codeOf(() => rowsToHeaders([{name: '', value: 'a', suppressed: false}])), 'nameFormat');
  assert.equal(codeOf(() => rowsToHeaders([{name: 'Content-Type', value: 'application/json', suppressed: false}])),
    'nameReserved');
  assert.equal(codeOf(() => rowsToHeaders([
    {name: 'X-Tenant', value: 'a', suppressed: false},
    {name: 'x-tenant', value: 'b', suppressed: false},
  ])), 'nameDuplicate');
  assert.equal(codeOf(() => rowsToHeaders([{name: 'X-Note', value: 'a\r\nX-Evil: 1', suppressed: false}])),
    'valueControlChar');
  assert.equal(codeOf(() => rowsToHeaders([{name: 'X-Dyn', value: '{{unknownVar}}', suppressed: false}])),
    'variableUnknown');
});

test('变量从菜单插到光标处，脱敏值一编辑就是全新取值', () => {
  assert.deepEqual(insertHeaderVariable('', 'sessionId'), {value: '{{sessionId}}', caret: '{{sessionId}}'.length});

  const inMiddle = insertHeaderVariable('exec--tail', 'executionId', 5);
  assert.equal(inMiddle.value, 'exec-{{executionId}}-tail');
  assert.equal(inMiddle.caret, 'exec-{{executionId}}'.length);

  assert.equal(insertHeaderVariable(MODEL_HEADER_MASKED_VALUE, 'rootSessionId').value, '{{rootSessionId}}');

  assert.deepEqual(variablesIn('exec-{{executionId}}-{{executionId}}-{{rootSessionId}}'),
    ['executionId', 'rootSessionId']);
  assert.deepEqual(variablesIn('acme'), []);
});

test('每个失败原因与变量标签在两份语言字典里都有文案', () => {
  const dict = read('src/i18n/messages.ts');
  // 金丝雀：先证明扫描器确实读到这份字典，否则「都在」可能假绿。
  assert.match(dict, /headerErrNameFormat:/, '未读到请求头校验文案');
  const keys = [
    ...Object.values(HEADER_ERROR_MESSAGE_KEYS).map(key => key.split('.').pop() as string),
    'requestHeadersLabel',
    'requestHeadersEmpty',
    'addRequestHeader',
    'removeRequestHeader',
    'headerSuppressLabel',
    'headerNameLabel',
    'headerValueLabel',
    'headerVariableButton',
    'headerVariableSessionId',
    'headerVariableRootSessionId',
    'headerVariableExecutionId',
  ];
  for (const key of keys) {
    const hits = dict.match(new RegExp(`\\b${key}:`, 'g')) ?? [];
    assert.equal(hits.length, 2, `文案键 ${key} 应在 zh-CN 与 en-US 各出现一次，实际 ${hits.length} 次`);
  }
});

test('表单接线：脱敏头原样回传，坏名字当场报错且不发请求', async t => {
  t.mock.method(ModelAPI, 'catalog', async () => ({code: 1, data: []}));
  t.mock.method(ProviderAPI, 'list', async () => ({code: 1, data: []}));
  t.mock.method(globalThis, 'setTimeout', (() => 1) as typeof setTimeout);
  t.mock.method(globalThis, 'clearTimeout', () => {});
  globalThis.window = globalThis as unknown as Window & typeof globalThis;

  const writes: Array<{headers?: Record<string, string>}> = [];
  t.mock.method(ProviderAPI, 'update', async (payload: {headers?: Record<string, string>}) => {
    writes.push(payload);
    return {code: 1};
  });
  const state = useModelsTab(() => {});
  state.startEditProvider({id: '10', name: '提供方', baseUrl: 'https://provider.invalid/v1',
    headers: {'X-Api-Token': MODEL_HEADER_MASKED_VALUE}});
  assert.equal(state.providerForm.value.headers.length, 1, '已有请求头应回填成编辑行');

  state.providerForm.value.headers.push({name: 'X Tenant', value: 'a', suppressed: false});
  await state.saveProviderForm();
  assert.deepEqual(writes, [], '名称不合规时不得提交');
  assert.equal(state.providerFormError.value,
    translate('settings.models.headerErrNameFormat', {name: 'X Tenant'}));

  state.providerForm.value.headers.pop();
  await state.saveProviderForm();
  assert.equal(writes[0].headers?.['X-Api-Token'], MODEL_HEADER_MASKED_VALUE, '未改动的脱敏值应原样回传');
});

test('两个表单都挂了同一个请求头编辑器，占位符写法只存在于工具模块', () => {
  const tab = read('src/views/settings/tabs/ModelsTab.vue');
  assert.match(tab, /<ModelHeaderEditor v-model="providerForm\.headers"/, '提供商表单未挂请求头编辑器');
  assert.match(tab, /<ModelHeaderEditor v-model="modelForm\.headers"\s+allow-suppress/, '模型表单未挂屏蔽同名头开关');

  const editor = stripComments(read('src/components/model/ModelHeaderEditor.vue'));
  assert.match(editor, /from '\.\.\/\.\.\/utils\/modelRequestHeaders'/);
  const script = editor.slice(0, editor.indexOf('</script>'));
  assert.doesNotMatch(script, /\{\{/, '编辑器脚本不得硬写占位符字面量，应由变量菜单经工具模块插入');
  assert.match(editor, /isMaskedHeaderValue/, '脱敏值必须经工具函数识别');
});
