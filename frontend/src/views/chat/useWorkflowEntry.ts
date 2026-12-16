import {t} from '../../i18n';
import {useConfirm} from '../../composables/useConfirm';
import {WorkflowAPI, workflowFailureMessage} from '../../services/workflow';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {isOk} from '../../utils/api';
import {
  NEW_WORKFLOW_TAB_ID,
  compareWorkflowRunsDesc,
  type WorkflowId,
  type WorkflowRunVO,
  type WorkflowVO,
} from '../../types/workflow';

/** 工作流工作台的落点：定位到一个模板，或再往下定位到某条运行。 */
export interface WorkflowEntryTarget {
  /** 模板标识；null 表示未指定（由工作台落到最近更新的模板），`new` 表示还没落库的新模板 */
  workflowId: string | null;
  /** 落点视图：运行态直接展开那条运行的拓扑与实时过程 */
  initialMode: 'edit' | 'run';
  /** 运行态要定位的运行实例 */
  initialRunId?: WorkflowId;
}

/** 指令落点由宿主给：`/workflow` 只负责算出该定位到哪里，怎么切视图归宿主。 */
export interface UseWorkflowEntryOptions {
  /** 切到工作流工作台并定位到给定落点（用户主动触发，后台事件不走这里） */
  openWorkflowView: (target: WorkflowEntryTarget) => void;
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

/** 最近一条运行：后端不承诺列表顺序，按全仓同一套「新 → 旧」判据取首条。 */
const newestRun = (list: readonly WorkflowRunVO[]): WorkflowRunVO | null =>
  [...list].sort(compareWorkflowRunsDesc)[0] ?? null;

/**
 * `/workflow` 指令的落点：把指令正文解析成要打开的工作流视图。
 *
 * <p>带标题时定位该模板（找不到就提示，不擅自打开别的）；不带标题时打开最近一次运行所属的模板，
 * 没有运行就取最近更新的模板，一个模板都没有就落到「新建工作流」。</p>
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

  /**
   * 最近一次运行的落点：模板还在就定位到它，模板已被删则回落到其它模板。
   *
   * @param templates 当前模板列表（运行所属模板可能已被删除）
   */
  const latestRunTarget = async (templates: readonly WorkflowVO[]): Promise<WorkflowEntryTarget | null> => {
    try {
      const res = await WorkflowAPI.listRuns();
      if (!isOk(res.code)) return null;
      const run = newestRun(res.data ?? []);
      if (!run) return null;
      if (!templates.some(item => item.id === run.workflowId)) return null;
      return {workflowId: run.workflowId, initialMode: 'run', initialRunId: run.id};
    } catch (err) {
      // 运行列表读不到不影响「打开工作流视图」：下面还有模板列表兜底
      console.warn('[useWorkflowEntry] 读取工作流运行列表失败:', err);
      return null;
    }
  };

  /**
   * `/workflow [模板标题]`。
   *
   * @param title 指令正文（模板标题）；空串表示打开最近一次运行所属的工作流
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
      options.openWorkflowView({workflowId: found.id, initialMode: 'edit'});
      return;
    }

    const templates = await readTemplates();
    if (templates === null) return;
    const fromRun = await latestRunTarget(templates);
    if (fromRun) {
      options.openWorkflowView(fromRun);
      return;
    }
    options.openWorkflowView({
      workflowId: newestTemplate(templates)?.id ?? NEW_WORKFLOW_TAB_ID,
      initialMode: 'edit',
    });
  };

  return {handleOpenWorkflow};
}
