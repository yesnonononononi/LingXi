import test from 'node:test';
import assert from 'node:assert/strict';
import {SkillAPI} from '../src/services/skill';
import {useSkillList} from '../src/composables/useSkillList';
import {
  resolveChatSendDraft,
  resolveSkillInvocation,
  resolveTextAfterCommandSelect,
} from '../src/utils/chatCommand';
import http from '../src/services/interceptor';
import {t} from '../src/i18n';
import type {Result} from '../src/services/types';
import type {SkillVO} from '../src/types/chat';

/**
 * 技能清单只保留「加载」这一件事。
 *
 * <p>历史实现是个带 isOpen / searchQuery 的浮层状态机，于是输入区里长出了第二个技能框 ——
 * 点「+ → 技能」时新旧两个同时展开。现在清单由 `useSkillList` 提供、只由输入区的
 * 斜杠菜单（`/技能名`）渲染，这里的用例盯住加载语义（成功 / 失败码 / 异常 / 序号守卫）
 * 与 `/技能名` 调起语义，浮层形态不再有第二个实现。</p>
 */

function ok(skills: SkillVO[]): Result<SkillVO[]> {
  return { code: 1, data: skills };
}

test('SkillAPI.list 请求 GET /skill/list 并透传后端数据', async (t) => {
  const payload = ok([{ name: 'pdf', description: '处理 PDF 文件' }]);
  const get = t.mock.method(http, 'get', async () => payload);
  const res = await SkillAPI.list();
  assert.equal(get.mock.calls[0]!.arguments[0], '/skill/list');
  assert.equal(res.data![0]!.name, 'pdf');
});

test('load 拉取清单：成功后清掉错误态与加载态', async (t) => {
  t.mock.method(http, 'get', async () => ok([
    { name: 'pdf', description: '处理 PDF 文件' },
    { name: 'xlsx', description: '表格技能' },
  ]));
  const list = useSkillList();
  await list.load();
  assert.deepEqual(list.skills.value.map(s => s.name), ['pdf', 'xlsx']);
  assert.equal(list.loadError.value, '');
  assert.equal(list.isLoading.value, false);
});

test('后端返回失败码时清空清单并暴露错误文案', async (t) => {
  t.mock.method(http, 'get', async () => ({ code: 0, errMsg: '服务不可用' }));
  const list = useSkillList();
  await list.load();
  assert.deepEqual(list.skills.value, []);
  assert.equal(list.loadError.value, '服务不可用');
  assert.equal(list.isLoading.value, false);
});

test('请求异常时同样落错误态而不是抛出', async (t) => {
  t.mock.method(http, 'get', async () => { throw new Error('network down'); });
  const list = useSkillList();
  await list.load();
  assert.equal(list.loadError.value, 'network down');
});

test('旧请求的慢响应不得覆盖新一次加载（序号守卫）', async (t) => {
  let releaseFirst!: (value: Result<SkillVO[]>) => void;
  const gate = new Promise<Result<SkillVO[]>>(resolve => { releaseFirst = resolve; });
  const get = t.mock.method(http, 'get', async () => gate);
  const list = useSkillList();
  void list.load();
  await new Promise(resolve => setTimeout(resolve, 0));

  get.mock.mockImplementation(async () => ok([{ name: 'fresh', description: '新清单' }]));
  await list.load();
  assert.deepEqual(list.skills.value.map(s => s.name), ['fresh'], '新请求应已生效');

  // 旧请求此刻才回来，绝不能把 fresh 覆盖掉
  releaseFirst(ok([{ name: 'stale', description: '过期清单' }]));
  await new Promise(resolve => setTimeout(resolve, 0));
  assert.deepEqual(list.skills.value.map(s => s.name), ['fresh']);
  assert.equal(list.isLoading.value, false);
});

test('`/技能名 正文` 是技能调用：命中清单才带上技能，技能名从正文里剔掉', () => {
  const skills = ['ego-browser', 'algorithmic-art'];
  assert.deepEqual(resolveSkillInvocation('/ego-browser 打开页面', skills), {name: 'ego-browser', body: '打开页面'});
  assert.deepEqual(resolveSkillInvocation('/EGO-BROWSER', skills), {name: 'ego-browser', body: ''},
    '技能名大小写不敏感，返回清单里的规范写法');
  assert.equal(resolveSkillInvocation('/不存在 打开页面', skills), null, '不在清单里的名字不是技能调用');

  assert.deepEqual(resolveChatSendDraft('/ego-browser 打开页面', skills),
    {text: '打开页面', plan: false, command: null, skill: 'ego-browser'},
    '技能调用不进正文，也不当作 /plan 这类内置命令');
  assert.deepEqual(resolveChatSendDraft('/ego-browser 打开页面'),
    {text: '/ego-browser 打开页面', plan: false, command: null, skill: null},
    '清单里没有这个技能时正文原样发送，不得静默丢字');
  assert.equal(resolveChatSendDraft('/plan 正文', ['plan']).command, 'plan',
    '技能与内置命令同名时内置命令优先');
});

test('选中技能后的清空与内置命令同一判据：只删锚点到末尾那一段命令 token', () => {
  assert.equal(resolveTextAfterCommandSelect('/ego-browser', 0, ['ego-browser']), '',
    '整段只有 /技能名 时清空');
  assert.equal(resolveTextAfterCommandSelect('/ego', 0, ['ego-browser']), '',
    '还在筛选的技能名前缀同样不含正文');
  assert.equal(resolveTextAfterCommandSelect('/ego-browser 打开页面', 0, ['ego-browser']),
    '/ego-browser 打开页面', '技能名后面已经写了正文时一个字都不许动');
  assert.equal(resolveTextAfterCommandSelect('/ego-browser', 0), '/ego-browser',
    '技能名没有被当作内置命令时不得清空');
});

test('i18n 提供中英文技能文案且不是裸键名', () => {
  for (const key of ['chat.input.skillLoadFailed', 'chat.input.exitSkillTip', 'chat.input.externalUnsupportedBrowserSkill']) {
    assert.notEqual(t(key), key, `缺少文案: ${key}`);
  }
});
