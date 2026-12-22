/**
 * 工具结果载荷解析单测（纯函数，不编译 SFC）。
 *
 * <p>只钉三类会静默出错的行为：信封解包、截断不算畸形、纯文本不臆断成对象。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {resolveToolResultPayload, stripExitCodeSuffix} from '../src/utils/toolResultPayload';

/** 收集执行期间的 console.warn，用于区分「预期降级」与「真畸形」。 */
function captureWarns(run: () => void): unknown[][] {
  const warns: unknown[][] = [];
  const original = console.warn;
  console.warn = (...args: unknown[]) => { warns.push(args); };
  try {
    run();
  } finally {
    console.warn = original;
  }
  return warns;
}

test('信封解包：{outcome,output} 只取正文，不当成结构化对象', () => {
  const payload = resolveToolResultPayload({result: JSON.stringify({outcome: 'SUCCEEDED', output: 'hello'})});
  assert.equal(payload.text, 'hello', '信封里的 output 才是可读正文');
  assert.equal(payload.json, null, '信封本身不是工具结果对象');
  assert.equal(payload.truncated, false);
});

test('结构化结果：JSON 回执解析成对象，正文保持原串', () => {
  const raw = JSON.stringify({path: 'a.ts', created: false, plusLines: 3, minusLines: 1, diffError: null});
  const payload = resolveToolResultPayload({result: raw});
  assert.equal(payload.json?.path, 'a.ts');
  assert.equal(payload.json?.plusLines, 3);
  assert.equal(payload.text, raw, '复制用的正文与原始结果一致');
});

test('截断：带 [OUTPUT_TRUNCATED] 时标记 truncated 且不按畸形告警', () => {
  const raw = '{"path":"a.ts","plusLines":3,"minusLi';
  const warns = captureWarns(() => {
    const payload = resolveToolResultPayload({result: `${raw}...[OUTPUT_TRUNCATED]...`});
    assert.equal(payload.truncated, true);
    assert.equal(payload.json, null, '被截断的 JSON 只能降级为 null，不能给半个对象');
  });
  assert.equal(warns.length, 0, '截断是预期降级，不得刷畸形告警');
});

test('畸形 JSON：降级为 null 且保留正文，告警带上下文', () => {
  const warns = captureWarns(() => {
    const payload = resolveToolResultPayload({result: '{"path": '});
    assert.equal(payload.json, null);
    assert.equal(payload.text, '{"path": ');
  });
  assert.equal(warns.length, 1, '真畸形必须留下一条告警，不能被静默吞掉');
  assert.match(String(warns[0][0]), /toolResult/, '告警标签要能定位到载荷层');
});

test('纯文本 / 空结果：原样返回，不做任何臆断', () => {
  const plain = resolveToolResultPayload({result: '队员: 工程师\n当前状态: RUNNING'});
  assert.equal(plain.text, '队员: 工程师\n当前状态: RUNNING');
  assert.equal(plain.json, null, '非 JSON 文本不得被解析成对象');

  const empty = resolveToolResultPayload({result: undefined});
  assert.equal(empty.text, '');
  assert.equal(empty.json, null);
  assert.equal(empty.truncated, false);
});

test('数组结果不当作对象（只接受 JSON 对象）', () => {
  const payload = resolveToolResultPayload({result: '[{"id":1}]'});
  assert.equal(payload.json, null, '顶层数组交给文本兜底，避免渲染器拿到意外形状');
});

test('命令回执剥掉尾部 Exiting code :N，正文中间的同名文本原样保留', () => {
  assert.equal(stripExitCodeSuffix('build ok\n\nExiting code :0'), 'build ok', '尾部后缀连同空行一起剥干净');
  assert.equal(stripExitCodeSuffix('Exiting code :-1'), '', '非零码同样剥掉，退出码走独立字段');
  assert.equal(
    stripExitCodeSuffix('build ok\n\nExiting code :0 (shell exit code; pipelines and scripts can mask failures)'),
    'build ok',
    '带括号语义说明的退出码行整行剥掉，正文不留提示碎片'
  );
  assert.equal(stripExitCodeSuffix('echo Exiting code :0 done'), 'echo Exiting code :0 done', '只吃尾部，正文中间的不许动');
  assert.equal(stripExitCodeSuffix('no suffix here'), 'no suffix here');
});
