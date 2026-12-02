/**
 * 按 key 串行执行、期间只保留最新一次的合并队列。
 *
 * <p>插件常在 `activate()` 里连续同步调多次 `ctx.mcp.publish()`，宿主的 dispose 也是同步遍历：
 * 若每次都直接并发跑同步任务，就会出现「两路都查不到记录 → 并发新增撞名」「旧快照后完成覆盖新快照」
 * 「停用时的删除任务被更早的写入任务复活」这类竞态。这里收口成一条串行链：同一 key 同时只跑一个任务，
 * 期间新来的请求合并成「最新一次」，任务内部读最新快照即可，不做逐次同步。</p>
 */

type Runner = () => Promise<void>;

interface QueueState {
  /** 下一次要跑的任务；运行期间被新请求覆盖，保证用的是最新快照 */
  latest: Runner | null;
}

export interface SerialTaskQueue {
  schedule: (key: string, task: Runner) => void;
  /** 等待某 key 的串行链结束（测试与卸载收尾用）；没有在跑的任务时立即 resolve。 */
  drain: (key: string) => Promise<void>;
  /** 等待全部 key 结束。 */
  drainAll: () => Promise<void>;
}

/** @param onError 任务抛错时的上报入口；错误只上报，不中断同 key 后续合并的任务 */
export function createSerialTaskQueue(onError: (error: unknown) => void): SerialTaskQueue {
  const states = new Map<string, QueueState>();
  const chains = new Map<string, Promise<void>>();

  const run = async (key: string): Promise<void> => {
    const state = states.get(key);
    if (!state) return;
    try {
      while (state.latest) {
        const task = state.latest;
        state.latest = null;
        try {
          await task();
        } catch (error) {
          onError(error);
        }
      }
    } finally {
      states.delete(key);
    }
  };

  return {
    schedule(key, task) {
      const running = states.get(key);
      if (running) {
        running.latest = task;
        return;
      }
      states.set(key, {latest: task});
      const chain = run(key).finally(() => {
        chains.delete(key);
      });
      chains.set(key, chain);
    },
    async drain(key) {
      await chains.get(key);
    },
    async drainAll() {
      await Promise.all([...chains.values()]);
    },
  };
}
