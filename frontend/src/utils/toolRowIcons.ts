/**
 * 工具行类型图标的唯一真源：先按具体工具取图标，其余按分类码兜底。
 *
 * <p>判别（本文件）与绘制（`components/chat/process/ToolRowIcon.vue`）分开：判别是纯函数，
 * 才能在不编译 SFC 的用例里锁住「哪个工具画哪个图标」。</p>
 */
import {AgentToolName} from './toolNames';
import {TOOL_CATEGORY} from './toolMeta';

/** 图标种类（稳定判别码，不是展示文案）。 */
export const TOOL_ROW_ICON = {
  /** 检索：检索文件内容 / 检索工具 / 检索记忆 */
  FILE_SEARCH: 'FILE_SEARCH',
  /** 文档：读文件 */
  FILE_DOC: 'FILE_DOC',
  /** 画框：读取图片（与「生成图片」的星芒区分） */
  IMAGE_READ: 'IMAGE_READ',
  /** 拼图块：读取技能（技能是可插拔能力，不是普通文档） */
  SKILL: 'SKILL',
  /** 文档 + 笔：编辑文件（按锚点局部改动） */
  FILE_EDIT: 'FILE_EDIT',
  /** 文档 + 铅笔：整文件写入 */
  FILE_WRITE: 'FILE_WRITE',
  /** 垃圾桶：删除文件（破坏性动作必须一眼可辨） */
  FILE_DELETE: 'FILE_DELETE',
  /** 读取记忆 */
  MEMORY_READ: 'MEMORY_READ',
  /** 生成图片 */
  IMAGE_GENERATE: 'IMAGE_GENERATE',
  /** 信封：Agent 间邮件 */
  MAIL: 'MAIL',
  /** 清单：执行清单六件套 + MCP 工具清单 */
  CHECKLIST: 'CHECKLIST',
  /** 插头：按需调用工具网关（远端 MCP 与按需披露的本地工具，区别于「MCP 工具清单」的清单图标） */
  MCP_CALL: 'MCP_CALL',
  /** 计划书：日历 + 勾 */
  PLAN: 'PLAN',
  /** 定时任务：时钟（周期执行，与计划书的一次性审批区分） */
  SCHEDULE: 'SCHEDULE',
  /** 人工选择：问号圈 */
  CHOICE: 'CHOICE',
  /** 委派子代理：人 + 加号 */
  SUB_AGENT: 'SUB_AGENT',
  /** 查看队员状态：眼睛（只读观测） */
  PEEK: 'PEEK',
  /** 终止子代理：停止圈（取消执行，与委派、查看一眼可分） */
  TERMINATE: 'TERMINATE',
  /** 上下文压缩 */
  COMPACT: 'COMPACT',
  /** 终端：前台命令 */
  COMMAND: 'COMMAND',
  /** 后台任务查询 / 停止 */
  MANAGE_COMMAND: 'MANAGE_COMMAND',
  /** 思考 */
  THINK: 'THINK',
  /** 兜底齿轮：只给真正未知的工具 */
  DEFAULT: 'DEFAULT',
} as const;

/**
 * 按具体工具指定图标。
 *
 * <p>只有「同一分类里出现两种以上图标」时才需要在这里点明：检索与写入两个分类各自内部
 * 动作差别很大（搜文件 vs 搜记忆、写 vs 改 vs 删），靠分类码根本分不出来。</p>
 */
const TOOL_ICON_BY_NAME: Partial<Record<AgentToolName, string>> = {
  [AgentToolName.SearchFiles]: TOOL_ROW_ICON.FILE_SEARCH,
  [AgentToolName.SearchTool]: TOOL_ROW_ICON.FILE_SEARCH,
  [AgentToolName.SearchWiki]: TOOL_ROW_ICON.FILE_SEARCH,
  [AgentToolName.WriteFile]: TOOL_ROW_ICON.FILE_WRITE,
  [AgentToolName.WriteWiki]: TOOL_ROW_ICON.FILE_WRITE,
  [AgentToolName.WriteUserMemory]: TOOL_ROW_ICON.FILE_WRITE,
  [AgentToolName.EditFile]: TOOL_ROW_ICON.FILE_EDIT,
  [AgentToolName.EditWiki]: TOOL_ROW_ICON.FILE_EDIT,
  [AgentToolName.DeleteFile]: TOOL_ROW_ICON.FILE_DELETE,
  // 读图不再共用文档图标：读文件与读图片在工具行上必须能分辨
  [AgentToolName.ReadImage]: TOOL_ROW_ICON.IMAGE_READ,
  [AgentToolName.ReadDocument]: TOOL_ROW_ICON.FILE_DOC,
  // 读技能同样独立：拼图块表示可插拔能力
  [AgentToolName.ReadSkill]: TOOL_ROW_ICON.SKILL,
  [AgentToolName.LoadMemory]: TOOL_ROW_ICON.MEMORY_READ,
  [AgentToolName.GenerateImage]: TOOL_ROW_ICON.IMAGE_GENERATE,
  [AgentToolName.ManageCommand]: TOOL_ROW_ICON.MANAGE_COMMAND,
};

/** 分类兜底：一个分类一种图标的都在这里，具体工具的差异由上面的名称表先接走。 */
const TOOL_ICON_BY_CATEGORY: Record<string, string> = {
  [TOOL_CATEGORY.READ]: TOOL_ROW_ICON.FILE_DOC,
  [TOOL_CATEGORY.WRITE]: TOOL_ROW_ICON.FILE_DOC,
  [TOOL_CATEGORY.SKILL]: TOOL_ROW_ICON.FILE_DOC,
  [TOOL_CATEGORY.COMMAND]: TOOL_ROW_ICON.COMMAND,
  [TOOL_CATEGORY.THINK]: TOOL_ROW_ICON.THINK,
  [TOOL_CATEGORY.CHECKLIST]: TOOL_ROW_ICON.CHECKLIST,
  // MCP 工具清单也是一串条目，与执行清单同图（用户指定）
  [TOOL_CATEGORY.MCP_LIST]: TOOL_ROW_ICON.CHECKLIST,
  [TOOL_CATEGORY.MCP_CALL]: TOOL_ROW_ICON.MCP_CALL,
  [TOOL_CATEGORY.MAIL]: TOOL_ROW_ICON.MAIL,
  [TOOL_CATEGORY.PLAN]: TOOL_ROW_ICON.PLAN,
  [TOOL_CATEGORY.SCHEDULE]: TOOL_ROW_ICON.SCHEDULE,
  [TOOL_CATEGORY.CHOICE]: TOOL_ROW_ICON.CHOICE,
  [TOOL_CATEGORY.SUB_AGENT]: TOOL_ROW_ICON.SUB_AGENT,
  [TOOL_CATEGORY.PEEK]: TOOL_ROW_ICON.PEEK,
  [TOOL_CATEGORY.TERMINATE]: TOOL_ROW_ICON.TERMINATE,
  [TOOL_CATEGORY.COMPACT]: TOOL_ROW_ICON.COMPACT,
};

/** 解析工具行的图标种类；名称命中优先于分类，未知工具落兜底齿轮。 */
export function resolveToolRowIcon(toolName?: string | null, category?: string | null): string {
  const byName = TOOL_ICON_BY_NAME[(toolName ?? '') as AgentToolName];
  if (byName) return byName;
  return TOOL_ICON_BY_CATEGORY[category ?? ''] ?? TOOL_ROW_ICON.DEFAULT;
}
