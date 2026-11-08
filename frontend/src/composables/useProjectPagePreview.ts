/**
 * 项目页面预览的唯一状态源（阶段一）。
 *
 * <p>职责边界：本 composable 只持有「地址 / 提交后的地址 / 加载状态 / 加载尝试序号 / 订阅句柄」，
 * 不直接操作 DOM —— iframe 由 {@code ProjectPagePreview.vue} 渲染，以 {@code generation} 作 key。</p>
 *
 * <p>加载状态口径（硬性）：只允许「正在尝试加载 / 加载等待超时 / 已收到页面加载事件 / 已确认失败」。
 * iframe 的 {@code load} 事件与 HTTP 200 都不等于业务可用；界面另有一行固定说明「浏览模式 · 编辑能力尚未接入」。</p>
 *
 * <p>失败诊断只认主进程 {@code did-fail-load}（子 frame、目标 origin 匹配）——没有诊断证据时不编造原因。</p>
 */
import {computed, getCurrentInstance, onBeforeUnmount, ref} from 'vue';
import type {ComputedRef} from 'vue';
import {t} from '../i18n';
import {getGlideBridge, useGlideEditor} from './useGlideEditor';
import {getApiBaseUrl} from '../utils/apiConfig';
import type {ElectronGlideAPI, ElectronProjectPageAPI} from '../utils/platform';
import type {
  ProjectPageDiagnosticEvent,
  ProjectPageLoadState,
  ProjectPagePreviewApi,
  ProjectPageRejectReason,
  ProjectPageUrlResult,
  ProjectPageWatchRequest,
} from '../types/projectPagePreview';

/** 加载等待超时毫秒数；超时只改变提示，**不销毁** iframe（迟到的成功仍可更新状态）。 */
export const PROJECT_PAGE_LOAD_TIMEOUT_MS = 15000;

/** 允许的本机回环主机名，与 `electron/file-preview.cjs` 的 `resolveLocalBase` 口径一致。 */
const ALLOWED_HOSTNAMES: readonly string[] = ['localhost', '127.0.0.1', '[::1]'];

/** Chromium 错误码 → 便于理解的检查建议；未收录的码只回显主进程给的描述。 */
const FAILURE_HINT_KEYS: Record<number, string> = {
  // ERR_BLOCKED_BY_RESPONSE：跨源嵌入被响应头拒绝（X-Frame-Options / CSP frame-ancestors）
  [-27]: 'projectPagePreview.failureBlockedByResponse',
  // ERR_CONNECTION_REFUSED
  [-102]: 'projectPagePreview.failureConnectionRefused',
  // ERR_CONNECTION_TIMED_OUT
  [-118]: 'projectPagePreview.failureConnectionTimeout',
  // ERR_CONNECTION_RESET
  [-101]: 'projectPagePreview.failureConnectionReset',
  // ERR_NAME_NOT_RESOLVED
  [-105]: 'projectPagePreview.failureNameNotResolved',
  // ERR_CERT_AUTHORITY_INVALID / ERR_CERT_COMMON_NAME_INVALID
  [-202]: 'projectPagePreview.failureCertificate',
  [-200]: 'projectPagePreview.failureCertificate',
};

/** 地址校验失败原因 → i18n key。 */
const REJECT_KEYS: Record<ProjectPageRejectReason, string> = {
  empty: 'projectPagePreview.rejectEmpty',
  malformed: 'projectPagePreview.rejectMalformed',
  protocol: 'projectPagePreview.rejectProtocol',
  host: 'projectPagePreview.rejectHost',
  port: 'projectPagePreview.rejectPort',
  credentials: 'projectPagePreview.rejectCredentials',
};

/** 状态 → i18n key。 */
const STATE_KEYS: Record<ProjectPageLoadState, string> = {
  idle: 'projectPagePreview.statusIdle',
  loading: 'projectPagePreview.statusLoading',
  loaded: 'projectPagePreview.statusLoaded',
  timeout: 'projectPagePreview.statusTimeout',
  failed: 'projectPagePreview.statusFailed',
};

/**
 * 校验用户输入的页面地址。
 *
 * <p>只接受 http/https + 本机回环主机 + 明确端口，禁止账号密码；path / query / hash 全部保留。</p>
 *
 * @param input 用户原始输入。
 * @returns 规范化后的 URL 与 origin，或失败原因码。
 */
export function validateProjectPageUrl(input: string): ProjectPageUrlResult {
  const raw = typeof input === 'string' ? input.trim() : '';
  if (!raw) {
    return {ok: false, reason: 'empty'};
  }
  let parsed: URL;
  try {
    parsed = new URL(raw);
  } catch {
    return {ok: false, reason: 'malformed'};
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    return {ok: false, reason: 'protocol'};
  }
  if (parsed.username || parsed.password) {
    return {ok: false, reason: 'credentials'};
  }
  if (!ALLOWED_HOSTNAMES.includes(parsed.hostname)) {
    return {ok: false, reason: 'host'};
  }
  if (!parsed.port) {
    return {ok: false, reason: 'port'};
  }
  return {ok: true, url: parsed.toString(), origin: parsed.origin};
}

/** 取主进程暴露的页面预览通道；Web 端（无 preload）返回 undefined。 */
function getProjectPageBridge(): ElectronProjectPageAPI | undefined {
  if (typeof window === 'undefined') {
    return undefined;
  }
  return window.electronAPI?.projectPage;
}

/** 取编辑通道桥接（优先用测试注入的实现）。 */
function resolveGlideBridge(injected?: () => ElectronGlideAPI | undefined): ElectronGlideAPI | undefined {
  return typeof injected === 'function' ? injected() : getGlideBridge();
}/** composable 选项。 */
export interface UseProjectPagePreviewOptions {
  /** 加载等待超时毫秒数；测试可注入更短的值。 */
  timeoutMs?: number;
  /** 编辑器层等待超时毫秒数（阶段二）；测试可注入更短的值。 */
  glideTimeoutMs?: number;
  /** 退出编辑时等待在途回执的毫秒数（阶段二）。 */
  glideStopTimeoutMs?: number;
  /** 编辑通道桥接来源（测试可注入假实现）。 */
  glideBridge?: () => ElectronGlideAPI | undefined;
  /** 当前会话标识来源（编辑通道解析工作区要用）；默认返回 undefined。 */
  sessionProvider?: () => string | number | undefined;
}

/**
 * 创建页面预览状态机。
 *
 * @param options 可选配置（超时时长）。
 * @returns 页面预览 API，供 ChatView provide 给预览面板。
 */
export function useProjectPagePreview(
  options: UseProjectPagePreviewOptions = {},
): ProjectPagePreviewApi {
  const timeoutMs =
    typeof options.timeoutMs === 'number' && options.timeoutMs > 0
      ? options.timeoutMs
      : PROJECT_PAGE_LOAD_TIMEOUT_MS;

  const open = ref<boolean>(false);
  const addressInput = ref<string>('');
  const committedUrl = ref<string>('');
  const committedOrigin = ref<string>('');
  const loadState = ref<ProjectPageLoadState>('idle');
  const generation = ref<number>(0);
  const addressError = ref<string>('');
  const failureDetail = ref<string>('');
  const failureCode = ref<number>(0);
  let timer: ReturnType<typeof setTimeout> | undefined;
  let unsubscribe: (() => void) | undefined;
  /** 会话标识来源（编辑通道要用；由 ChatView 注册）。 */
  let sessionProvider: () => string | number | undefined =
    typeof options.sessionProvider === 'function' ? options.sessionProvider : () => undefined;
  /** 编辑服务状态推送的取消订阅函数（进编辑通道时建立，退出时释放）。 */
  let unsubscribeGlideState: (() => void) | undefined;

  /**
   * 编辑通道状态机（阶段二）。
   *
   * <p>组合而不是继承：阶段一的浏览状态机一个字都不改，编辑链路自己一整套 ref 组。
   * 两者共享的只有「主进程订阅」与「地址输入」——订阅必须共享，因为主进程对同一
   * webContents 只保留一条有效会话，两个订阅会互相顶掉。</p>
   */
  const glide = useGlideEditor({
    timeoutMs: options.glideTimeoutMs,
    stopTimeoutMs: options.glideStopTimeoutMs,
    bridge: options.glideBridge,
    addressProvider: () => addressInput.value,
    onAddressRejected: (message: string) => {
      // 地址不合法时不进编辑通道：文案落回浏览态的地址行，用户改一下就能重试。
      addressError.value = message;
    },
    onWatchNeeded: () => {
      ensureSubscription();
      ensureGlideStateSubscription();
    },
    onExit: () => {
      // 退出编辑：退订两层订阅并回到浏览态（浏览态的地址与状态保持原样）。
      releaseSubscription();
      releaseGlideStateSubscription();
      if (committedUrl.value) {
        ensureSubscription();
      }
    },
  });

  /** 编辑通道的「当前代」：编辑态用 glide 的代次，浏览态用阶段一的代次。 */
  const activeGeneration = (): number =>
    glide.channel.value === 'edit' ? glide.generation.value : generation.value;

  /** 建立 `glide:state` 推送订阅（只建一次）。 */
  const ensureGlideStateSubscription = (): void => {
    const bridge = resolveGlideBridge(options.glideBridge);
    if (!bridge || unsubscribeGlideState) {
      return;
    }
    try {
      unsubscribeGlideState = bridge.onState((snapshots) => {
        glide.applyServiceSnapshot(snapshots);
      });
    } catch {
      unsubscribeGlideState = undefined;
    }
  };

  /** 释放 `glide:state` 订阅。 */
  const releaseGlideStateSubscription = (): void => {
    unsubscribeGlideState?.();
    unsubscribeGlideState = undefined;
  };

  const clearTimer = (): void => {
    if (timer !== undefined) {
      clearTimeout(timer);
      timer = undefined;
    }
  };

  /**
   * 为指定代起一次「加载等待超时」计时器。
   *
   * <p>每次真正开始等待（新尝试、或同一代内页面又发起一次加载）都要重新起表：
   * 只在 loaded 时 clearTimer 而不重开，页内二次加载挂住就会永久停在「正在尝试加载…」。</p>
   *
   * @param attempt 计时器归属的 generation；非当前代的结果被丢弃。
   */
  const armTimeout = (attempt: number): void => {
    clearTimer();
    timer = setTimeout(() => {
      timer = undefined;
      // 迟到计时器：只有当前代仍在等待时才降级为超时提示。
      if (generation.value !== attempt) {
        return;
      }
      if (loadState.value === 'loading') {
        loadState.value = 'timeout';
      }
    }, timeoutMs);
  };

  /** 释放主进程订阅：先退订再忘掉 origin，避免把旧 origin 丢掉。 */
  const releaseSubscription = (): void => {
    const bridge = getProjectPageBridge();
    const origin = committedOrigin.value;
    unsubscribe?.();
    unsubscribe = undefined;
    if (bridge && origin) {
      // 退订失败不影响界面状态；主进程在 webContents destroyed 时也会自行摘监听器。
      void Promise.resolve(bridge.unwatch()).catch(() => undefined);
    }
  };

  /**
   * 主进程诊断事件的唯一归并入口。
   *
   * <p>⚠️ generation 必须参与判断：旧地址 / 旧尝试的迟到结果不得覆盖新地址的状态
   * （计划书阶段一验收第 6 条）。</p>
   */
  const applyDiagnosticEvent = (event: ProjectPageDiagnosticEvent): void => {
    if (!event || typeof event !== 'object' || typeof event.type !== 'string') {
      return;
    }
    // 编辑通道：事件按 layer 分派给编辑状态机；浏览态那一套**完全不动**（阶段一零回归）。
    if (glide.channel.value === 'edit') {
      glide.applyEvent(event);
      return;
    }
    if (event.generation !== generation.value) {
      return;
    }
    if (event.type === 'did-fail-load') {
      clearTimer();
      const code = typeof event.errorCode === 'number' ? event.errorCode : 0;
      failureDetail.value = typeof event.errorDescription === 'string' ? event.errorDescription : '';
      loadState.value = 'failed';
      addressError.value = '';
      // 失败原因码留给 diagnoseText 使用；这里只记录一次，不做二次猜测。
      failureCode.value = code;
      return;
    }
    if (event.type === 'did-finish-load') {
      // 已确认失败时后续成功事件不覆盖失败结论（同一代内失败是粘性的）。
      if (loadState.value === 'failed') {
        return;
      }
      clearTimer();
      loadState.value = 'loaded';
      return;
    }
    if (event.type === 'did-start-loading') {
      if (loadState.value === 'failed') {
        return;
      }
      // 同一代内页面又发起了一次加载：语义上确实重新开始等了，状态回到 loading，
      // 并且**必须重新起超时计时器** —— 否则这次等待没有任何兜底，界面会永久停在「正在尝试加载…」。
      loadState.value = 'loading';
      armTimeout(generation.value);
    }
  };

  /**
   * 建立订阅（只订阅一次），并把当前的 origin + generation 交给主进程做 frame 匹配。
   *
   * <p>桌面端缺失（Web 开发模式）时静默跳过：页面仍能加载，只是没有主进程诊断。</p>
   */
  const ensureSubscription = (): void => {
    const bridge = getProjectPageBridge();
    if (!bridge) {
      return;
    }
    if (!unsubscribe) {
      try {
        unsubscribe = bridge.onEvent(applyDiagnosticEvent);
      } catch {
        unsubscribe = undefined;
      }
    }
    // 编辑态必须把编辑器 origin 一起交给主进程：否则两层 frame 的事件无法归因。
    const request: ProjectPageWatchRequest = {
      origin: committedOrigin.value,
      generation: activeGeneration(),
    };
    if (glide.channel.value === 'edit' && glide.editorOrigin.value) {
      request.editorOrigin = glide.editorOrigin.value;
    }
    void Promise.resolve(bridge.watch(request)).catch(() => undefined);
  };

  /**
   * 发起一次新的加载尝试：换代 → 换 iframe 实例 → 起超时计时器 → 重新订阅。
   *
   * @param url 已校验通过的完整地址。
   * @param origin 该地址的 origin。
   */
  const startAttempt = (url: string, origin: string): void => {
    clearTimer();
    generation.value += 1;
    const attempt = generation.value;
    committedUrl.value = url;
    committedOrigin.value = origin;
    loadState.value = 'loading';
    addressError.value = '';
    failureDetail.value = '';
    failureCode.value = 0;
    open.value = true;
    armTimeout(attempt);
    ensureSubscription();
  };

  const updateAddress = (value: string): void => {
    addressInput.value = typeof value === 'string' ? value : '';
    addressError.value = '';
  };

  const openAddress = (address?: string): void => {
    open.value = true;
    if (typeof address !== 'string') {
      return;
    }
    const result = validateProjectPageUrl(address);
    if (!result.ok) {
      addressError.value = t(REJECT_KEYS[result.reason]);
      return;
    }
    addressInput.value = result.url;
    startAttempt(result.url, result.origin);
  };

  const reload = (): void => {
    if (!committedUrl.value) {
      return;
    }
    startAttempt(committedUrl.value, committedOrigin.value);
  };

  const close = (): void => {
    // 先退出编辑通道（等在途回执），再走阶段一的浏览态清理：顺序反了会让在途写入无回执。
    if (glide.channel.value === 'edit') {
      void glide.exitEdit();
    }
    releaseGlideStateSubscription();
    clearTimer();
    releaseSubscription();
    generation.value += 1;
    committedUrl.value = '';
    committedOrigin.value = '';
    loadState.value = 'idle';
    addressError.value = '';
    failureDetail.value = '';
    failureCode.value = 0;
    open.value = false;
  };

  const handleFrameLoad = (): void => {
    if (!committedUrl.value) {
      return;
    }
    // iframe 的 load 事件是弱证据：被拒绝嵌入 / 连接失败时它同样会触发，
    // 因此同一代内已确认失败时不覆盖失败结论。
    applyDiagnosticEvent({type: 'did-finish-load', generation: generation.value});
  };

  const statusText: ComputedRef<string> = computed(() => t(STATE_KEYS[loadState.value]));
  const diagnoseText: ComputedRef<string> = computed(() => {
    if (loadState.value === 'timeout') {
      return t('projectPagePreview.hintTimeout');
    }
    if (loadState.value !== 'failed') {
      return '';
    }
    const hintKey = FAILURE_HINT_KEYS[failureCode.value] ?? 'projectPagePreview.failureGeneric';
    const hint = t(hintKey);
    return failureDetail.value ? `${hint}（${failureDetail.value}）` : hint;
  });

  /**
   * 切换通道。
   *
   * @param next 目标通道。
   */
  const switchChannel = async (next: 'browse' | 'edit'): Promise<void> => {
    if (next === 'browse') {
      await glide.exitEdit();
      return;
    }
    const address = committedUrl.value || addressInput.value;
    const result = validateProjectPageUrl(address);
    if (!result.ok) {
      addressError.value = t(REJECT_KEYS[result.reason]);
      return;
    }
    // 编辑通道要求 http 回环 + 端口；https 只允许走浏览（上游代理恒定打 targetPort）。
    addressInput.value = result.url;
    committedUrl.value = result.url;
    committedOrigin.value = result.origin;
    open.value = true;
    addressError.value = '';
    const sessionId = sessionProvider();
    await glide.enterEdit(result.url, {
      baseUrl: getApiBaseUrl() || 'http://localhost:8088',
      sessionId: String(sessionId ?? ''),
    });
  };

  /**
   * 注册会话上下文来源（ChatView 在 setup 里调一次）。
   *
   * @param provider 返回当前会话标识的函数。
   */
  const setSessionContext = (provider: () => string | number | undefined): void => {
    sessionProvider = typeof provider === 'function' ? provider : () => undefined;
  };

  const api: ProjectPagePreviewApi = {
    channel: glide.channel,
    glide,
    switchChannel,
    setSessionContext,
    open,
    addressInput,
    committedUrl,
    committedOrigin,
    loadState,
    generation,
    addressError,
    failureDetail,
    statusText,
    diagnoseText,
    openAddress,
    updateAddress,
    reload,
    close,
    handleFrameLoad,
    applyDiagnosticEvent,
  };

  if (getCurrentInstance()) {
    onBeforeUnmount(() => {
      close();
    });
  }

  return api;
}
