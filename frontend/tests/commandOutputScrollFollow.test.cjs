const test = require('node:test');
const assert = require('node:assert/strict');
const { reactive, nextTick } = require('vue');
const harness = require('./support/chatProcessHarness.cjs');
const { find, mountComponent } = harness;

/**
 * 终端命令输出框（CommandOutputResult.vue）的流式贴底跟随契约。
 *
 * <p>覆盖：运行中首次溢出贴底、流式增量持续贴底、用户上滑接管停止贴底、
 * 用户滚回底部恢复跟随以及终态到达时补齐最后一段增量；同时验证已完成的
 * 历史命令输出展开时停在顶部。</p>
 */
const CommandOutputResult = harness.componentFromSrc('components/chat/process/toolResult/CommandOutputResult.vue', {
  compileId: 'command-output-scroll-follow',
});

/** 等待 post-watch 与一帧 rAF 贴底调度落定。 */
async function flushFrame() {
  await nextTick();
  await new Promise(resolve => setTimeout(resolve, 20));
  await nextTick();
}

function makeProps(status, text) {
  return reactive({
    tool: {
      id: 'call-1',
      toolName: 'execute_command',
      status,
      result: text,
    },
    payload: {
      text,
      json: null,
      truncated: false,
    },
    meta: null,
    isDark: false,
  });
}

test('运行中的命令输出流式增长时贴底跟随，用户上滑后停止抢位置，滚回底部恢复到终态', async t => {
  const props = makeProps('calling', 'line 1\nline 2\n');
  const root = mountComponent(t, CommandOutputResult, props, { raf: true });

  const pre = find(root, node => node.tag === 'pre');
  assert.ok(pre, '必须渲染命令输出 pre 容器');

  // 模拟挂载后首屏内容即超出 max-h-[380px]：rAF 补帧应将其贴到底部
  pre.scrollTop = 0;
  pre.scrollHeight = 900;
  pre.clientHeight = 380;
  await flushFrame();
  assert.equal(pre.scrollTop, 520, '运行中命令首次溢出必须贴底');

  // 流式增量追加内容
  props.tool.result = 'line 1\nline 2\nline 3\nline 4\n';
  props.payload.text = props.tool.result;
  pre.scrollHeight = 1300;
  await flushFrame();
  assert.equal(pre.scrollTop, 920, '跟随状态下流式增量必须继续贴底');

  // 用户主动上滑阅读前文 → 停止贴底
  pre.scrollTop = 300;
  pre.props.onScroll({ target: pre });
  props.tool.result += 'line 5\nline 6\n';
  props.payload.text = props.tool.result;
  pre.scrollHeight = 1700;
  await flushFrame();
  assert.equal(pre.scrollTop, 300, '用户上滑后新增量不得抢回底部');

  // 用户手动滚回底部附近，随后命令终态到达 → 恢复跟随并落到最终底部
  pre.scrollTop = 1320;
  pre.props.onScroll({ target: pre });
  props.tool.status = 'success';
  props.tool.exitCode = 0;
  props.tool.result += 'done\n';
  props.payload.text = props.tool.result;
  pre.scrollHeight = 2000;
  await flushFrame();
  assert.equal(pre.scrollTop, 1620, '滚回底部后终态输出应跟随到底部');
});

test('已完成的历史命令输出挂载后保持在顶部而不自动滚到底部', async t => {
  const props = makeProps('success', 'finished line 1\nfinished line 2\n');
  props.tool.exitCode = 0;
  const root = mountComponent(t, CommandOutputResult, props, { raf: true });

  const pre = find(root, node => node.tag === 'pre');
  assert.ok(pre, '必须渲染命令输出 pre 容器');

  pre.scrollTop = 0;
  pre.scrollHeight = 900;
  pre.clientHeight = 380;
  await flushFrame();
  assert.equal(pre.scrollTop, 0, '已完成的历史命令输出应停留在顶部');
});
