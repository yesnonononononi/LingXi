/**
 * 工作流（`/workflow`）契约类型与「契约对象 → 画布节点」投影。
 *
 * <p>字段名与后端 record 同名（camelCase）。**标识一律是字符串**：后端 `JsonConfig` 把 `Long`
 * 全局序列化成十进制字符串（雪花 id 超出 JS 安全整数范围），`int` 仍是数字 —— 这里逐字段照实标注。</p>
 */

/** 模板 / 节点 / 运行实例的标识（后端 `Long`）。 */
export type WorkflowId = string;

/** 「新建模板」这张标签的 targetId：模板还没有 id，落库后由宿主持有者换成真实 id。 */
export const NEW_WORKFLOW_TAB_ID = 'new';

/** 运行实例状态（后端 `WorkflowRunStatus`）：终态是 SUCCEEDED / FAILED / CANCELLED / INTERRUPTED。 */
export type WorkflowRunStatus =
  | 'PREPARED'
  | 'RUNNING'
  | 'SUSPENDED'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELLED'
  | 'INTERRUPTED';

/** 节点运行状态（后端 `WorkflowNodeRunStatus`）：终态是 SUCCEEDED / FAILED / CANCELLED / INTERRUPTED。 */
export type WorkflowNodeRunStatus =
  | 'PREPARED'
  | 'RUNNING'
  | 'SUSPENDED'
  /** 只读裁判自己没判成，节点停在原地等用户拍板 */
  | 'AWAITING_JUDGE_DECISION'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELLED'
  | 'INTERRUPTED';

/**
 * 运行状态 → i18n 键。
 *
 * <p>值类型含 `undefined`：后端将来新增状态时界面回落到通用文案，不显示空白。</p>
 */
export const WORKFLOW_RUN_STATUS_KEYS: Record<string, string | undefined> = {
  PREPARED: 'filePreview.workflowStatusPrepared',
  RUNNING: 'filePreview.workflowStatusRunning',
  SUSPENDED: 'filePreview.workflowStatusSuspended',
  SUCCEEDED: 'filePreview.workflowStatusSucceeded',
  FAILED: 'filePreview.workflowStatusFailed',
  CANCELLED: 'filePreview.workflowStatusCancelled',
  INTERRUPTED: 'filePreview.workflowStatusInterrupted',
};

/** 节点运行状态用的是同一套文案（含「等裁判抉择」）。 */
export const WORKFLOW_NODE_STATUS_KEYS: Record<string, string | undefined> = {
  ...WORKFLOW_RUN_STATUS_KEYS,
  AWAITING_JUDGE_DECISION: 'filePreview.workflowStatusAwaitingJudge',
};

/** 裁判故障时用户能做的选择（后端 `AgentFlowJudgeDecision`）。 */
export type WorkflowJudgeDecision = 'CONTINUE_SUCCESS' | 'ROUTE_FAIL' | 'RETRY_JUDGE' | 'TERMINATE';

/** 正在等用户对裁判故障拍板的那个节点；没有待决事项时为 null。 */
export function workflowAwaitingDecision(nodeRuns: WorkflowNodeRunVO[]): WorkflowNodeRunVO | null {
  return nodeRuns.find(nodeRun => nodeRun.status === 'AWAITING_JUDGE_DECISION') ?? null;
}

/** 落定的运行状态：不会再被推进，停止入口对它们无意义。 */
const SETTLED_STATUSES: readonly string[] = ['SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED'];

/**
 * 运行是否已落定。
 *
 * @param status 后端下发的运行状态
 */
export function workflowRunSettled(status: string): boolean {
  return SETTLED_STATUSES.includes(status);
}

/**
 * 运行列表「新 → 旧」的排序判据。
 *
 * <p>后端不承诺列表顺序：按 `createAt` → `startAt` → id 长短 → id 字典序依次比，
 * 同一份快照无论怎么下发都能定出唯一顺序。</p>
 */
export function compareWorkflowRunsDesc(a: WorkflowRunVO, b: WorkflowRunVO): number {
  const atA = a.createAt ?? a.startAt ?? '';
  const atB = b.createAt ?? b.startAt ?? '';
  if (atA !== atB) return atA > atB ? -1 : 1;
  if (a.id.length !== b.id.length) return b.id.length - a.id.length;
  if (a.id === b.id) return 0;
  return a.id > b.id ? -1 : 1;
}

/** 模板节点读模型（后端 `WorkflowNodeVO`）。 */
export interface WorkflowNodeVO {
  id: WorkflowId;
  agentId: WorkflowId | null;
  agentName: string | null;
  title: string;
  task: string;
  /** 自定义验收标准：只交给只读审查裁判当判据，未填为 null */
  acceptanceCriteria: string | null;
  nextIdIfSuccess: WorkflowId | null;
  nextIdIfFail: WorkflowId | null;
  sortOrder: number;
  posX: number;
  posY: number;
  version: number;
  createAt: string | null;
  updateAt: string | null;
}

/** 模板读模型（后端 `WorkflowVO`）：模板与整张节点图一起返回。 */
export interface WorkflowVO {
  id: WorkflowId;
  title: string;
  description: string | null;
  /** 入口节点（模板节点 id）；为空表示还没指定起点 */
  entryNodeId: WorkflowId | null;
  runCount: number;
  templateVersion: number;
  nodes: WorkflowNodeVO[];
  createAt: string | null;
  updateAt: string | null;
}

/** 节点写入命令（后端 `WorkflowNodeCommand`）：`id` 为空表示新节点，由服务端分配。 */
export interface WorkflowNodeCommand {
  id: WorkflowId | null;
  agentId: WorkflowId | null;
  agentName: string;
  title: string;
  task: string;
  /** 自定义验收标准：只交给只读审查裁判，留空即不注入 */
  acceptanceCriteria: string | null;
  nextIdIfSuccess: WorkflowId | null;
  nextIdIfFail: WorkflowId | null;
  sortOrder: number;
  posX: number;
  posY: number;
}

/** 模板写入命令（后端 `WorkflowCommand`）：整份提交，服务端不做增量合并。 */
export interface WorkflowCommand {
  title: string;
  description: string;
  entryNodeId: WorkflowId | null;
  nodes: WorkflowNodeCommand[];
}

/**
 * 编辑态节点：写入命令，但 `id` 非空。
 *
 * <p>新节点由客户端先分配一个 Long 形态的本地 id，连线才指得住它；保存时原样提交，服务端沿用该 id。</p>
 */
export interface WorkflowDraftNode extends Omit<WorkflowNodeCommand, 'id'> {
  id: WorkflowId;
}

/** 运行实例读模型（后端 `WorkflowRunVO`）：一条运行独立于任何聊天会话。 */
export interface WorkflowRunVO {
  id: WorkflowId;
  workflowId: WorkflowId;
  workflowTitle: string;
  workflowVersion: number;
  /** 本次运行冻结下来的需求描述；历史运行（需求功能之前）为 null */
  requirement: WorkflowRequirement | null;
  /** 运行归属的目标工作区；无工作区运行为 null */
  workspaceId: WorkflowId | null;
  /** 旧运行兼容字段：新建运行不再写入，归一后不归属任何聊天会话 */
  sessionId: WorkflowId | null;
  turnId: WorkflowId | null;
  /** 入口节点，指向 `workflow_node_runtime.id` */
  entryNodeId: WorkflowId | null;
  /** 当前节点，指向 `workflow_node_runtime.id` */
  currentNodeId: WorkflowId | null;
  status: WorkflowRunStatus;
  /** 后端 `long`，线上为十进制字符串 */
  inputTokens: string;
  outputTokens: string;
  /** 后端 `Long`（毫秒），未落终态时为 null */
  durationMs: string | null;
  version: number;
  startAt: string | null;
  endAt: string | null;
  createAt: string | null;
  updateAt: string | null;
}

/**
 * 运行需求描述（后端 `WorkflowRequirement`）：启动时随运行冻结，节点输入与只读审查共用同一份。
 *
 * <p>只有 `goal` 必填；空选填项后端会归一成 `null`，界面据此决定显不显示该行。</p>
 */
export interface WorkflowRequirement {
  /** 需求描述（目标） */
  goal: string;
  /** 影响范围（期望改造范围） */
  scope: string | null;
  /** 期望产出 */
  deliverables: string | null;
  /** 约束条件 */
  constraints: string | null;
  /** 附件路径清单（工作区内路径，供节点用文件工具读取） */
  attachments: string[];
}

/**
 * 启动一次运行的请求体（后端 `AgentFlowStartCommand`）。
 *
 * <p>需求必填：后端先校验与冻结需求，再建运行实例。</p>
 */
export interface WorkflowRunStartCommand {
  /** 目标工作区（节点执行的工作目录）；null 表示无工作区运行 */
  workspaceId: string | number | null;
  requirement: WorkflowRequirement;
}

/**
 * 运行列表过滤条件（后端 `GET /workflow-runs`）：全部可缺省。
 *
 * <p>各条件为 AND 关系；全部缺省时按 `create_at DESC` 返回最近运行。</p>
 */
export interface WorkflowRunFilter {
  workspaceId?: string | number | null;
  workflowId?: WorkflowId | null;
  status?: string | null;
}

/** 节点运行读模型（后端 `WorkflowNodeRunVO`）：冻结配置与运行结果一并给出。 */
export interface WorkflowNodeRunVO {
  id: WorkflowId;
  workflowRuntimeId: WorkflowId;
  sessionId: WorkflowId | null;
  turnId: WorkflowId | null;
  /** 冻结来源的模板节点 id：连线按它匹配 */
  templateNodeId: WorkflowId;
  agentId: WorkflowId | null;
  agentName: string | null;
  title: string;
  task: string;
  /** 冻结下来的自定义验收标准，只读审查按它验收；未填为 null */
  acceptanceCriteria: string | null;
  /** 后继保留模板节点 id */
  nextIdIfSuccess: WorkflowId | null;
  nextIdIfFail: WorkflowId | null;
  sortOrder: number;
  posX: number;
  posY: number;
  status: WorkflowNodeRunStatus;
  execCount: number;
  output: string | null;
  errMsg: string | null;
  inputTokens: string;
  outputTokens: string;
  durationMs: string | null;
  version: number;
  startAt: string | null;
  endAt: string | null;
  createAt: string | null;
  updateAt: string | null;
  /** 本次节点执行绑定的独立子会话 id（执行建立即写入），用于直接查看执行过程 */
  subSessionId: WorkflowId | null;
}

/** 画布节点状态：空串表示编辑态（没有运行状态）。 */
export type WorkflowGraphStatus = '' | WorkflowNodeRunStatus;

/** 画布投影的输入形状：模板节点与编辑态节点都满足它。 */
export interface WorkflowNodeSpec {
  id: WorkflowId;
  title: string;
  agentName: string | null;
  task: string;
  nextIdIfSuccess: WorkflowId | null;
  nextIdIfFail: WorkflowId | null;
  posX: number;
  posY: number;
}

/**
 * 画布视图模型。
 *
 * <p>编辑态（模板节点）与运行态（节点运行行）都投影成它，同一张画布因此只有一份几何与连线实现。</p>
 */
export interface WorkflowGraphNode {
  /** 画布内唯一键：编辑态用模板节点 id，运行态用节点运行行 id */
  key: string;
  /** 连线匹配用的模板节点 id（运行态是冻结的 `templateNodeId`） */
  templateNodeId: WorkflowId;
  title: string;
  agentName: string;
  task: string;
  posX: number;
  posY: number;
  nextIdIfSuccess: WorkflowId | null;
  nextIdIfFail: WorkflowId | null;
  status: WorkflowGraphStatus;
  execCount: number;
  isEntry: boolean;
  /** 运行态绑定子会话 id；编辑态或尚未启动时为 null */
  subSessionId: WorkflowId | null;
}

/**
 * 模板节点 → 编辑态节点。
 *
 * <p>保留原 id：画布连线与后端指针（入口、后继）走同一套模板节点 id。</p>
 */
export function toWorkflowDraftNode(node: WorkflowNodeVO): WorkflowDraftNode {
  return {
    id: node.id,
    agentId: node.agentId,
    agentName: node.agentName ?? '',
    title: node.title,
    task: node.task,
    acceptanceCriteria: node.acceptanceCriteria,
    nextIdIfSuccess: node.nextIdIfSuccess,
    nextIdIfFail: node.nextIdIfFail,
    sortOrder: node.sortOrder,
    posX: node.posX,
    posY: node.posY,
  };
}

/** 模板节点 → 画布节点（编辑态；入口按模板的 `entryNodeId` 判）。 */
export function toTemplateGraphNode(node: WorkflowNodeSpec, entryNodeId: WorkflowId | null): WorkflowGraphNode {
  return {
    key: node.id,
    templateNodeId: node.id,
    title: node.title,
    agentName: node.agentName ?? '',
    task: node.task,
    posX: node.posX,
    posY: node.posY,
    nextIdIfSuccess: node.nextIdIfSuccess,
    nextIdIfFail: node.nextIdIfFail,
    status: '',
    execCount: 0,
    isEntry: entryNodeId !== null && node.id === entryNodeId,
    subSessionId: null,
  };
}

/**
 * 节点运行行 → 画布节点（运行态）。
 *
 * @param nodeRun 节点运行行
 * @param entryNodeRunId 运行实例的入口，指向 `workflow_node_runtime.id`（与画布键同口径）
 */
export function toRunGraphNode(nodeRun: WorkflowNodeRunVO, entryNodeRunId: WorkflowId | null): WorkflowGraphNode {
  return {
    key: nodeRun.id,
    templateNodeId: nodeRun.templateNodeId,
    title: nodeRun.title,
    agentName: nodeRun.agentName ?? '',
    task: nodeRun.task,
    posX: nodeRun.posX,
    posY: nodeRun.posY,
    nextIdIfSuccess: nodeRun.nextIdIfSuccess,
    nextIdIfFail: nodeRun.nextIdIfFail,
    status: nodeRun.status,
    execCount: nodeRun.execCount,
    isEntry: entryNodeRunId !== null && nodeRun.id === entryNodeRunId,
    subSessionId: nodeRun.subSessionId ?? null,
  };
}
