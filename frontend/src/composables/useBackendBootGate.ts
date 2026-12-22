/**
 * 首屏后端就绪门控。
 *
 * <p><b>唯一判据是 {@code GET /startup/ready} 200</b>：本地托管、远程后端、开发态同一套判据，
 * 前端不另立一份就绪语义。宿主侧（桌面端）只回答「为什么还没就绪」——拉起的后端在就绪前退出、
 * 端口被别的程序占用、产物缺失或超时，都在这里变成明确失败，而不是让首屏请求去打一个还没
 * 起来的端口。</p>
 *
 * <p>不归宿主托管的后端（用户把地址指向远程、或浏览器里直接跑）直接放行：那条路径本来就没有
 * 「本机冷启动」这道竞态，失败交给业务自己的错误态说话。</p>
 */
import {getCurrentScope, onScopeDispose, ref, type Ref} from 'vue';
import {resolveBackendOrigin} from '../utils/apiConfig';

/** 门控对外阶段。 */
export type BackendBootPhase = 'starting' | 'ready' | 'failed';

/** 宿主侧启动归因形态（与 Rust {@code BootReport} 对齐）。 */
export interface BackendBootReport {
  phase: 'unmanaged' | 'starting' | 'ready' | 'failed';
  reason?: string;
}

/** 门控依赖：默认走桌面端桥接，测试注入假实现。 */
export interface BackendBootGateDeps {
  /** 宿主托管的后端 origin；null 表示当前后端不归宿主托管，直接放行。 */
  managedOrigin: () => string | null;
  /** 探针：该后端的 {@code /startup/ready} 是否已放行。 */
  probeReady: (origin: string) => Promise<boolean>;
  /** 宿主侧启动归因；null 表示读不到（没有宿主桥）。 */
  readReport: () => Promise<BackendBootReport | null>;
  /** 让宿主重新拉起后端；返回是否真的重来了一轮。 */
  restartHost: () => Promise<boolean>;
  pollIntervalMs: number;
}

export interface BackendBootGate {
  phase: Ref<BackendBootPhase>;
  /** 失败归因机器码；非失败态为 null。 */
  failure: Ref<string | null>;
  retry: () => Promise<void>;
  /** 降级出口：带着失败态也进应用（远程地址填错时，改地址的设置页就在应用里面）。 */
  enterAnyway: () => void;
}

const DEFAULT_POLL_INTERVAL_MS = 300;
/** 单次探针上限：目标端口接了却不回应时，不能让门控一直挂在这一步。 */
const PROBE_TIMEOUT_MS = 1500;

function defaultManagedOrigin(): string | null {
  if (typeof window === 'undefined') return null;
  const hostOrigin = window.desktopAPI?.defaultBackendOrigin;
  if (!hostOrigin) return null;
  // 用户把后端地址指向别处（远程 / 局域网）时，本机后端起没起与首屏请求无关。
  return resolveBackendOrigin() === hostOrigin ? hostOrigin : null;
}

async function defaultProbeReady(origin: string): Promise<boolean> {
  try {
    const response = await fetch(`${origin}/startup/ready`, {
      cache: 'no-store',
      signal: AbortSignal.timeout(PROBE_TIMEOUT_MS),
    });
    return response.ok;
  } catch {
    return false;
  }
}

function desktopBackendBoot() {
  return typeof window === 'undefined' ? undefined : window.desktopAPI?.backendBoot;
}

async function defaultReadReport(): Promise<BackendBootReport | null> {
  const boot = desktopBackendBoot();
  if (!boot) return null;
  try {
    return await boot.report();
  } catch {
    return null;
  }
}

async function defaultRestartHost(): Promise<boolean> {
  const boot = desktopBackendBoot();
  if (!boot) return false;
  try {
    return await boot.retry();
  } catch {
    return false;
  }
}

function sleep(ms: number): Promise<void> {
  return new Promise(resolve => setTimeout(resolve, ms));
}

/**
 * 首屏门控：后端能接请求后才放业务页面进来。
 *
 * @param overrides 测试注入的依赖
 * @returns 阶段、失败归因与两个出路（重试 / 仍然进入）
 */
export function useBackendBootGate(overrides: Partial<BackendBootGateDeps> = {}): BackendBootGate {
  const deps: BackendBootGateDeps = {
    managedOrigin: defaultManagedOrigin,
    probeReady: defaultProbeReady,
    readReport: defaultReadReport,
    restartHost: defaultRestartHost,
    pollIntervalMs: DEFAULT_POLL_INTERVAL_MS,
    ...overrides,
  };

  const phase = ref<BackendBootPhase>('starting');
  const failure = ref<string | null>(null);
  // 每轮等待都有一个代号：重试与「仍然进入」靠推进代号让上一轮循环自然退出。
  let generation = 0;
  let disposed = false;

  const settle = (next: BackendBootPhase, reason: string | null = null): void => {
    phase.value = next;
    failure.value = reason;
  };

  const stale = (gen: number): boolean => disposed || gen !== generation;

  async function waitUntilReady(gen: number): Promise<void> {
    const origin = deps.managedOrigin();
    if (origin === null) {
      settle('ready');
      return;
    }
    for (;;) {
      if (await deps.probeReady(origin)) {
        if (!stale(gen)) settle('ready');
        return;
      }
      if (stale(gen)) return;
      const report = await deps.readReport();
      if (stale(gen)) return;
      // 探针与宿主是同一判据的两个观察面：宿主不托管、或已按其探针判过就绪，都不该继续拦人。
      if (!report || report.phase === 'unmanaged' || report.phase === 'ready') {
        settle('ready');
        return;
      }
      if (report.phase === 'failed') {
        settle('failed', report.reason ?? 'unknown');
        return;
      }
      await sleep(deps.pollIntervalMs);
    }
  }

  async function retry(): Promise<void> {
    const gen = ++generation;
    settle('starting');
    await deps.restartHost();
    if (stale(gen)) return;
    await waitUntilReady(gen);
  }

  function enterAnyway(): void {
    generation++;
    settle('ready');
  }

  void waitUntilReady(generation);
  if (getCurrentScope()) {
    onScopeDispose(() => {
      disposed = true;
      generation++;
    });
  }

  return {phase, failure, retry, enterAnyway};
}
