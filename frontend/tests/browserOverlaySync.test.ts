import test from 'node:test';
import assert from 'node:assert/strict';
import type {PromptCardEntry} from '../src/utils/promptCardGroups';
import type {PromptCardData} from '../src/types/chat';
import {isDockedPendingCardEntry} from '../src/utils/promptCardGroups';
import {
  dispatchBrowserHudAction,
  formatBrowserWaitUserDecisionText,
  selectBrowserOverlayPayload,
} from '../src/views/chat/browserOverlaySync';

function makeEntry(overrides: Partial<PromptCardData>, responseId?: string): PromptCardEntry {
  const card: PromptCardData = {
    kind: 'BROWSER_WAIT_USER',
    toolCallId: 'tc-1',
    conversationId: 'conv-1',
    title: '等待页面操作',
    content: '请填写表单',
    status: 'pending',
    version: '1',
    pending: true,
    allowedActions: ['APPROVE', 'REJECT'],
    ...overrides,
  };
  return {id: card.toolCallId, card, responseId};
}

test('formatBrowserWaitUserDecisionText 拼装备注、tabId 与最新页面地址/标题', () => {
  const approved = formatBrowserWaitUserDecisionText({
    approved: true,
    note: '已绑定卡片',
    tabId: 'tab-deepseek',
    url: 'https://dashboard.instabox.sh/machines',
    title: 'Machines · instabox',
  });
  assert.equal(
    approved,
    '用户已完成浏览器页面操作。\n补充说明：已绑定卡片\n当前页面：Machines · instabox (https://dashboard.instabox.sh/machines)\n当前标签页：tab-deepseek',
  );

  const blankUrl = formatBrowserWaitUserDecisionText({
    approved: true,
    note: '',
    url: 'about:blank',
    title: '',
  });
  assert.equal(blankUrl, '用户已完成浏览器页面操作。');

  const cancelled = formatBrowserWaitUserDecisionText({
    approved: false,
    note: '稍后再填',
  });
  assert.equal(cancelled, '用户暂不继续：稍后再填');

  // 带 JWT 的验证地址一次就几 KB，回带时只留前缀
  const longUrl = `https://mail.example.com/verify?token=${'a'.repeat(3000)}`;
  const longUrlText = formatBrowserWaitUserDecisionText({
    approved: true,
    tabId: 'tab-1',
    url: longUrl,
    title: 'Verify',
  });
  assert.ok(longUrlText.includes(`(${longUrl.slice(0, 200)}...)`), '长页面地址只回带前 200 字符');
  assert.ok(!longUrlText.includes(longUrl), '整条长地址不得接回上下文');
});

test('selectBrowserOverlayPayload 按 BROWSER_WAIT_USER > BROWSER > 浏览器态 CHOICE 优先级选卡', () => {
  const choice = makeEntry({
    kind: 'CHOICE',
    toolCallId: 'tc-choice',
    content: '选哪一档？',
    options: ['medium', 'small'],
    allowedActions: ['ANSWER'],
  }, 'resp-1');
  const approval = makeEntry({
    kind: 'BROWSER',
    toolCallId: 'tc-browser',
    content: '填写并提交表单',
    target: 'Create Machine',
  });
  const waitUser = makeEntry({
    kind: 'BROWSER_WAIT_USER',
    toolCallId: 'tc-wait',
    content: '请完成表单填写',
  });

  // 非浏览器态不镜像 CHOICE
  assert.equal(
    selectBrowserOverlayPayload({entries: [choice], browserSessionActive: false}),
    null,
  );
  // 浏览器态镜像 CHOICE
  const choiceOverlay = selectBrowserOverlayPayload({entries: [choice], browserSessionActive: true});
  assert.equal(choiceOverlay?.kind, 'CHOICE');
  if (choiceOverlay?.kind === 'CHOICE') {
    assert.equal(choiceOverlay.questions.length, 1);
    assert.equal(choiceOverlay.questions[0].question, '选哪一档？');
  }
  // BROWSER 优先于 CHOICE
  const approvalOverlay = selectBrowserOverlayPayload({
    entries: [choice, approval],
    browserSessionActive: true,
  });
  assert.equal(approvalOverlay?.kind, 'BROWSER');
  // BROWSER_WAIT_USER 优先于全部
  const waitOverlay = selectBrowserOverlayPayload({
    entries: [choice, approval, waitUser],
    browserSessionActive: false,
  });
  assert.equal(waitOverlay?.kind, 'BROWSER_WAIT_USER');
});

test('dispatchBrowserHudAction 正确路由到 decideToolCall 与 answerChoices', async () => {
  const decided: any[] = [];
  const answered: any[] = [];
  const handlers = {
    decideToolCall: async (p: any) => {
      decided.push(p);
      return {} as any;
    },
    answerChoices: async (p: any) => {
      answered.push(p);
      return {} as any;
    },
    getActiveTab: () => ({
      id: 'tab-1',
      url: 'https://dashboard.instabox.sh/machines',
      title: 'Machines',
      favicon: '',
      loadState: 'loaded' as const,
      isLoading: false,
      errorCode: 0,
      errorDescription: '',
      canGoBack: false,
      canGoForward: false,
    }),
  };

  await dispatchBrowserHudAction(
    {
      kind: 'BROWSER_WAIT_USER',
      action: 'APPROVE',
      toolCallId: 'tc-wait',
      conversationId: 'conv-1',
      version: '2',
      text: '已填完',
    },
    handlers,
  );
  assert.equal(decided.length, 1);
  assert.equal(decided[0].action, 'APPROVE');
  assert.ok(decided[0].text.includes('已填完'));
  assert.ok(decided[0].text.includes('https://dashboard.instabox.sh/machines'));
  assert.ok(decided[0].text.includes('当前标签页：tab-1'));

  await dispatchBrowserHudAction(
    {
      kind: 'CHOICE_BATCH',
      conversationId: 'conv-1',
      responseId: 'resp-1',
      answers: [
        {toolCallId: 'c1', expectedVersion: '1', text: 'medium'},
        {toolCallId: 'c2', expectedVersion: '1', text: 'standard'},
      ],
    },
    handlers,
  );
  assert.equal(answered.length, 1);
  assert.equal(answered[0].responseId, 'resp-1');
  assert.equal(answered[0].answers.length, 2);
  assert.ok(answered[0].commandId.length > 0);
});

test('BROWSER_WAIT_USER 悬浮载荷原样透传版本与按钮门控字段', () => {
  const pending = makeEntry({toolCallId: 'tc-wait', version: '9'});
  const overlay = selectBrowserOverlayPayload({entries: [pending], browserSessionActive: false});
  assert.equal(overlay?.kind, 'BROWSER_WAIT_USER');
  if (overlay?.kind !== 'BROWSER_WAIT_USER') return;
  assert.equal(overlay.version, '9');
  assert.equal(overlay.canApprove, true);
  assert.equal(overlay.canReject, true);

  // 执行侧暂不可决策（allowedActions 为空）时不得让悬浮卡放出可点按钮
  const blocked = makeEntry({toolCallId: 'tc-blocked', allowedActions: []});
  const blockedOverlay = selectBrowserOverlayPayload({entries: [blocked], browserSessionActive: false});
  assert.equal(blockedOverlay?.kind, 'BROWSER_WAIT_USER');
  if (blockedOverlay?.kind !== 'BROWSER_WAIT_USER') return;
  assert.equal(blockedOverlay.canApprove, false);
  assert.equal(blockedOverlay.canReject, false);
});

test('BROWSER_WAIT_USER 待决卡片进入底部 Dock，保证左侧始终有提交入口', () => {
  assert.equal(isDockedPendingCardEntry(makeEntry({})), true);
  assert.equal(isDockedPendingCardEntry(makeEntry({status: 'completed', pending: false})), false);
});

test('dispatchBrowserHudAction 拒绝等待卡时不编造「已完成」文案，并保留备注', async () => {
  const decided: any[] = [];
  const handlers = {
    decideToolCall: async (p: any) => {
      decided.push(p);
      return {} as any;
    },
    answerChoices: async () => ({} as any),
    getActiveTab: () => undefined,
  };

  await dispatchBrowserHudAction(
    {
      kind: 'BROWSER_WAIT_USER',
      action: 'REJECT',
      toolCallId: 'tc-wait',
      conversationId: 'conv-1',
      version: '3',
      text: '稍后再填',
    },
    handlers,
  );
  assert.equal(decided.length, 1);
  assert.equal(decided[0].action, 'REJECT');
  assert.equal(decided[0].expectedVersion, '3');
  assert.ok(decided[0].text.includes('稍后再填'));
  assert.equal(decided[0].text.includes('已完成'), false, '拒绝分支不得输出完成语义');
});

test('dispatchBrowserHudAction 缺关键标识时不提交任何决策', async () => {
  const calls: string[] = [];
  const handlers = {
    decideToolCall: async () => {
      calls.push('decide');
      return {} as any;
    },
    answerChoices: async () => {
      calls.push('answer');
      return {} as any;
    },
    getActiveTab: () => undefined,
  };

  await dispatchBrowserHudAction(
    {kind: 'CHOICE_BATCH', conversationId: 'conv-1', responseId: '', answers: []},
    handlers,
  );
  await dispatchBrowserHudAction(
    {kind: 'CHOICE', action: 'ANSWER', toolCallId: 'c1', conversationId: 'conv-1', text: '   '},
    handlers,
  );
  await dispatchBrowserHudAction(
    {kind: 'BROWSER', action: 'APPROVE', toolCallId: '', conversationId: 'conv-1'},
    handlers,
  );
  assert.deepEqual(calls, []);
});
