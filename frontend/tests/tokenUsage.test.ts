import assert from 'node:assert/strict';
import test from 'node:test';
import {
    resolveCacheHitRate,
    resolveMessageTiming,
    resolveTokenUsage,
    resolveTotalTokens,
    resolveUncachedInputTokens
} from '../src/utils/tokenUsage';
import {TurnStreamReducer} from '../src/views/chat/turnStreamReducer';
import type {ChatMessage, ChatTurn} from '../src/types/chat';
import {createServer} from 'vite';
import {createSSRApp} from 'vue';
import {renderToString} from '@vue/server-renderer';
import {fileURLToPath} from 'node:url';
import {readFileSync} from 'node:fs';
import {parse as parseSfc} from '@vue/compiler-sfc';
import postcss from 'postcss';

const message: ChatMessage = {
  id: 'message-1', role: 'assistant', content: '', timestamp: 0,
  tokenInfo: { inputTokenCount: 100, outputTokenCount: 40, totalTokenCount: 140, cacheTokens: 70, reasoningTokens: 20 },
};

test('用量入口默认透明，只有 hover 和键盘聚焦才高亮', () => {
  const source = readFileSync(new URL('../src/components/chat/TokenUsagePopover.vue', import.meta.url), 'utf8');
  const { descriptor } = parseSfc(source);
  const css = postcss.parse(descriptor.styles.map(style => style.content).join('\n'));
  const backgrounds = new Map<string, string>();
  css.walkRules(rule => {
    rule.walkDecls('background', declaration => backgrounds.set(rule.selector, declaration.value));
  });
  // 明暗差异已由令牌承担，不再按 .dark 各写一套，因此只校验一套悬停规则。
  assert.equal(backgrounds.get('.usage-trigger'), 'transparent');
  const hoverSelector = '.usage-trigger:hover, .usage-trigger:focus-visible';
  assert.ok(backgrounds.has(hoverSelector));
  assert.notEqual(backgrounds.get(hoverSelector), 'transparent');
  const template = descriptor.template?.content ?? '';
  assert.ok(template.includes(':popovertarget="cardId"'));
  assert.ok(template.includes('popovertargetaction="toggle"'));
  assert.ok(!template.includes('@mouseenter'));
  assert.ok(!template.includes('@mouseleave'));
  assert.ok(!template.includes('@focus'));
  assert.ok(!template.includes('@blur'));
});

test('历史与实时用量保持同一明细，缓存和推理不重复计入总量', () => {
  const turn: ChatTurn = {
    turnId: 'turn-1', status: 'COMPLETED', inputTokens: 100, outputTokens: 40,
    totalTokens: 140, cacheTokens: 70, reasoningTokens: 20,
  };
  assert.deepEqual(resolveTokenUsage(turn, message), message.tokenInfo);
  assert.deepEqual(resolveTokenUsage(null, message), message.tokenInfo);
  // 摘要一项都没采集到（还没被回查刷新）时用气泡上同源的终态用量，不显示「暂无统计」。
  assert.deepEqual(resolveTokenUsage({ turnId: 'turn-2', status: 'COMPLETED' }, message), message.tokenInfo);
  assert.equal(resolveTotalTokens(message.tokenInfo!), 140);
  assert.equal(resolveTotalTokens({ inputTokenCount: 100, outputTokenCount: 40, cacheTokens: 70, reasoningTokens: 20 }), 140);
  assert.equal(resolveTotalTokens({ inputTokenCount: 100, cacheTokens: 70 }), null);
});

test('权威轮次的未知值不被气泡覆盖，真实 0 与未知可区分', () => {
  const turn: ChatTurn = { turnId: 'turn-1', status: 'CANCELLED', cacheTokens: 0, reasoningTokens: null };
  const usage = resolveTokenUsage(turn, message)!;
  assert.equal(usage.cacheTokens, 0);
  assert.equal(usage.reasoningTokens, null);
  assert.equal(usage.totalTokenCount, undefined);
  assert.equal(resolveTotalTokens(usage), null);
  assert.equal(resolveTotalTokens({ totalTokenCount: 0 }), 0);
  assert.equal(resolveTokenUsage(null, { ...message, tokenInfo: undefined }), null);
});

test('缓存命中率以总输入量为分母，未缓存输入为输入减缓存读取', () => {
  const usage = { inputTokenCount: 320577, outputTokenCount: 11580, totalTokenCount: 332157, cacheTokens: 312320 };
  assert.equal(resolveCacheHitRate(usage), 312320 / 320577);
  assert.equal((resolveCacheHitRate(usage)! * 100).toFixed(1), '97.4');
  assert.equal(resolveUncachedInputTokens(usage), 8257);
  assert.equal(resolveCacheHitRate({ inputTokenCount: 100, cacheTokens: 0 }), 0);
  assert.equal(resolveUncachedInputTokens({ inputTokenCount: 100, cacheTokens: 0 }), 100);
  for (const unknown of [null, {}, { inputTokenCount: 0, cacheTokens: 0 }, { inputTokenCount: 100 }, { cacheTokens: 20 }]) {
    assert.equal(resolveCacheHitRate(unknown), null);
  }
  assert.equal(resolveUncachedInputTokens(null), null);
  assert.equal(resolveUncachedInputTokens({ inputTokenCount: 100 }), null);
});

test('消息级时序：轮次优先，未终结前回退单轮指标；速度只取轮次算好的值', () => {
  const live = { ...message, roundMetrics: { firstTokenMillis: 400, outputMillis: 1200, generationMillis: 800, streaming: true } };
  // 轮次还没终结（modelMillis 空）：用单轮指标先显示，速度仍留空（前端不做除法）。
  assert.deepEqual(resolveMessageTiming(null, live), { modelMillis: 1200, firstTokenMillis: 400, tokensPerSecond: null });
  const turn: ChatTurn = { turnId: 'turn-1', status: 'COMPLETED', modelMillis: 3000, firstTokenMillis: 350, tokensPerSecond: 42.5 };
  assert.deepEqual(resolveMessageTiming(turn, live), { modelMillis: 3000, firstTokenMillis: 350, tokensPerSecond: 42.5 });
  // 非流式：没有首 token，是 null 而不是 0。
  const blocking = { ...message, roundMetrics: { firstTokenMillis: null, outputMillis: 600, generationMillis: 600, streaming: false } };
  assert.deepEqual(resolveMessageTiming(null, blocking), { modelMillis: 600, firstTokenMillis: null, tokensPerSecond: null });
  assert.equal(resolveMessageTiming(null, message), null);
});

test('AI_MESSAGE 的单轮时序与用量落到气泡，轮次快照到达后以轮次为准', () => {
  const messages: ChatMessage[] = [];
  const reducer = new TurnStreamReducer(messages, { sessionId: 'session-1' });
  const metrics = { firstTokenMillis: 400, outputMillis: 1200, generationMillis: 800, streaming: true };
  reducer.consume({ type: 'EXECUTION_STARTED', executionId: 'exec-1', metaData: { turnId: 'turn-1' } });
  reducer.consume({ type: 'PARTIAL_TEXT', responseId: 'r1', offset: 0, content: '回答', order: 1, metaData: { turnId: 'turn-1' } });
  reducer.consume({
    type: 'AI_MESSAGE', responseId: 'r1', text: '回答', thinking: '', order: 1,
    metrics, tokenUsage: message.tokenInfo, metaData: { turnId: 'turn-1' },
  });
  assert.deepEqual(messages[0].roundMetrics, metrics);
  assert.deepEqual(messages[0].tokenInfo, message.tokenInfo);
  assert.deepEqual(resolveTokenUsage({ turnId: 'turn-1', status: 'COMPLETED',
    inputTokens: 10, outputTokens: 20, totalTokens: 30 }, messages[0]),
    { inputTokenCount: 10, outputTokenCount: 20, totalTokenCount: 30, cacheTokens: undefined, reasoningTokens: undefined });
});

for (const type of ['EXECUTION_COMPLETED', 'EXECUTION_FAILED', 'EXECUTION_CANCELLED'] as const) {
  test(`${type} 实时保留五项用量，未采集不会补 0`, () => {
    const messages: ChatMessage[] = [];
    const reducer = new TurnStreamReducer(messages, { sessionId: 'session-1' });
    reducer.consume({ type: 'EXECUTION_STARTED', executionId: 'exec-1', metaData: { turnId: 'turn-1' } });
    reducer.consume({ type, executionId: 'exec-1', tokenInfo: message.tokenInfo, metaData: { turnId: 'turn-1' } });
    assert.deepEqual(messages[0].tokenInfo, message.tokenInfo);
    assert.equal(messages[0].isComplete, true);

    const unknownMessages: ChatMessage[] = [];
    const unknown = new TurnStreamReducer(unknownMessages, { sessionId: 'session-2' });
    unknown.consume({ type: 'EXECUTION_STARTED', executionId: 'exec-2', metaData: { turnId: 'turn-2' } });
    unknown.consume({ type, executionId: 'exec-2', tokenInfo: null, metaData: { turnId: 'turn-2' } });
    assert.equal(unknownMessages[0].tokenInfo, undefined);
  });
}

test('实际消息组件同时展示历史和实时明细，仅在组尾展示', async () => {
  const server = await createServer({
    root: fileURLToPath(new URL('..', import.meta.url)),
    server: { middlewareMode: true }, appType: 'custom',
    plugins: [{
      name: 'token-test-markdown', enforce: 'pre',
      // Markdown 净化依赖浏览器 DOM，本用例只验证消息工具栏。
      load(id) {
        if (id.replaceAll('\\', '/').endsWith('/MarkdownRenderer.vue')) return '<template><div /></template>';
      },
    }],
  });
  try {
    const component = (await server.ssrLoadModule('/src/components/chat/ChatMessageItem.vue')).default;
    const i18n = await server.ssrLoadModule('/src/i18n/index.ts');
    i18n.useI18n().locale.value = 'en-US';
    const props = { message: { ...message, content: '回答内容', isComplete: true }, isGroupTail: true };
    const live = await renderToString(createSSRApp(component, props));
    assert.ok(!/\btok\b/.test(live));
    for (const text of ['Round usage', 'Uncached input', '30 token', 'Cache read', '70 token', '70.0%', '40 token', 'including reasoning 20 token', 'popover="auto"']) {
      assert.ok(live.includes(text), `${text}: ${live}`);
    }
    const turn: ChatTurn = { turnId: 'turn-1', status: 'FAILED', inputTokens: 80,
      outputTokens: 30, totalTokens: 110, cacheTokens: 0, reasoningTokens: null,
      modelName: 'model-1', modelProvider: 'provider-1' };
    const history = await renderToString(createSSRApp(component, { ...props, turn }));
    assert.ok(history.includes('80 token'));
    assert.ok(history.includes('0.0%'));
    assert.ok(history.includes('including reasoning None'));
    assert.ok(history.includes('provider-1/model-1'));
    assert.ok(!history.includes('70 token'));
    const head = await renderToString(createSSRApp(component, { ...props, isGroupTail: false }));
    assert.ok(!head.includes('Round usage'));
    const { buildBubbleFromTurnView } = await server.ssrLoadModule('/src/views/chat/blockProjection.ts');
    const { AgentToolName } = await server.ssrLoadModule('/src/utils/toolNames.ts');
    // 气泡状态由视图投影写入，消息级 turnStatus 优先于组绑定摘要，所以「轮次在跑」必须
    // 用 RUNNING 视图建气泡；拿已终态的气泡配 RUNNING 的轮次摘要，是自相矛盾的夹具。
    const buildStaleToolBubble = (status: ChatTurn['status'], toolStatus: 'STARTED' | 'PROMISED') =>
      buildBubbleFromTurnView({
        sessionId: 'session-1', turnId: 'turn-1', status, viewVersion: '30',
        blocks: [
          { blockId: 'body', type: 'TEXT', order: 1, status: 'COMPLETE', isBody: true, text: '回答内容' },
          { blockId: 'tool:stale', type: 'TOOL', order: 2, status: toolStatus,
            toolCallId: 'stale', toolName: AgentToolName.ReadFile, arguments: '{}' },
        ],
      });
    for (const status of ['COMPLETED', 'FAILED', 'CANCELLED'] as const) {
      for (const toolStatus of ['STARTED', 'PROMISED'] as const) {
        const bubble = buildStaleToolBubble(status, toolStatus);
        assert.equal(bubble.toolCalls[0].status, toolStatus === 'STARTED' ? 'calling' : 'pending');
        const terminal = await renderToString(createSSRApp(component, {
          ...props, message: bubble, turn: { ...turn, status },
        }));
        assert.ok(terminal.includes('Round usage'), `${status}/${toolStatus} 残留工具不能隐藏底栏`);
        assert.ok(terminal.includes('80 token'), '必须使用已保存的轮次用量');
      }
    }
    for (const toolStatus of ['STARTED', 'PROMISED'] as const) {
      const runningBubble = buildStaleToolBubble('RUNNING', toolStatus);
      assert.equal(runningBubble.turnStatus, 'RUNNING');
      const active = await renderToString(createSSRApp(component, {
        ...props, message: runningBubble, turn: { ...turn, status: 'RUNNING' },
      }));
      assert.ok(!active.includes('Round usage'), `未决工具仍须阻止运行中的轮次提前展示底栏：${toolStatus}`);
    }
    const staleStream = await renderToString(createSSRApp(component, {
      ...props, turn: { ...turn, status: 'COMPLETED' },
      message: { ...props.message, isComplete: false, isThinking: true, isExploring: true },
      isLastAssistant: true, isSending: true,
    }));
    assert.ok(staleStream.includes('Round usage'), '迟到的流标记不能覆盖已确认的轮次终态');
    // 待发送队列接力：上一轮的摘要还没被回查刷新（仍是 RUNNING），气泡已经收到终态事件。
    // 统计栏读的是气泡上的权威状态，不能把刚结束的上一轮一直显示成「执行中」
    // （回查会被执行状态切换作废，见 useChatView 的 runStatus watcher）。
    const relayed = await renderToString(createSSRApp(component, {
      ...props, turn: { ...turn, status: 'RUNNING' },
      message: { ...props.message, isComplete: true, turnStatus: 'COMPLETED' },
    }));
    assert.ok(relayed.includes('>Completed<'), relayed);
    assert.ok(!relayed.includes('>Running<'), '摘要滞后不能把已结束的轮次念成执行中');
    i18n.useI18n().locale.value = 'zh-CN';
    const chinese = await renderToString(createSSRApp(component, props));
    for (const text of ['本轮用量', '提供方 / 模型', '缓存命中', '未缓存输入', '缓存读取', '70.0%', '其中推理 20 token']) {
      assert.ok(chinese.includes(text), text);
    }
    for (const status of ['CANCELLED', 'FAILED'] as const) {
      const terminalProps = {
        ...props,
        turn: { ...turn, status },
        message: { ...message, isComplete: true, cancelled: status === 'CANCELLED', failed: status === 'FAILED',
          thoughtSteps: [{ id: 'thought-1', title: '思考', content: '尚未产出正文', status: 'success' as const }] },
      };
      const terminal = await renderToString(createSSRApp(component, terminalProps));
      assert.ok(terminal.includes('本轮用量'), `${status} 只有思考内容也必须展示用量`);
      assert.ok(terminal.includes('110 token'), '必须展示轮次的真实累计用量');
      const terminalHead = await renderToString(createSSRApp(component, { ...terminalProps, isGroupTail: false }));
      assert.ok(!terminalHead.includes('本轮用量'), '终态仍然只在组尾展示');
      const running = await renderToString(createSSRApp(component, {
        ...terminalProps, turn: { ...turn, status: 'RUNNING' },
      }));
      assert.ok(!running.includes('本轮用量'), '运行态守卫不能被终态气泡标记绕过');
    }
  } finally {
    await server.close();
  }
});
