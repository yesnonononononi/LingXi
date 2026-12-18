import test from 'node:test';
import assert from 'node:assert/strict';
import {createPinia, setActivePinia} from 'pinia';
import ts from 'typescript';
import http from '../src/services/interceptor';
import {SessionAPI} from '../src/services/session';
import {toServerId} from '../src/utils/ids';
import {cleanupMutantTemp, type MutationTable, readMutantSource, readMutationFlag} from './support/mutantSource';

interface SaveCall {
  patch: Record<string, unknown>;
}

/** 被测源文件（相对前端根目录）与变异自检表：`--mutation=agent-id-number-coercion`。 */
const COLLABORATION = 'src/composables/useChatCollaboration.ts';
const MUTATIONS: MutationTable = {
  // 注回原缺陷：把选中的 agentId 转成 JS number，19 位雪花 id 当场被改号
  'agent-id-number-coercion': source => {
    const anchor = 'const id = toServerId(agentId);';
    assert.ok(source.includes(anchor), '补丁锚点失效：找不到 handleUpdateAgent 的 id 归一');
    return source.replace(anchor, 'const id = Number(agentId) || 0;');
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

/**
 * 只抽出 useChatCollaboration 里的 handleUpdateAgent 单独执行。
 *
 * <p>整只组合式会拉起会话订阅与提示层，跑在 node 环境里没有浏览器上下文；
 * 这里要验证的是它交给写入口的维度与 id 形态，抽取函数体即可覆盖。</p>
 */
function compileHandleUpdateAgent(source: string): string {
  const file = ts.createSourceFile('useChatCollaboration.ts', source, ts.ScriptTarget.Latest, true);
  let initializer: ts.Expression | undefined;
  const visit = (node: ts.Node): void => {
    if (ts.isVariableDeclaration(node) && node.name.getText(file) === 'handleUpdateAgent') {
      initializer = node.initializer;
    }
    ts.forEachChild(node, visit);
  };
  visit(file);
  assert.ok(initializer, 'useChatCollaboration 里应当存在 handleUpdateAgent');
  return ts.transpileModule(`const handleUpdateAgent = ${initializer.getText(file)};`, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.None },
  }).outputText;
}

function buildHandleUpdateAgent(calls: SaveCall[], sessionId: string | number | null = '1001') {
  const options = {sessionId: () => sessionId};
  const binding = {
    saveBinding: (patch: Record<string, unknown>): Promise<boolean> => {
      calls.push({patch});
      return Promise.resolve(true);
    },
  };
  const factory = new Function('options', 'binding', 'toServerId',
    `${compileHandleUpdateAgent(readMutantSource(COLLABORATION, mutation, MUTATIONS))}\nreturn handleUpdateAgent;`);
  return factory(options, binding, toServerId) as (agentId: string | number | null) => Promise<boolean>;
}

test('取消选中 Agent：一笔整写里显式清空执行体', async () => {
  const calls: SaveCall[] = [];
  await buildHandleUpdateAgent(calls)(null);

  assert.deepEqual(calls, [{patch: {executorAgentId: null}}],
    '解绑必须显式带 null（「清空这一维」），缺键与清空在写入口语义不同');
});

test('选中 Agent：19 位雪花 id 保持字符串，不被 Number() 改号，并同笔清空团队', async () => {
  const calls: SaveCall[] = [];
  const id = '2133756539641675777';
  await buildHandleUpdateAgent(calls)(id);

  assert.deepEqual(calls, [{patch: {executorAgentId: id, teamId: null}}],
    'id 必须保持十进制字符串：转 number 会变成另一个不存在的 Agent；团队与单 Agent 互斥');
});

test('执行绑定写接口落到 PUT /session/{id}/execution-binding，三个维度齐全', async (t) => {
  setActivePinia(createPinia());
  const requests: { url?: string; method?: string; data: unknown }[] = [];
  const previous = http.defaults.adapter;
  http.defaults.adapter = async config => {
    requests.push({url: config.url, method: config.method, data: JSON.parse(config.data)});
    return { data: {code: 1}, status: 200, statusText: 'OK', headers: {}, config };
  };
  t.after(() => { http.defaults.adapter = previous; });

  const id = '2133756539641675777';
  await SessionAPI.updateExecutionBinding('1001', {teamId: null, executorAgentId: id, permissionMode: 'FULL_ACCESS'});

  assert.deepEqual(requests, [{
    url: '/session/1001/execution-binding',
    method: 'put',
    data: {teamId: null, executorAgentId: id, permissionMode: 'FULL_ACCESS'},
  }], '三键必须同发：整笔覆盖语义下「缺键」与「清空」不对等');
});
