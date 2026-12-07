/**
 * 工具展示名映射守卫。
 *
 * <p>后端下发的是机器名（{@code execute_command}、{@code list_mcp_tools}…），
 * 界面不得裸显。本文件锁定「工具名 → 用户可见中文名」这张映射表，
 * 并确保未登记 / MCP 动态工具一律走中文兜底。</p>
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {nextTick} from 'vue';
import {
    resolveToolCategory,
    resolveToolMeta,
    TOOL_CATEGORY,
    toolCategoryLabel,
    UNKNOWN_TOOL_LABEL,
    unwrapToolResultEnvelope
} from '../src/utils/toolMeta';
import {AgentToolName} from '../src/utils/toolNames';
import {setPreference} from '../src/i18n';

// 展示名随语言变化：本文件锁定中文口径，先把语言钉死为 zh-CN（不依赖运行环境 navigator）。
setPreference('zh-CN');
await nextTick();

/** 展示名 = 分类码 → 当前语言文案，UI 一律经此出口。 */
const label = (tool?: string | null): string => toolCategoryLabel(resolveToolCategory(tool));

test('已知固定工具全部映射为中文展示名，且不含英文下划线', () => {
  const expected: Array<[string, string]> = [
    [AgentToolName.ExecuteCommand, '执行命令'],
    [AgentToolName.ReadFile, '读取'],
    [AgentToolName.ReadDocument, '读取'],
    [AgentToolName.SearchFiles, '读取'],
    [AgentToolName.DeleteFile, '写入'],
    [AgentToolName.ReadImage, '读取'],
    [AgentToolName.EditFile, '写入'],
    [AgentToolName.WriteFile, '写入'],
    [AgentToolName.RequireChoice, '选择'],
    [AgentToolName.CreatePlan, '计划'],
    [AgentToolName.CallSubAgent, '子代理'],
    [AgentToolName.SendMailToAgent, '发送邮件'],
    [AgentToolName.PeekTeammateState, '查看队员状态'],
    [AgentToolName.CompactContext, '压缩上下文'],
    [AgentToolName.SearchTool, '检索工具'],
    [AgentToolName.ListMcpTools, '列举 MCP 工具'],
    [AgentToolName.ReadSkill, '读取技能'],
  ];
  for (const [tool, expectedLabel] of expected) {
    assert.equal(label(tool), expectedLabel, `${tool} 应映射为「${expectedLabel}」`);
  }
});

test('查看队员状态的工具行显示「查看<队员名>状态」，缺名兜底「队员」且绝不暴露 agentId', () => {
  const named = resolveToolMeta({
    toolName: AgentToolName.PeekTeammateState,
    args: { agentId: 211549880609832960, agentName: '开智码-开发工程师' },
  });
  assert.equal(named.category, TOOL_CATEGORY.PEEK);
  assert.equal(named.description, '查看开智码-开发工程师状态');

  // 模型没带 agentName：兜底「队员」，而不是退回泛化的「工具」
  const anonymous = resolveToolMeta({ toolName: AgentToolName.PeekTeammateState, args: { agentId: 211549880609832960 } });
  assert.equal(anonymous.description, '查看队员状态');

  // 空串 / 纯空白同样兜底（模型偶尔下发空字符串）
  const blank = resolveToolMeta({ toolName: AgentToolName.PeekTeammateState, args: { agentId: 12, agentName: '  ' } });
  assert.equal(blank.description, '查看队员状态');
  assert.ok(!blank.description.includes('12'), '不得把 agentId 当队员名');
});

test('读图工具以真实路径展示目标', () => {
  const meta = resolveToolMeta({ toolName: AgentToolName.ReadImage, args: { path: 'shots/example.png' } });
  assert.equal(meta.category, TOOL_CATEGORY.READ);
  assert.equal(meta.target, 'shots/example.png');
  assert.equal(meta.description, 'shots/example.png');
});

test('文件检索展示搜索关键词（路径不顶替关键词），删除按路径展示', () => {
  const scoped = resolveToolMeta({
    toolName: AgentToolName.SearchFiles,
    args: { pattern: 'class Foo', path: 'src/main' },
  });
  assert.equal(scoped.category, TOOL_CATEGORY.READ);
  assert.equal(scoped.target, 'class Foo');
  assert.ok(!scoped.target.includes('src/main'), '路径不得顶替搜索关键词');
  assert.equal(scoped.description, 'class Foo');

  // 没给目录也不影响展示：行头只认搜索关键词
  const wholeWorkspace = resolveToolMeta({ toolName: AgentToolName.SearchFiles, args: { pattern: 'needle' } });
  assert.equal(wholeWorkspace.target, 'needle');
  assert.equal(wholeWorkspace.description, 'needle');

  const deletion = resolveToolMeta({ toolName: AgentToolName.DeleteFile, args: { path: 'docs/old.md' } });
  assert.equal(deletion.category, TOOL_CATEGORY.WRITE);
  assert.equal(deletion.target, 'docs/old.md');
  assert.equal(deletion.description, 'docs/old.md');
});

test('整文件写入按路径展示，且与 edit_file 同属写入分类', () => {
  const created = resolveToolMeta({
    toolName: AgentToolName.WriteFile,
    args: { type: 'CREATE', path: 'docs/new.md', content: '正文' },
  });
  assert.equal(created.category, TOOL_CATEGORY.WRITE);
  assert.equal(created.target, 'docs/new.md');
  assert.equal(created.description, 'docs/new.md');
  // 该工具确实产生差异记录：分类必须是写入，否则行级 diff 与预览都不会出现。
  assert.equal(resolveToolCategory(AgentToolName.WriteFile), resolveToolCategory(AgentToolName.EditFile));
});

test('原生工具名绝不出现在展示名里（全量枚举扫描）', () => {
  for (const tool of Object.values(AgentToolName)) {
    const shown = label(tool);
    assert.ok(shown.length > 0, `${tool} 必须有展示名`);
    assert.ok(!shown.includes('_'), `${tool} 的展示名不得含下划线（裸显痕迹）: ${shown}`);
    assert.notEqual(shown, tool, `${tool} 不得原样回显`);
    // 分类码本身是稳定机器码，绝不能直接作为展示文案（必须再经 toolCategoryLabel）
    assert.notEqual(shown, resolveToolCategory(tool), `${tool} 的展示名不得等于分类码`);
  }
});

test('MCP 动态工具名走中文兜底，不裸显 mcp_xxx', () => {
  assert.equal(resolveToolCategory('mcp_filesystem_read_file'), UNKNOWN_TOOL_LABEL);
  assert.equal(resolveToolCategory('mcp__github__create_issue'), UNKNOWN_TOOL_LABEL);
  assert.equal(label('mcp_filesystem_read_file'), '工具');
});

test('未登记工具走统一中文兜底（不再是原生名）', () => {
  assert.equal(resolveToolCategory('some_future_tool'), UNKNOWN_TOOL_LABEL);
  assert.equal(resolveToolCategory('whatever'), UNKNOWN_TOOL_LABEL);
  assert.equal(label('some_future_tool'), '工具');
  assert.equal(label('whatever'), '工具');
});

test('空工具名返回空串（区别于「未知工具」）', () => {
  assert.equal(resolveToolCategory(''), '');
  assert.equal(resolveToolCategory(null), '');
  assert.equal(resolveToolCategory(undefined), '');
});

test('EXECUTE 信封解包：{outcome,output}/{outcome,reason} 解出正文，非信封原样返回', () => {
  // 标准成功信封 → 解出 output
  assert.equal(
    unwrapToolResultEnvelope('{"outcome":"SUCCEEDED","output":"# Summary\\n正文"}'),
    '# Summary\n正文'
  );
  // 失败信封（无 output 有 reason）→ 解出 reason
  assert.equal(
    unwrapToolResultEnvelope('{"outcome":"FAILED","reason":"连接超时"}'),
    '连接超时'
  );
  // 空 output 不吞掉原文
  assert.equal(unwrapToolResultEnvelope('{"outcome":"SUCCEEDED","output":""}'),
    '{"outcome":"SUCCEEDED","output":""}');
  // 非信封 JSON / 普通文本 / 非法 JSON 原样返回
  assert.equal(unwrapToolResultEnvelope('{"answer":42}'), '{"answer":42}');
  assert.equal(unwrapToolResultEnvelope('普通文本结果'), '普通文本结果');
  assert.equal(unwrapToolResultEnvelope('{not json'), '{not json');
  // 空值返回空串
  assert.equal(unwrapToolResultEnvelope(null), '');
  assert.equal(unwrapToolResultEnvelope(undefined), '');
});

test('分类常量为稳定机器码，展示名经 toolCategoryLabel 取用', () => {
  // 分类码不再等同于中文文案：展示一律走 toolCategoryLabel
  assert.equal(TOOL_CATEGORY.MCP_LIST, 'MCP_LIST');
  assert.equal(TOOL_CATEGORY.COMMAND, 'COMMAND');
  // 锁住「列举 MCP 工具」这条用户明确点名要的中文名
  assert.equal(toolCategoryLabel(TOOL_CATEGORY.MCP_LIST), '列举 MCP 工具');
  assert.equal(toolCategoryLabel(TOOL_CATEGORY.COMMAND), '执行命令');
});
