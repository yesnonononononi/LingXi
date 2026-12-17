import {onBeforeUnmount, onMounted, readonly, ref, type Ref} from 'vue';

/**
 * 侧栏会话行「多久没动过」标签共用的时钟。
 *
 * <p><b>为什么需要它</b>：标签最小刻度是分钟，而 `lastActivityAt` 是不变的 props ——
 * 没有外部驱动时，一个「5分钟」会在界面上冻一整天，读数是死的。</p>
 *
 * <p><b>为什么是模块级单例 + 引用计数</b>：侧栏一屏几十行会话，每行各起一个
 * `setInterval` 就是几十个定时器。这里只维护一个时钟，最后一个标签卸载时停表，
 * 不留下没人读的定时器。</p>
 *
 * <p>间隔取 30 秒：分钟刻度最多滞后半分钟，没必要为它每秒醒一次。</p>
 */
const TICK_MS = 30_000;

const now = ref(Date.now());
let timer: ReturnType<typeof setInterval> | null = null;
let subscribers = 0;

/**
 * 订阅共享时钟。
 *
 * <p>只在组件 `onMounted` / `onBeforeUnmount` 之间生效，SSR 下不启动定时器。</p>
 *
 * @returns 当前时间的只读响应式引用
 */
export function useSessionAgeClock(): Readonly<Ref<number>> {
  onMounted(() => {
    subscribers += 1;
    if (timer === null) {
      // 先把读数对齐到此刻：新挂载的标签不该沿用上一次停表时的旧时间。
      now.value = Date.now();
      timer = setInterval(() => {
        now.value = Date.now();
      }, TICK_MS);
    }
  });

  onBeforeUnmount(() => {
    subscribers = Math.max(0, subscribers - 1);
    if (subscribers === 0 && timer !== null) {
      clearInterval(timer);
      timer = null;
    }
  });

  return readonly(now);
}
