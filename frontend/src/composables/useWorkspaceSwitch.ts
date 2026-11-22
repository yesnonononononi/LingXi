import type {Ref} from 'vue';
import {ref} from 'vue';
import type {DraftSessionResult} from './useDraftSession';

export interface WorkspaceSwitchOptions {
  localActiveWorkspaceId: Ref<string | number | null>;
  /** 由 {@link useDraftSession} 提供：按工作空间取（幂等建）草稿会话。 */
  ensureDraftSession: (workspaceId?: string | number | null) => Promise<DraftSessionResult>;
}

/**
 * 切换工作空间的唯一入口。
 *
 * <p><b>为什么必须收敛</b>：以前有多处直接给 {@code localActiveWorkspaceId} 赋值，结果是
 * 「工作区切了、会话还是别的工作区的」这种静默不一致 —— 用户下一条消息落在错的目录里。</p>
 *
 * <p>两类调用点语义不同，<b>不能合并</b>：</p>
 * <ul>
 *   <li>{@link useWorkspaceSwitch.switchWorkspaceTo} —— 用户主动切换/新建项目：
 *       切工作区 **并且** 切到该工作空间的草稿会话。</li>
 *   <li>{@link useWorkspaceSwitch.syncWorkspaceId} —— 内部回填（从会话详情取 workspaceId、
 *       初始化默认值、删除工作空间后的兜底）：只同步下拉框显示，绝不建会话 ——
 *       否则光是点开一个历史会话就会凭空造出草稿。</li>
 * </ul>
 */
export function useWorkspaceSwitch(options: WorkspaceSwitchOptions) {
  const {localActiveWorkspaceId, ensureDraftSession} = options;
  /** 切换在途：界面据此禁用下拉，避免连点切出两条草稿。 */
  const switchingWorkspace = ref(false);

  /** 用户主动切换：先切工作区，再切到该工作空间的草稿会话。 */
  const switchWorkspaceTo = async (workspaceId: string | number | null): Promise<DraftSessionResult> => {
    switchingWorkspace.value = true;
    try {
      localActiveWorkspaceId.value = workspaceId;
      return await ensureDraftSession(workspaceId);
    } finally {
      switchingWorkspace.value = false;
    }
  };

  /** 内部回填：只同步工作区 id，不触发建会话。 */
  const syncWorkspaceId = (workspaceId: string | number | null): void => {
    localActiveWorkspaceId.value = workspaceId;
  };

  return {switchingWorkspace, switchWorkspaceTo, syncWorkspaceId};
}
