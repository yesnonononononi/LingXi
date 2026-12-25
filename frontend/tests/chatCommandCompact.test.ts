import test from 'node:test';
import assert from 'node:assert/strict';
import {
    cleanupMutantTemp,
    importMutantModule,
    type MutationTable,
    readMutantSource,
    readMutationFlag,
    replaceExportedFunction,
} from './support/mutantSource';

/**
 * `/compact` 的手工压缩命令契约。
 *
 * <p>三条语义逐条钉死：</p>
 * <ol>
 *   <li>它必须是「已知命令」—— 漏进白名单的话 `/compact` 会被当成一句普通提问发给模型；</li>
 *   <li>它不接受正文，带正文提交必须被拒绝而不是静默吞掉；</li>
 *   <li>菜单项 id 与白名单必须一一对应（命令面漂移是历史缺陷）。</li>
 * </ol>
 *
 * <p>变异自检：`--mutation=body-allowed`（去掉「不接受正文」判定）、
 * `--mutation=compact-unknown`（把 compact 从白名单里删掉）、
 * `--mutation=menu-missing`（改掉菜单项 id 制造漂移）。</p>
 */

const COMMAND_PARSER = 'src/utils/chatCommand.ts';
const INPUT_AREA = 'src/components/chat/ChatInputArea.vue';
const AGENT_API = 'src/services/agent.ts';
const CHAT_VIEW = 'src/views/chat/useChatView.ts';
const SESSION_CORE = 'src/views/chat/useSessionCore.ts';

/** 发送闸门的唯一形态：压缩在途与文件提及解析中都会改写正文，两者共用一个判定。 */
const SEND_GATE = 'if (props.isCompacting || fileMention.resolving.value) return false;';

const MUTATIONS: MutationTable = {
  // 注回缺陷：带正文也照常执行（正文被静默丢弃）
  'body-allowed': source => replaceExportedFunction(source, 'hasUnexpectedCommandBody',
    'export function hasUnexpectedCommandBody(draft: ChatCommandDraft | null): boolean {\n'
    + '  return draft !== null && false;\n'
    + '}\n'),
  // 注回缺陷：命令不在白名单里（/compact 会被当普通文本发给模型）
  'compact-unknown': source => {
    assert.ok(source.includes("  'compact',\n"), '补丁锚点失效：白名单里找不到 compact');
    return source.replace("  'compact',\n", '');
  },
  // 注回缺陷：菜单项 id 与白名单漂移
  'menu-missing': source => {
    assert.ok(source.includes("id: 'compact',"), '补丁锚点失效：找不到 compact 菜单项');
    return source.replace("id: 'compact',", "id: 'compact-typo',");
  },
  // 注回缺陷：压缩沿用实例默认超时（服务端压完写回了，客户端却把结果丢弃）
  'compact-default-timeout': source => {
    assert.ok(source.includes('{ timeout: COMPACT_TIMEOUT_MS },'), '补丁锚点失效：找不到压缩超时实参');
    return source.replace('{ timeout: COMPACT_TIMEOUT_MS },', 'undefined,');
  },
  // 注回缺陷：压缩在途照样允许发送（与写回上下文的操作抢同一份正文）
  'no-compact-gate': source => {
    assert.ok(source.includes(SEND_GATE), '补丁锚点失效：找不到发送闸门');
    return source.replace(SEND_GATE, 'void 0;');
  },
  // 注回缺陷：把后端拒绝文案包成普通 Error（历史缺陷：界面只剩「压缩失败」）
  'compact-swallow-errmsg': source => {
    const convert = '      const refusal = classifyResult(result);';
    assert.ok(source.includes(convert), '补丁锚点失效：找不到压缩拒绝的 ApiError 转换');
    // 锚点只取单行、不吃行尾：仓库里 CRLF/LF 混着，跨行的锚点会静默失配。
    return source
      .replace(convert,
        '      if (!result || !isOk(result.code)) throw new Error(result.errMsg || \'压缩失败\');')
      .replace(/[ \t]*if \(refusal\) throw refusal;[ \t]*\r?\n/, '');
  },
  // 注回缺陷：拒绝分支冒充「压缩完成」（环会被画成刚压过，而上下文其实没变）
  'compact-fake-compressed': source => {
    const anchor = "            phase: 'UPDATE',";
    assert.ok(source.includes(anchor), '补丁锚点失效：找不到拒绝分支的用量遥测相位');
    return source.replace(anchor, "            phase: 'SQUEEZE_COMPLETED',");
  },
};

const PARSER_MUTATIONS: MutationTable = {
  'body-allowed': MUTATIONS['body-allowed']!,
  'compact-unknown': MUTATIONS['compact-unknown']!,
};
const INPUT_AREA_MUTATIONS: MutationTable = {
  'menu-missing': MUTATIONS['menu-missing']!,
  'no-compact-gate': MUTATIONS['no-compact-gate']!,
};
const AGENT_MUTATIONS: MutationTable = {
  'compact-default-timeout': MUTATIONS['compact-default-timeout']!,
};
const CHAT_VIEW_MUTATIONS: MutationTable = {
  'compact-swallow-errmsg': MUTATIONS['compact-swallow-errmsg']!,
  'compact-fake-compressed': MUTATIONS['compact-fake-compressed']!,
};

const mutation = readMutationFlag();

interface ChatCommandModule {
  CHAT_COMMAND_NAMES: readonly string[];
  CHAT_COMMAND_NO_BODY: readonly string[];
  isChatCommandName: (name: string) => boolean;
  isBodylessChatCommand: (name: string) => boolean;
  hasUnexpectedCommandBody: (draft: {name: string; body: string} | null) => boolean;
  isCommandTokenOnly: (text: string) => boolean;
  resolveChatSendDraft: (text: string) => {text: string; plan: boolean; command: string | null};
}

let cachedParser: ChatCommandModule | null = null;
async function loadParser(): Promise<ChatCommandModule> {
  if (!cachedParser) {
    cachedParser = await importMutantModule<ChatCommandModule>(COMMAND_PARSER, mutation, PARSER_MUTATIONS);
  }
  return cachedParser;
}

test.after(() => {
  cleanupMutantTemp();
});

test('变异名必须在变异表内（防止变异静默失效）', () => {
  if (!mutation) {
    return;
  }
  assert.ok(MUTATIONS[mutation], `未知变异: ${mutation}`);
});

test('/compact 是已知命令：不带正文的提交被识别为 compact', async () => {
  const {isChatCommandName, resolveChatSendDraft} = await loadParser();
  assert.equal(isChatCommandName('compact'), true, '/compact 必须是已知命令，否则会被当普通文本发给模型');
  assert.equal(isChatCommandName('Compact'), true, '命令名判定大小写不敏感');

  const draft = resolveChatSendDraft('/compact');
  assert.equal(draft.command, 'compact', '必须识别出 compact 命令');
  assert.equal(draft.text, '', '纯命令没有正文');
  assert.equal(draft.plan, false, '/compact 不是 /plan 单轮指令');
});

test('/compact 带正文必须被拒绝（前端与后端各校验一次）', async () => {
  const {hasUnexpectedCommandBody, isBodylessChatCommand, resolveChatSendDraft} = await loadParser();
  assert.equal(isBodylessChatCommand('compact'), true, 'compact 属于「不接受正文」的命令');

  assert.equal(hasUnexpectedCommandBody({name: 'compact', body: '保留部署相关的部分'}), true,
    '带正文必须拒绝，否则正文被静默吞掉');
  assert.equal(hasUnexpectedCommandBody({name: 'compact', body: '   '}), false, '纯空白不算正文');
  assert.equal(hasUnexpectedCommandBody({name: 'compact', body: ''}), false, '空正文是合法提交');
  assert.equal(hasUnexpectedCommandBody(null), false, '普通文本不受影响');
  // 其它命令的正文照旧合法：只有白名单里的「不接受正文」命令才拦
  assert.equal(hasUnexpectedCommandBody({name: 'plan', body: '把这段重构成策略模式'}), false,
    '/plan 带正文是正常用法');
  assert.equal(hasUnexpectedCommandBody({name: 'agent', body: '用这个'}), false, '其它命令不受影响');

  // 提交层解析出的正文也要能被判定（真实调用路径：draft.text 就是命令之后的正文）
  const withBody = resolveChatSendDraft('/compact 保留部署相关的部分');
  assert.equal(withBody.command, 'compact', '带正文时仍能识别出命令名，判定才可能生效');
  assert.equal(withBody.text, '保留部署相关的部分', '正文原样解析出来，交给校验层判定');
});

test('整段 `/compact` 是一个命令 token：允许清空输入框', async () => {
  const {isCommandTokenOnly} = await loadParser();
  assert.equal(isCommandTokenOnly('/compact'), true, '纯命令提交后清空输入框不损失信息');
  assert.equal(isCommandTokenOnly('/comp'), true, '菜单筛选前缀也不含正文');
  assert.equal(isCommandTokenOnly('/compact 保留部署相关的部分'), false, '带正文时绝不允许清空');
});

test('前端提交前真的调用了正文校验（源码守卫）', () => {
  const source = readMutantSource(INPUT_AREA, mutation, INPUT_AREA_MUTATIONS);
  assert.ok(source.includes('hasUnexpectedCommandBody('), '提交路径必须调用统一的正文校验');
  const guard = extractIfBlock(source, 'if (hasUnexpectedCommandBody(');
  assert.ok(guard.includes('return'), '校验命中必须终止本次提交');
  assert.ok(guard.includes('focusInput()'), '拒绝后应把焦点还给输入框，正文留在原位');
});

test('菜单 id 与白名单不漂移：compact 两边都有', async () => {
  const {CHAT_COMMAND_NAMES, CHAT_COMMAND_NO_BODY} = await loadParser();
  const source = readMutantSource(INPUT_AREA, mutation, INPUT_AREA_MUTATIONS);
  assert.ok(CHAT_COMMAND_NAMES.includes('compact'), '白名单必须包含 compact');
  assert.ok(CHAT_COMMAND_NO_BODY.includes('compact'), '不接受正文的白名单必须包含 compact');
  assert.ok(source.includes("id: 'compact',"), '快捷指令菜单必须有 compact 项');
  assert.ok(source.includes("emit('compactContext')"), '菜单项必须派发 compactContext，由宿主调接口');
});

test('压缩请求必须显式放宽超时：默认 10s 会在服务端已写回后丢弃结果', () => {
  const source = readMutantSource(AGENT_API, mutation, AGENT_MUTATIONS);
  const call = extractIfBlock(source, 'static async compactContext(');
  assert.ok(call.includes('timeout: COMPACT_TIMEOUT_MS'),
    '压缩是同步模型调用，用实例默认超时会让「已压完并写回」的结果被客户端判定为失败');
  assert.ok(source.includes('const COMPACT_TIMEOUT_MS'), '超时预算必须是命名常量，不能在调用点写魔数');
});

test('压缩在途：有可见 loading，且发送被挡住', () => {
  const source = readMutantSource(INPUT_AREA, mutation, INPUT_AREA_MUTATIONS);
  assert.ok(source.includes('data-testid="chat-compact-loading"'), '压缩在途必须有可见状态行');
  assert.ok(source.includes("t('chat.compact.loading')"), 'loading 文案必须走 i18n');
  assert.ok(source.includes(SEND_GATE),
    '压缩在途不得进入可发送态：此时上下文正在被改写');
  assert.ok(source.includes('props.isCompacting) return;'), 'Enter 提交路径同样要被闸门挡住');
});

/** 取出 `if (...) { ... }` 的**语句块**（先配平圆括号，再配平大括号）。 */
function extractIfBlock(source: string, anchor: string): string {
  const start = source.indexOf(anchor);
  assert.ok(start >= 0, `锚点不存在: ${anchor}`);
  // 必须先把实参的圆括号配平：锚点后面第一对 `{}` 往往就是实参对象字面量，
  // 直接按大括号判块会把它当成语句块，于是「块里没有 return」这种假红。
  let paren = 0;
  let index = start + anchor.length - 1;
  for (; index < source.length; index += 1) {
    if (source[index] === '(') paren += 1;
    else if (source[index] === ')') {
      paren -= 1;
      if (paren === 0) break;
    }
  }
  assert.ok(index < source.length, `圆括号未配平: ${anchor}`);
  const open = source.indexOf('{', index);
  assert.ok(open >= index, `找不到语句块: ${anchor}`);
  let depth = 0;
  for (let i = open; i < source.length; i += 1) {
    if (source[i] === '{') depth += 1;
    else if (source[i] === '}') {
      depth -= 1;
      if (depth === 0) return source.slice(open, i + 1);
    }
  }
  return assert.fail(`花括号未配平: ${anchor}`);
}

/**
 * 被拒的压缩必须把后端的真实原因交给用户。
 *
 * <p>后端 `ClientException` 走 HTTP 200 + `Result.error(中文文案)`，例如
 * 「当前上下文用量仅 12.3%，未超过 20%，无需压缩」。这条回执一旦被包成普通 `Error`，
 * {@code resolveUserFacingMessage} 就认不出它是业务文案，退回兜底的「压缩失败」——
 * 用户只看到按钮点不动，真实原因（用量不足 / 会话在跑）全丢。
 * 只有转成带 `rawMessage` 的 `ApiError`，中文业务文案才会原样透出。</p>
 */
test('压缩被拒不吞后端文案：业务拒绝转 ApiError，而不是普通 Error', () => {
  const coreSource = readMutantSource(SESSION_CORE, mutation, CHAT_VIEW_MUTATIONS);
  const body = extractFunctionBody(coreSource, 'const handleCompactContext = async (): Promise<void> => {');
  assert.ok(body.includes('classifyResult(result)'), '业务拒绝必须转成带 rawMessage 的 ApiError');
  assert.ok(body.includes('if (refusal) throw refusal;'), '拒绝必须原样抛出，不能吞掉');
  assert.ok(!body.includes('new Error(result?.errMsg'), '把 errMsg 包成普通 Error 会被兜底文案吃掉');
  // 同一缺陷模式在「设置目标」上也要钉住：只修一处等于漏修。
  const viewSource = readMutantSource(CHAT_VIEW, mutation, CHAT_VIEW_MUTATIONS);
  const goal = extractFunctionBody(viewSource, 'const handleSetGoal = async (goalText: string): Promise<void> => {');
  assert.ok(goal.includes('classifyResult(result)'), '设置目标的拒绝同样要透出后端文案');
  assert.ok(!goal.includes('new Error(result?.errMsg'), '设置目标不得把 errMsg 包成普通 Error');
});

/** 取出一个箭头函数的**函数体**（按大括号配平，跳过引号与注释）。 */
function extractFunctionBody(source: string, anchor: string): string {
  const start = source.indexOf(anchor);
  assert.ok(start >= 0, `锚点不存在: ${anchor}`);
  const open = source.indexOf('{', start);
  assert.ok(open >= 0, `找不到函数体: ${anchor}`);
  let depth = 0;
  for (let index = open; index < source.length; index += 1) {
    const char = source[index];
    if (char === '\'' || char === '"' || char === '`') {
      const quote = char;
      for (index += 1; index < source.length; index += 1) {
        if (source[index] === '\\') { index += 1; continue; }
        if (source[index] === quote) break;
      }
      continue;
    }
    if (char === '{') depth += 1;
    else if (char === '}') {
      depth -= 1;
      if (depth === 0) return source.slice(open, index + 1);
    }
  }
  return assert.fail(`花括号未配平: ${anchor}`);
}

/**
 * 被拒的压缩也要把「后端刚量到的真实用量」刷回环上。
 *
 * <p>典型现场：用户刚压过一次（或推送丢了一帧），界面环还显示 60%，后端其实只剩 12%，
 * 于是点一次被拒一次，两次都只看到一句话。拒绝回执因此必须带 {@code tokensBefore /
 * maxTokens / ratio}，界面据此纠正读数 —— 但绝不能标成「已压缩」，那是在撒谎。</p>
 */
test('压缩被拒时把后端量到的真实用量刷回环上：只纠正用量，不冒充已压缩', () => {
  const source = readMutantSource(SESSION_CORE, mutation, CHAT_VIEW_MUTATIONS);
  const body = extractFunctionBody(source, 'const handleCompactContext = async (): Promise<void> => {');
  const refusalStart = body.indexOf('data?.compacted === false');
  assert.ok(refusalStart > 0, '找不到「本次没压缩」分支');
  const refusal = body.slice(refusalStart);
  assert.ok(refusal.includes('setContextUsage('), '拒绝回执里的真实用量必须刷到环上，否则用户只看到旧数字');
  assert.ok(refusal.includes("phase: 'UPDATE'"), '拒绝只纠正用量，相位必须是纯遥测');
  assert.ok(!refusal.includes("phase: 'SQUEEZE_COMPLETED'"), '没压缩却标成 SQUEEZE_COMPLETED 就是撒谎');
});
