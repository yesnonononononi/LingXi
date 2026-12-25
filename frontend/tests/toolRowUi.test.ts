/**
 * 工具行纯函数单测（不编译 SFC）。
 *
 * <p>覆盖 `ProcessDetails.vue` 拆出的全部展示判定：头部元信息、diff 统计、状态文案、
 * 可展开判定、diff 文本块、路径清洗、思考标题归一。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {setPreference} from '../src/i18n';
import type {ToolCallTrace} from '../src/types/chat';
import {AgentToolName} from '../src/utils/toolNames';
import {TOOL_CATEGORY, hasFilePathTarget} from '../src/utils/toolMeta';
import {
    canExpandToolRow,
    cleanDisplayPath,
    formatExternalToolPayload,
  formatThoughtTitle,
    isMutationApplied,
    isToolInProgress,
    resolveToolRowDiff,
    resolveToolRowMeta,
    toolRowHeaderClass,
    toolStatusText,
    visibleDiffSides,
} from '../src/utils/toolRowUi';

setPreference('zh-CN');

/** 造一个工具调用轨迹。 */
function tool(name: string, extra: Partial<ToolCallTrace> = {}): ToolCallTrace {
  return { id: 'call-1', toolName: name, order: 0, status: 'success', ...extra };
}

test('resolveToolRowMeta：分类/目标/行范围来自 resolveToolMeta，detail 对命令工具取命令行', () => {
  const command = resolveToolRowMeta(tool(AgentToolName.ExecuteCommand,
    { query: JSON.stringify({ command: 'npm test', intention: '跑测试' }) }));
  assert.equal(command.category, TOOL_CATEGORY.COMMAND);
  assert.equal(command.detail, 'npm test', '命令工具的详情栏展示命令行');

  const read = resolveToolRowMeta(tool(AgentToolName.ReadFile, { args: { path: 'a.md', startLine: 2, endLine: 5 } }));
  assert.equal(read.category, TOOL_CATEGORY.READ);
  assert.equal(read.detail, read.description, '非命令工具的详情栏取描述');
  assert.match(read.target, /a\.md$/);
});

test('resolveToolRowMeta：文件类工具只显文件名，全路径进 tooltip；非路径目标原样展示', () => {
  const deep = 'src/main/java/com/summit/dp/workflow/infrastructure/goal/GoalAnchorInterceptor.java';
  const read = resolveToolRowMeta(tool(AgentToolName.ReadFile, { args: { path: deep } }));
  assert.equal(read.targetText, 'GoalAnchorInterceptor.java', '头部只留文件名，别让深路径把整行挤成省略号');
  assert.equal(read.targetTitle, deep, '完整路径进 tooltip，预览仍按全路径打开');

  // Windows 分隔符同样取末段
  const win = resolveToolRowMeta(tool(AgentToolName.WriteFile, { args: { path: 'D:\\repo\\docs\\plan.md' } }));
  assert.equal(win.targetText, 'plan.md');
  assert.equal(win.targetTitle, 'D:\\repo\\docs\\plan.md');

  // 目标不是路径的工具不许被拆：搜索关键词里的 `/` 会被误当成目录分隔符
  const search = resolveToolRowMeta(tool(AgentToolName.SearchFiles, { args: { pattern: 'a/b/c' } }));
  assert.equal(search.targetText, 'a/b/c');
  assert.equal(search.targetTitle, '', '没被截短就不挂 tooltip（悬停显示同一串是噪音）');
});

test('hasFilePathTarget：只认文件系统六件，其余工具的 target 即使像路径也不拆', () => {
  const fileSystemTools = [
    AgentToolName.ReadFile,
    AgentToolName.EditFile,
    AgentToolName.WriteFile,
    AgentToolName.DeleteFile,
    AgentToolName.ReadImage,
    AgentToolName.GenerateImage,
  ];
  for (const name of fileSystemTools) {
    assert.equal(hasFilePathTarget(name), true, `${name} 的目标是文件路径`);
  }

  // 这些工具的 target 也是「有值」的，但不是路径：拆了就是把关键词/篇名/工具名啃掉一段
  const nonPathTargets = [
    AgentToolName.SearchFiles,
    AgentToolName.LoadMemory,
    AgentToolName.WriteWiki,
    AgentToolName.EditWiki,
    AgentToolName.CallTool,
    AgentToolName.CreateScheduledTask,
    AgentToolName.ExecuteCommand,
  ];
  for (const name of nonPathTargets) {
    assert.equal(hasFilePathTarget(name), false, `${name} 的目标不是文件路径`);
  }

  assert.equal(hasFilePathTarget(undefined), false);
  assert.equal(hasFilePathTarget('mcp_some_server_read_file'), false, 'MCP 动态工具名不进这份清单');
});

test('resolveToolRowDiff：写入工具解析出增删行，读文件工具不给统计', () => {
  const edit = resolveToolRowDiff(tool(AgentToolName.EditFile, {
    result: JSON.stringify({ plusLines: 3, minusLines: 2 }),
  }));
  assert.deepEqual(edit, { plusLines: 3, minusLines: 2 });

  assert.equal(resolveToolRowDiff(tool(AgentToolName.ReadFile, { args: { path: 'a.md' } })), null,
    '读文件不是编辑工具，不给 diff');
  const broken = resolveToolRowDiff(tool(AgentToolName.EditFile, { result: 'not-json' }));
  assert.equal(broken, null, '解析失败返回 null 而不是 0 行');
});

test('toolStatusText：成功态不挂标记，pending/unknown 不得显示成成功或失败', () => {
  assert.deepEqual(toolStatusText('calling'), {label: '执行中', toneClass: 'lx-sweep-text'});
  assert.deepEqual(toolStatusText('pending'), {label: '等待决策', toneClass: 'text-lx-warning'});
  assert.deepEqual(toolStatusText('failed'), {label: '失败', toneClass: 'text-lx-danger'});
  assert.deepEqual(toolStatusText('unknown'), {label: '状态未知', toneClass: 'text-lx-muted'});
  assert.equal(toolStatusText('success'), null, '成功是常态，不挂标记');
  assert.equal(toolStatusText(undefined), null);
});

test('isToolInProgress：只有 calling / pending 算进行中', () => {
  assert.equal(isToolInProgress('calling'), true);
  assert.equal(isToolInProgress('pending'), true);
  assert.equal(isToolInProgress('success'), false);
  assert.equal(isToolInProgress(undefined), false);
});

test('canExpandToolRow：读文件没有详情，其余工具保留详情', () => {
  assert.equal(canExpandToolRow(AgentToolName.ReadFile), false);
  assert.equal(canExpandToolRow(AgentToolName.EditFile), true);
  assert.equal(canExpandToolRow(AgentToolName.ExecuteCommand), true);
  assert.equal(canExpandToolRow(undefined), false);
});

test('canExpandToolRow：编辑类工具未终结前不给展开（详情是按半截参数渲染的 diff）', () => {
  assert.equal(canExpandToolRow(AgentToolName.EditFile, 'calling'), false);
  assert.equal(canExpandToolRow(AgentToolName.EditFile, 'pending'), false);
  assert.equal(canExpandToolRow(AgentToolName.EditFile, 'success'), true);
  assert.equal(canExpandToolRow(AgentToolName.WriteFile, 'calling'), false);
  assert.equal(canExpandToolRow(AgentToolName.WriteFile, 'failed'), true);
  // 非编辑类工具不受这条规则影响
  assert.equal(canExpandToolRow(AgentToolName.ExecuteCommand, 'calling'), true);
});

test('isMutationApplied：只有 success 算改动落盘，失败与无结论都不算', () => {
  assert.equal(isMutationApplied('success'), true);
  // 这三态一行都没写：按入参画 diff 等于告诉用户文件变了
  assert.equal(isMutationApplied('failed'), false);
  assert.equal(isMutationApplied('unknown'), false);
  assert.equal(isMutationApplied('calling'), false);
  assert.equal(isMutationApplied('pending'), false);
  assert.equal(isMutationApplied(undefined), false);
});

test('toolRowHeaderClass：不可展开的行没有「可点」的视觉暗示', () => {
  assert.deepEqual(toolRowHeaderClass(tool(AgentToolName.ReadFile), true),
    ['text-lx-secondary', 'cursor-default']);
  assert.deepEqual(toolRowHeaderClass(tool(AgentToolName.EditFile), false),
    ['text-lx-tertiary', 'cursor-pointer hover:text-lx-primary']);
});

test('cleanDisplayPath：剥掉尾部 (+N -M) 统计后缀并去空白', () => {
  assert.equal(cleanDisplayPath('D:\\repo\\mcp.json (+3 -2)'), 'D:\\repo\\mcp.json');
  assert.equal(cleanDisplayPath('  跑测试  '), '跑测试');
  assert.equal(cleanDisplayPath(undefined), '');
});

test('formatThoughtTitle：后端各种「思考」标题统一成深度思考，自定义标题原样保留', async () => {
  for (const raw of ['Thought for', 'Thought', 'thought for', '思考', '思考过程', '']) {
    assert.equal(formatThoughtTitle(raw), '深度思考', `原标题「${raw}」应归一到深度思考`);
  }
  assert.equal(formatThoughtTitle('  排查依赖  '), '排查依赖');

  setPreference('en-US');
  const { nextTick } = await import('vue');
  await nextTick();
  assert.equal(formatThoughtTitle('思考'), 'Deep thinking', '英文环境取英文文案');
  assert.equal(formatThoughtTitle('Thinking'), 'Deep thinking', '英文环境 Thinking 同样归一到 Deep thinking');
  setPreference('zh-CN');
  await nextTick();
});

test('parseToolDiffFromResult：纯文本错误提示不误报 JSON 解析告警，畸形 JSON 对象仍告警', async () => {
  const { parseToolDiffFromResult } = await import('../src/utils/toolDiff');
  const warnings: unknown[][] = [];
  const origWarn = console.warn;
  console.warn = (...args: unknown[]) => { warnings.push(args); };
  try {
    assert.deepEqual(
      parseToolDiffFromResult('插入位置的锚点不能为空', 'toolDiff'),
      { plusLines: null, minusLines: null },
    );
    assert.deepEqual(
      parseToolDiffFromResult(JSON.stringify({ outcome: 'ERROR', output: '写入文件失败: 文件写入类型不能为空' }), 'toolDiff'),
      { plusLines: null, minusLines: null },
    );
    assert.equal(warnings.length, 0, '纯文本错误不应触发 JSON 解析告警');

    assert.deepEqual(
      parseToolDiffFromResult('{brokenJson', 'toolDiff'),
      { plusLines: null, minusLines: null },
    );
    assert.equal(warnings.length, 1, '真正的畸形 JSON 对象仍应输出解析告警');
  } finally {
    console.warn = origWarn;
  }
});

test('visibleDiffSides：0 侧不单独出现，两侧都为 0 整块不显示', () => {
  // 主过程行与子会话抽屉共用这一处口径：同一份数据不能两处长成两个样子
  assert.deepEqual(visibleDiffSides({plusLines: 5, minusLines: 2}), {plusLines: 5, minusLines: 2});
  assert.deepEqual(visibleDiffSides({plusLines: 0, minusLines: 3}), {plusLines: undefined, minusLines: 3});
  assert.deepEqual(visibleDiffSides({plusLines: 4, minusLines: 0}), {plusLines: 4, minusLines: undefined});
  assert.equal(visibleDiffSides({plusLines: 0, minusLines: 0}), null, '没有改动就不显示 +0 −0');
  assert.equal(visibleDiffSides(null), null);
});

test('外部 ACP 工具隔离：同名工具不套内置元信息/diff/折叠限制，且格式化原始 JSON', () => {
  const externalRead = {
    ...tool(AgentToolName.ReadFile, { args: { path: 'D:\\repo\\a.ts' }, status: 'calling' }),
    isExternal: true,
  };
  assert.equal(canExpandToolRow(externalRead.toolName, externalRead.status, externalRead.isExternal), true);
  assert.equal(resolveToolRowMeta(externalRead).targetText, '');
  assert.equal(resolveToolRowDiff(externalRead), null);
  assert.equal(formatExternalToolPayload('{"a":1}'), '{\n  "a": 1\n}');
  assert.equal(formatExternalToolPayload('plain text'), 'plain text');
});
