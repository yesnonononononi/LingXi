import type {WorkflowId, WorkflowRunStartCommand} from '../../types/workflow';

/**
 * 运行需求草稿：用户点「运行」时填写、提交前留在本机的一份表单。
 *
 * <p><b>为什么草稿在 localStorage 而不是后端</b>：需求随运行冻结在服务端，
 * 提交前的东西还没成为任何一条运行的事实，存后端只会多出一张没有归属的表。
 * 同一模板换一份需求就是一次新运行，所以草稿按模板 id 分开存。</p>
 */
export interface WorkflowRequirementDraft {
  goal: string;
  scope: string;
  deliverables: string;
  constraints: string;
  /** 附件路径逐条存放（界面上按条加入，只作为已确认路径展示，不指望用户手写分隔符） */
  attachments: string[];
}

/** localStorage 键：`lingxi-<关注点>` 命名风格，按模板 id 分开存。 */
const STORAGE_KEY_PREFIX = 'lingxi-workflow-requirement-';

/** 空草稿：五栏都未填写，附件一条也没有。 */
export function emptyRequirementDraft(): WorkflowRequirementDraft {
  return {goal: '', scope: '', deliverables: '', constraints: '', attachments: []};
}

/**
 * 草稿是否有内容：五栏全空即「无草稿」。
 *
 * <p>界面的草稿状态点与本机存的键共用这一条判据 —— 有内容才留键，内容清空连键一起删，
 * 免得留一份空壳草稿让下次打开误以为「上次填过」。</p>
 */
export function hasRequirementContent(draft: WorkflowRequirementDraft): boolean {
  return draft.goal.trim() !== ''
    || draft.scope.trim() !== ''
    || draft.deliverables.trim() !== ''
    || draft.constraints.trim() !== ''
    || draft.attachments.length > 0;
}

/**
 * 读某个模板上次填写的需求草稿。
 *
 * <p>读不出来（键不存在、旧数据形态对不上）时退回空草稿：草稿只是输入便利，
 * 坏了也不该拦住用户填新的。</p>
 *
 * @param workflowId 模板 id
 */
export function readRequirementDraft(workflowId: WorkflowId): WorkflowRequirementDraft {
  if (typeof localStorage === 'undefined') return emptyRequirementDraft();
  let raw: string | null = null;
  try {
    raw = localStorage.getItem(STORAGE_KEY_PREFIX + workflowId);
  } catch {
    return emptyRequirementDraft();
  }
  if (!raw) return emptyRequirementDraft();
  try {
    const parsed = JSON.parse(raw) as Partial<WorkflowRequirementDraft>;
    return {
      goal: text(parsed.goal),
      scope: text(parsed.scope),
      deliverables: text(parsed.deliverables),
      constraints: text(parsed.constraints),
      attachments: Array.isArray(parsed.attachments)
        ? parsed.attachments.filter((item): item is string => typeof item === 'string')
        : [],
    };
  } catch {
    return emptyRequirementDraft();
  }
}

/**
 * 留存草稿：弹窗里输入停下后自动写、提交前再落一次，下次点「运行」直接带出。
 *
 * @param workflowId 模板 id
 * @param draft 弹窗当前的草稿内容
 */
export function saveRequirementDraft(workflowId: WorkflowId, draft: WorkflowRequirementDraft): void {
  if (typeof localStorage === 'undefined') return;
  localStorage.setItem(STORAGE_KEY_PREFIX + workflowId, JSON.stringify(draft));
}

/**
 * 删除某个模板的草稿：「清空」按钮与内容清空后自动删键都走这里。
 *
 * @param workflowId 模板 id
 */
export function clearRequirementDraft(workflowId: WorkflowId): void {
  if (typeof localStorage === 'undefined') return;
  localStorage.removeItem(STORAGE_KEY_PREFIX + workflowId);
}

/**
 * 草稿 → 启动请求体：附件去掉空行后按路径清单提交。
 *
 * @param workspaceId 目标工作区；null 表示无工作区运行
 * @param draft 用户提交的草稿
 */
export function toStartCommand(
  workspaceId: string | number | null,
  draft: WorkflowRequirementDraft,
): WorkflowRunStartCommand {
  return {
    workspaceId,
    requirement: {
      goal: draft.goal,
      scope: draft.scope,
      deliverables: draft.deliverables,
      constraints: draft.constraints,
      attachments: draft.attachments.map(path => path.trim()).filter(path => path.length > 0),
    },
  };
}

function text(value: unknown): string {
  return typeof value === 'string' ? value : '';
}
