import {t, useI18n} from '../i18n';
import {AgentToolName} from './toolNames';

export interface ToolDisplayName {
  readonly fullName: string;
  readonly renderName: string;
}

const { locale } = useI18n();

// 语言在读取时解析，切换语言后已加载的工具列表也会同步更新。
function defineToolName(chinese: string, english: string, renderKey: string): ToolDisplayName {
  return {
    get fullName() { return locale.value === 'en-US' ? english : chinese; },
    get renderName() { return t(renderKey); },
  };
}

/** 完整名用于工具配置，短渲染名用于流式调用展示；键始终是后端工具标识。 */
export const TOOL_DISPLAY_NAMES: ReadonlyMap<AgentToolName, ToolDisplayName> = new Map([
  // read_file 短名独立成「读取文件」：READ 分类文案只有「读取」，光看动词分不出在读什么
  [AgentToolName.ReadFile, defineToolName('读取文件', 'Read file', 'tool.category.fileRead')],
  [AgentToolName.ReadDocument, defineToolName('读取文档', 'Read document', 'tool.category.docRead')],
  // 检索文件内容的短名独立成「检索文件」，避免与记忆检索、工具检索在流式工具行上同文案
  [AgentToolName.SearchFiles, defineToolName('检索文件内容', 'Search file contents', 'tool.category.fileSearch')],
  // 记忆读取的渲染名独立成「读取记忆」，避免与 read_file 的「读取文件」只差宾语
  [AgentToolName.LoadMemory, defineToolName('读取项目记忆', 'Read project memory', 'tool.category.memoryRead')],
  // 项目记忆检索的渲染名独立成「检索记忆」，避免与 search_tool（检索工具）在流式工具行上同文案
  [AgentToolName.SearchWiki, defineToolName('检索项目记忆', 'Search project memory', 'tool.category.memorySearch')],
  // 项目记忆写入的渲染名独立成「写入记忆」，避免与 write_file（写入文件）在流式工具行上同文案
  [AgentToolName.WriteWiki, defineToolName('写入项目记忆', 'Write project memory', 'tool.category.memoryWrite')],
  // 项目记忆的局部修改独立成「编辑记忆」：与 edit_file（编辑文件）区分，也不与「写入记忆」撞名
  [AgentToolName.EditWiki, defineToolName('编辑项目记忆', 'Edit project memory', 'tool.category.memoryEdit')],
  // 用户级长期记忆写入的渲染名独立成「写用户记忆」，避免与 write_wiki 撞名
  [AgentToolName.WriteUserMemory, defineToolName('写入用户记忆', 'Write user memory', 'tool.category.memoryUserWrite')],
  // 读图不再复用 READ 的「读取」（用户看不出是在读图片）
  [AgentToolName.ReadImage, defineToolName('读取图片', 'Read image', 'tool.category.imageRead')],
  [AgentToolName.GenerateImage, defineToolName('生成图片', 'Generate image', 'tool.category.imageGenerate')],
  // edit_file 的短名专属成「编辑文件」：write 是 WRITE 分类标签，工具行不能借它；短名统一 4 字
  [AgentToolName.EditFile, defineToolName('编辑文件', 'Edit file', 'tool.category.fileEdit')],
  // 整文件写入单独成行：与 edit_file 的局部改动在流式工具行上必须能分辨
  [AgentToolName.WriteFile, defineToolName('写入文件', 'Write file', 'tool.category.fileWrite')],
  // 删除是独立的破坏性动作，短名不复用「写入」
  [AgentToolName.DeleteFile, defineToolName('删除文件', 'Delete file', 'tool.category.fileDelete')],
  [AgentToolName.ExecuteCommand, defineToolName('执行命令', 'Execute command', 'tool.category.command')],
  [AgentToolName.ManageCommand, defineToolName('确认后台任务状态', 'Check background task status', 'tool.category.backgroundCommand')],
  // 工具行短名统一 4 字：CHOICE / PLAN 分类标签只有「选择」「计划」，工具行各取专属 key
  [AgentToolName.RequireChoice, defineToolName('请求用户选择', 'Request user choice', 'tool.category.choiceRequest')],
  [AgentToolName.CreatePlan, defineToolName('创建计划', 'Create plan', 'tool.category.planCreate')],
  // 执行清单工具与 create_plan 分类不同：它们是执行期可维护的待办，不产生审批卡片
  // 六个动作各自独立短名：流式工具行短名不得两两重名（同分类码仍由 toolMeta 保持稳定）
  [AgentToolName.CreateChecklist, defineToolName('创建执行清单', 'Create checklist', 'tool.category.checklistCreate')],
  [AgentToolName.GetCurrentChecklist, defineToolName('查看当前执行清单', 'Get current checklist', 'tool.category.checklistCurrent')],
  [AgentToolName.GetChecklist, defineToolName('按标识查看执行清单', 'Get checklist', 'tool.category.checklistById')],
  [AgentToolName.UpdateChecklistStep, defineToolName('更新清单步骤', 'Update checklist step', 'tool.category.checklistStep')],
  [AgentToolName.ModifyChecklist, defineToolName('修改执行清单', 'Modify checklist', 'tool.category.checklistModify')],
  [AgentToolName.DeleteChecklist, defineToolName('删除执行清单', 'Delete checklist', 'tool.category.checklistDelete')],
  [AgentToolName.CallSubAgent, defineToolName('调用子 Agent', 'Call sub-agent', 'tool.category.subAgent')],
  [AgentToolName.SendMailToAgent, defineToolName('发送 Agent 邮件', 'Send agent mail', 'tool.category.mail')],
  [AgentToolName.PeekTeammateState, defineToolName('查看队员状态', 'View teammate state', 'tool.category.peek')],
  // 终止与委派、查看同属子代理协作面，但动作相反，短名必须独立
  [AgentToolName.TerminateSubAgent, defineToolName('终止子代理', 'Terminate sub-agent', 'tool.category.terminate')],
  [AgentToolName.CompactContext, defineToolName('压缩上下文', 'Compact context', 'tool.category.compact')],
  [AgentToolName.SearchTool, defineToolName('检索工具', 'Search tools', 'tool.category.toolSearch')],
  [AgentToolName.ListMcpTools, defineToolName('列举 MCP 工具', 'List MCP tools', 'tool.category.mcpList')],
  // 网关行的正文是远端工具名，短名只说明「经网关调用」，不占用 MCP_LIST 分类标签
  [AgentToolName.CallMcpTool, defineToolName('调用 MCP 工具', 'Call MCP tool', 'tool.category.mcpCall')],
  // 读技能的短名独立成「加载技能」：与「读取文件」靠动词分开，且不占用 SKILL 分类标签
  [AgentToolName.ReadSkill, defineToolName('读取技能', 'Read skill', 'tool.category.skillRead')],
  // 定时任务四件：短名各自带宾语，避免与「创建计划」「创建清单」在流式工具行上只剩动词差
  [AgentToolName.CreateScheduledTask, defineToolName('创建定时任务', 'Create scheduled task', 'tool.category.scheduleCreate')],
  [AgentToolName.ListScheduledTasks, defineToolName('查看定时任务', 'List scheduled tasks', 'tool.category.scheduleList')],
  [AgentToolName.UpdateScheduledTask, defineToolName('编辑定时任务', 'Edit scheduled task', 'tool.category.scheduleUpdate')],
  [AgentToolName.DeleteScheduledTask, defineToolName('删除定时任务', 'Delete scheduled task', 'tool.category.scheduleDelete')],
]);

const unknownToolName: ToolDisplayName = {
  get fullName() { return t('tool.category.default'); },
  get renderName() { return t('tool.category.default'); },
};
const emptyToolName: ToolDisplayName = { fullName: '', renderName: '' };

/** MCP 工具名前缀（框架转换器拼接，业务侧服务名接在其后） */
const MCP_TOOL_PREFIX = 'mcp_';

export interface McpToolNameParts {
  serverName: string;
  rawToolName: string;
}

/**
 * 拆解 MCP 工具名 {@code mcp_<服务名>_<原生名>} 为服务名与原生工具名。
 *
 * <p>无法切出服务名段（如旧格式 {@code mcp_<原生名>}）时返回 {@code null}，
 * 展示层据此决定是否呈现服务名提示。</p>
 */
export function resolveMcpToolParts(toolName?: string | null): McpToolNameParts | null {
  if (!toolName || !toolName.startsWith(MCP_TOOL_PREFIX)) return null;
  const rest = toolName.slice(MCP_TOOL_PREFIX.length);
  const separator = rest.indexOf('_');
  if (separator <= 0) return null;
  const serverName = rest.slice(0, separator);
  const rawToolName = rest.slice(separator + 1);
  if (!rawToolName) return null;
  return { serverName, rawToolName };
}

/**
 * MCP 动态工具名解析：线上名为 {@code mcp_<服务名>_<原生名>}，渲染名仅保留原生工具名，
 * 完整名保留「服务名 原生名」供无障碍或汇总上下文使用。
 */
export function resolveMcpToolDisplayName(toolName: string): ToolDisplayName | null {
  if (!toolName.startsWith(MCP_TOOL_PREFIX)) return null;
  const parts = resolveMcpToolParts(toolName);
  if (parts) {
    return {
      fullName: `${parts.serverName} ${parts.rawToolName}`,
      renderName: parts.rawToolName,
    };
  }
  const rest = toolName.slice(MCP_TOOL_PREFIX.length);
  const normalized = rest.endsWith('_') ? rest.slice(0, -1) : rest;
  return { fullName: normalized, renderName: normalized };
}

export function resolveToolDisplayName(toolName?: string | null): ToolDisplayName {
  if (!toolName) return emptyToolName;
  const known = TOOL_DISPLAY_NAMES.get(toolName as AgentToolName);
  if (known) return known;
  return resolveMcpToolDisplayName(toolName) ?? unknownToolName;
}

export function resolveToolFullName(toolName?: string | null): string {
  return resolveToolDisplayName(toolName).fullName;
}

export function resolveToolRenderName(toolName?: string | null): string {
  return resolveToolDisplayName(toolName).renderName;
}
