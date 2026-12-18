import {computed, type ComputedRef} from 'vue';
import {isSessionRunning} from '../utils/session';
import type {ChatSession} from '../types/chat';

/** 执行绑定锁的宿主注入。 */
export interface ExecutionBindingLockOptions {
  /** 当前会话：运行态取它的 {@code runStatus}。 */
  session: () => ChatSession | undefined;
  /** 受理请求在途（请求已发出、后端还没建出进行中的行）。 */
  isSubmitting: () => boolean;
}

/**
 * 执行绑定的唯一锁定判据：前端这一份与后端 {@code SessionExecutionGuard} 同口径。
 *
 * <p>两个条件任一成立即锁：会话正在执行（{@code RUNNING} / {@code SUSPENDED}；后端 {@code CREATED}
 * 在 VO 侧即 {@code RUNNING}），或受理请求在途（后端还没来得及把会话置成进行中，正是这段窗口里
 * 换绑会被后端按旧身份受理）。</p>
 *
 * <p>用它锁的是团队与单 Agent 两组控件；<b>不锁</b>发送意图与发送本身，也不锁模型、思考强度
 * 与审批档位（后三项都是全局设置，不在执行绑定接口里）。</p>
 */
export function useExecutionBindingLock(options: ExecutionBindingLockOptions): {
  bindingLocked: ComputedRef<boolean>;
} {
  const bindingLocked = computed<boolean>(() =>
    isSessionRunning(options.session()?.runStatus ?? null) || options.isSubmitting());
  return {bindingLocked};
}
