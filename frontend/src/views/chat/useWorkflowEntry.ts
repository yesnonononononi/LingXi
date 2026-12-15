import {t} from '../../i18n';
import {useConfirm} from '../../composables/useConfirm';
import {WorkflowAPI, workflowFailureMessage} from '../../services/workflow';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {isOk} from '../../utils/api';
import type {WorkflowPreviewTab} from '../../types/previewPanel';
import {NEW_WORKFLOW_TAB_ID, workflowRunSettled, type WorkflowRunVO, type WorkflowVO} from '../../types/workflow';

/** 入口依赖：开标签的落点与会话来源都由宿主给。 */
export interface UseWorkflowEntryOptions {
  /** 打开（或激活）工作流标签：这是用户主动触发的开合，后台事件不走这里。 */
  openWorkflowTab: (tab: WorkflowPreviewTab) => void;
  /** 当前会话 id：`/workflow` 不带标题时按它的最近一条运行定位模板。 */
  sessionId: () => string | number | null;
}

/** 模板标题匹配：只认完全一致，模糊匹配会把用户带到另一条流程上。 */
const matchByTitle = (list: readonly WorkflowVO[], title: string): WorkflowVO | null =>
  list.find(item => item.title === title) ?? null;

/** 最近更新的模板：列表顺序由后端配置决定，取 updateAt 最新的那条。 */
const newestTemplate = (list: readonly WorkflowVO[]): WorkflowVO | null => {
  let newest: WorkflowVO | null = null;
  let newestAt = '';
  for (const item of list) {
    const at = item.updateAt ?? item.createAt ?? '';
    if (newest === null || at > newestAt) {
      newest = item;
      newestAt = at;
    }
  }
  return newest;
};

/** 最近一条运行：后端不承诺列表顺序，按 createAt → startAt → id 挑。 */
const newestRun = (list: readonly WorkflowRunVO[]): WorkflowRunVO | null => {
  let newest: WorkflowRunVO | null = null;
  let newestAt = '';
  for (const run of list) {
    const at = run.createAt ?? run.startAt ?? '';
    if (newest === null || at > newestAt) {
      newest = run;
      newestAt = at;
    } else if (at === newestAt && run.id.length >= newest.id.length) {
      newest = run;
    }
  }
  return newest;
};

/**
 * `/workflow` 指令的落点：把指令正文解析成要打开的工作流标签。
 *
 * <p>带标题时定位该模板（找不到就提示，不擅自打开别的）；不带标题时打开当前会话的工作流视图 ——
 * 优先该会话最近一次运行所属的模板，其次最近更新的模板，一个模板都没有就开「新建模板」标签。</p>
 */
export function useWorkflowEntry(options: UseWorkflowEntryOptions) {
  const {notice} = useConfirm();

  /** 读模板列表；失败时把原因直接落到提示里，返回 null 让调用方停手。 */
  const readTemplates = async (): Promise<WorkflowVO[] | null> => {
    try {
      const res = await WorkflowAPI.list();
      if (!isOk(res.code)) {
        void notice(workflowFailureMessage(res, t('chat.command.workflowListFailed')));
        return null;
      }
      return res.data ?? [];
    } catch (err) {
      void notice(resolveUserFacingMessage(err, t('chat.command.workflowListFailed')));
      return null;
    }
  };

  /** 无标题路径的第一选择：该会话最近一条运行所属的模板。 */
  const latestRunTemplate = async (sessionId: string | number): Promise<WorkflowPreviewTab | null> => {
    try {
      const res = await WorkflowAPI.listRuns(sessionId);
      if (!isOk(res.code)) return null;
      const run = newestRun(res.data ?? []);
      if (!run) return null;
      return workflowRunSettled(run.status)
        ? {id: run.workflowId, title: run.workflowTitle}
        : {id: run.workflowId, title: run.workflowTitle, initialMode: 'run', initialRunId: run.id};
    } catch (err) {
      // 运行列表读不到不影响「打开工作流视图」：下面还有模板列表兜底
      console.warn('[useWorkflowEntry] 读取工作流运行列表失败:', err);
      return null;
    }
  };

  /**
   * `/workflow [模板标题]`。
   *
   * @param title 指令正文（模板标题）；空串表示打开当前会话的工作流视图
   */
  const handleOpenWorkflow = async (title: string): Promise<void> => {
    const wanted = title.trim();
    if (wanted !== '') {
      const templates = await readTemplates();
      if (templates === null) return;
      const found = matchByTitle(templates, wanted);
      if (!found) {
        void notice(t('chat.command.workflowNotFound', {title: wanted}));
        return;
      }
      options.openWorkflowTab({id: found.id, title: found.title});
      return;
    }

    const sessionId = options.sessionId();
    if (sessionId !== null && sessionId !== undefined && sessionId !== '') {
      const fromRun = await latestRunTemplate(sessionId);
      if (fromRun) {
        options.openWorkflowTab(fromRun);
        return;
      }
    }

    const templates = await readTemplates();
    if (templates === null) return;
    const newest = newestTemplate(templates);
    if (newest) {
      options.openWorkflowTab({id: newest.id, title: newest.title});
      return;
    }
    options.openWorkflowTab({id: NEW_WORKFLOW_TAB_ID, title: t('chat.command.workflowNewTab')});
  };

  return {handleOpenWorkflow};
}
