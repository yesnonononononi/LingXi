/**
 * 工具结果渲染的判别层：**工具名 → 结果形态**的单一真源。
 *
 * <p>与 `processRenderers.ts` 的区别刻意保留：那边是「一条过程项可能是多种类型」，
 * 所以用顺序敏感的 `match` 数组；工具结果则是**一个工具一种形态**，用一张表更稳 ——
 * 不会有两条同时命中，也能遍历 {@link AgentToolName} 做全量覆盖守卫。</p>
 *
 * <p>判据不用「猜 JSON 形状」：`read_image` 的失败也是 JSON，形状会骗人；
 * 未登记的工具（含 MCP 动态工具）一律落 {@link TOOL_RESULT_COMPONENTS} 的 `text`。</p>
 */
import type {Component} from 'vue';
import type {ToolCallTrace} from '../../../../types/chat';
import type {ToolRowMeta} from '../../../../utils/toolRowUi';
import type {ToolResultPayload} from '../../../../utils/toolResultPayload';
import {AgentToolName} from '../../../../utils/toolNames';
import CommandOutputResult from './CommandOutputResult.vue';
import ChecklistResult from './ChecklistResult.vue';
import DocumentResult from './DocumentResult.vue';
import EditDiffResult from './EditDiffResult.vue';
import FileDeleteResult from './FileDeleteResult.vue';
import ImageResult from './ImageResult.vue';
import McpToolsResult from './McpToolsResult.vue';
import TextResult from './TextResult.vue';
import WikiResult from './WikiResult.vue';

/** 结果形态：一个形态对应一个渲染器组件。 */
export type ToolResultKind =
  | 'file-edit'
  | 'file-delete'
  | 'command'
  | 'document'
  | 'image'
  | 'wiki'
  | 'checklist'
  | 'mcp-tools'
  | 'text';

/** 渲染器入参（各形态共用；用不到的字段由组件自己忽略）。 */
export interface ToolResultRenderContext {
  tool: ToolCallTrace;
  payload: ToolResultPayload;
  meta: ToolRowMeta | null;
  isDark: boolean;
  sessionId?: string | number;
}

/**
 * 工具 → 结果形态。
 *
 * <p>分组的依据是后端实测的返回结构（见 `.lingxi/design/tool-result-inventory.md`）：
 * 同组工具的回执形状一致，未来可以共用同一个渲染器。</p>
 */
const TOOL_RESULT_KIND: Partial<Record<AgentToolName, ToolResultKind>> = {
  // 文件编辑：同一份 FileEditReport.Summary + _meta.fileEdit
  [AgentToolName.EditFile]: 'file-edit',
  [AgentToolName.WriteFile]: 'file-edit',
  [AgentToolName.DeleteFile]: 'file-delete',
  // 终端：前台 stdout 文本 + 退出码，后台 JSON
  [AgentToolName.ExecuteCommand]: 'command',
  [AgentToolName.ManageCommand]: 'command',
  // 图片：read_image 走 images[]，generate_image 自带 previewUrl
  [AgentToolName.ReadImage]: 'image',
  [AgentToolName.GenerateImage]: 'image',
  // 文档：read_document 分页读取 PDF / Office / 文本，剥离尾部模型提示
  [AgentToolName.ReadDocument]: 'document',
  // 记忆 wiki：目录 / 命中列表 / 写入回执
  [AgentToolName.LoadMemory]: 'wiki',
  [AgentToolName.SearchWiki]: 'wiki',
  [AgentToolName.WriteWiki]: 'wiki',
  [AgentToolName.EditWiki]: 'wiki',
  [AgentToolName.WriteUserMemory]: 'wiki',
  // 执行清单六件套：同一套回执 / 快照结构
  [AgentToolName.CreateChecklist]: 'checklist',
  [AgentToolName.GetCurrentChecklist]: 'checklist',
  [AgentToolName.GetChecklist]: 'checklist',
  [AgentToolName.UpdateChecklistStep]: 'checklist',
  [AgentToolName.ModifyChecklist]: 'checklist',
  [AgentToolName.DeleteChecklist]: 'checklist',
  // MCP 工具清单：固定结构化回执，尺寸窗口 + 可选服务名清单
  [AgentToolName.ListMcpTools]: 'mcp-tools',
};

/**
 * 已归类但渲染器仍复用文本兜底的形态。
 *
 * <p>显式列出来的唯一目的：让「还欠哪几个渲染器」可见。实现某个形态时把它从这里删掉、
 * 换成真组件 —— 守卫测试会校验这份清单与组件表一致，防止「看起来实现了」。</p>
 */
export const PENDING_RENDERER_KINDS: readonly ToolResultKind[] = [];

/** 兜底渲染器：纯文本 `pre`，与改造前的行为逐字一致。 */
export const FALLBACK_TEXT_RENDERER: Component = TextResult;

/**
 * 只吃入参、不等结果的形态。
 *
 * <p>`file-edit` 的差异文本取自工具入参（`oldText` / `newText`）+ 后端行号，
 * 因此**流式过程中 result 还没到也要渲染** —— 这是改造前 `ToolCallRenderer` 的既有行为，
 * 桥接层必须原样保留（否则用户看着编辑卡片要等工具跑完才展开内容）。</p>
 */
export const ARG_ONLY_KINDS: readonly ToolResultKind[] = ['file-edit'];

/**
 * 正文贴边渲染的形态：结果区不给留白，内边距由形态自己管。
 *
 * <p>默认留白（四周一档）由桥接层统一给 —— 文本、命令输出这类内容四周不留白就会顶到卡片边上。
 * 差异表是唯一的例外：行条纹要铺到卡片圆角内壁，行号列自带左留白，
 * 外面再包一层 `p-4` 就又变成「盒子里套盒子」。只有确有贴边诉求的形态才登记到这里。</p>
 */
export const FLUSH_RESULT_KINDS: readonly ToolResultKind[] = ['file-edit'];

/**
 * 该形态能否在没有 result 时渲染。
 *
 * @param kind 结果形态
 */
export function canRenderWithoutResult(kind: ToolResultKind): boolean {
  return ARG_ONLY_KINDS.includes(kind);
}

/** 形态 → 组件（每个形态都必须有值，未实现的先指向兜底）。 */
export const TOOL_RESULT_COMPONENTS: Record<ToolResultKind, Component> = {
  'file-edit': EditDiffResult,
  'file-delete': FileDeleteResult,
  command: CommandOutputResult,
  document: DocumentResult,
  image: ImageResult,
  wiki: WikiResult,
  checklist: ChecklistResult,
  'mcp-tools': McpToolsResult,
  text: FALLBACK_TEXT_RENDERER,
};

/**
 * 解析工具的结果形态。
 *
 * @param toolName 后端下发的工具机器名
 * @returns 命中的形态；未登记（含 MCP 动态工具、空名）一律 `text`
 */
export function resolveToolResultKind(toolName?: string | null): ToolResultKind {
  if (!toolName) return 'text';
  return TOOL_RESULT_KIND[toolName as AgentToolName] ?? 'text';
}
