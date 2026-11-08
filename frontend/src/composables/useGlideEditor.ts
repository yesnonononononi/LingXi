/**
 * 项目页面「编辑通道」状态机（阶段二）。
 *
 * <p>纯逻辑、零 DOM：本 composable 只做状态迁移，iframe 由 {@code ProjectPagePreview.vue} 渲染。
 * 这样单测（`tests/glideEditor.test.ts`）可以在 node 里直接驱动它，不需要浏览器。</p>
 *
 * <p>四条硬口径：</p>
 * <ol>
 *   <li><b>浏览态零回归</b>：本模块不碰阶段一的 {@code loadState / addressError / diagnoseText}，
 *       通道默认 `browse`，阶段一的使用方式完全不变。</li>
 *   <li><b>三层失败归属</b>：服务层（`glide:start` 失败 / 服务进程崩）、编辑器层（`layer==='editor'`）、
 *       页面层（`layer==='page'`）。三层文案互不复用，任何文案都不出现「已写入源码」。</li>
 *   <li><b>代次双保险</b>：主进程按 webContents 只留最新订阅，渲染层这里再按 {@code generation} 丢事件
 *       （变异自检的靶点之一：删掉这条判断，「旧代事件不改状态」用例必须变红）。</li>
 *   <li><b>成功字样只在有回执时出现</b>：{@code savedNotice} 仅在
 *       {@code success===true && changedFiles.length>0} 时非空（设计 D6）。</li>
 * </ol>
 */
import {computed, ref} from 'vue';
import type {ComputedRef, Ref} from 'vue';
import {t} from '../i18n';
import type {ElectronGlideAPI} from '../utils/platform';
import type {
  GlideChannel,
  GlideDiagnosticEvent,
  GlideEditorApi,
  GlideEditorPhase,
  GlideFailureLayer,
  GlideFrameLayer,
  GlidePrefillResult,
  GlideServiceState,
  GlideSessionContext,
  GlideStartResult,
  GlideStatusSnapshot,
  GlideWriteReceipt,
} from '../types/glideEditor';

/** 编辑器层等待超时：编辑器 425KB HTML + 上游脚本，15s 是阶段一的同款量级。 */
export const GLIDE_EDITOR_TIMEOUT_MS = 15000;

/** 退出编辑时等待在途回执的上限（设计要求 ≤5s）。 */
export const GLIDE_STOP_TIMEOUT_MS = 5000;

/** 允许的编辑入口主机名（回环）。 */
const ALLOWED_HOSTNAMES: readonly string[] = ['localhost', '127.0.0.1', '[::1]'];

/** 编辑阶段 → i18n key（三层失败文案不在这里，见 `failureTitle` / `failureHint`）。 */
const PHASE_KEYS: Record<GlideEditorPhase, string> = {
  idle: 'glideEditor.phaseIdle',
  validating: 'glideEditor.phaseValidating',
  starting: 'glideEditor.phaseStarting',
  loadingEditor: 'glideEditor.phaseLoadingEditor',
  editorReady: 'glideEditor.phaseEditorReady',
  editing: 'glideEditor.phaseEditing',
  timeout: 'glideEditor.phaseTimeout',
  failed: 'glideEditor.phaseFailed',
  stopping: 'glideEditor.phaseStopping',
};

/** 编辑入口地址校验结果。 */
type EditableAddressResult =
  | {ok: true; url: string; port: number}
  | {ok: false; key: string};

/**
 * 校验编辑入口地址：**只接受 http 回环地址且带端口**。
 *
 * <p>比浏览通道更严：上游代理恒定打 targetPort，https 地址要么打不通要么被证书拦住，
 * 与其让用户等 15 秒超时，不如当场拒绝并说明「请用浏览通道看 https 页面」。</p>
 *
 * @param address 用户地址。
 * @returns 校验通过时带规范化 URL 与端口，失败时带 i18n key。
 */
export function validateEditableAddress(address: string): EditableAddressResult {
  const raw = typeof address === 'string' ? address.trim() : '';
  if (!raw) {
    return {ok: false, key: 'projectPagePreview.rejectEmpty'};
  }
  let parsed: URL;
  try {
    parsed = new URL(raw);
  } catch {
    return {ok: false, key: 'projectPagePreview.rejectMalformed'};
  }
  if (parsed.protocol === 'https:') {
    return {ok: false, key: 'glideEditor.rejectHttps'};
  }
  if (parsed.protocol !== 'http:') {
    return {ok: false, key: 'projectPagePreview.rejectProtocol'};
  }
  if (parsed.username || parsed.password) {
    return {ok: false, key: 'projectPagePreview.rejectCredentials'};
  }
  if (!ALLOWED_HOSTNAMES.includes(parsed.hostname)) {
    return {ok: false, key: 'projectPagePreview.rejectHost'};
  }
  if (!parsed.port) {
    return {ok: false, key: 'projectPagePreview.rejectPort'};
  }
  return {ok: true, url: parsed.toString(), port: Number(parsed.port)};
}

/**
 * 把项目页面地址转成 Glide 代理路径（**相对**路径，保住 hash）。
 *
 * <p>上游 `loadApp()` 对绝对 URL 只保留 pathname+search，hash 会被丢掉；相对
 * `/__glide_proxy__/...` 则原样使用 —— 这就是预填必须用相对形态的原因（设计 F14）。</p>
 *
 * @param address 已校验的项目页面地址。
 * @returns 形如 `/__glide_proxy__/notes?tab=theme#section` 的代理路径。
 */
export function buildProxyPath(address: string): string {
  try {
    const parsed = new URL(address);
    return `/__glide_proxy__${parsed.pathname}${parsed.search}${parsed.hash}`;
  } catch {
    // 解析失败时不编造路径：返回空串，调用方据此跳过预填。
    return '';
  }
}

/**
 * 写入是否真的落盘（界面允许出现「已保存」的**唯一**判据）。
 *
 * @param receipt 上游回执。
 * @returns 同时满足 `success===true` 与 `changedFiles.length>0` 时为 true。
 */
export function isWriteConfirmed(receipt: GlideWriteReceipt | undefined | null): boolean {
  if (!receipt || receipt.success !== true) {
    return false;
  }
  return Array.isArray(receipt.changedFiles) && receipt.changedFiles.length > 0;
}

/** 取主进程暴露的编辑通道；Web 端（无 preload）返回 undefined。 */
export function getGlideBridge(): ElectronGlideAPI | undefined {
  if (typeof window === 'undefined') {
    return undefined;
  }
  return window.electronAPI?.glide;
}

/** 取 URL 的 origin（失败返回空串）。 */
function originOf(url: string): string {
  try {
    return new URL(url).origin;
  } catch {
    return '';
  }
}

/** composable 选项。 */
export interface UseGlideEditorOptions {
  /** 编辑器层等待超时毫秒数（测试可注入更短的值）。 */
  timeoutMs?: number;
  /** 退出时等待在途回执的毫秒数（测试可注入更短的值）。 */
  stopTimeoutMs?: number;
  /** 编辑通道桥接来源（测试可注入假实现）。 */
  bridge?: () => ElectronGlideAPI | undefined;
  /** 当前项目页面地址（供 {@link GlideEditorApi.switchChannel} 使用）。 */
  addressProvider?: () => string;
  /** 地址被拒绝时的回调（宿主把文案交给浏览态地址行展示）。 */
  onAddressRejected?: (message: string) => void;
  /** 需要（重新）建立主进程订阅时调用：编辑器 origin 变了，订阅必须换成两层。 */
  onWatchNeeded?: () => void;
  /** 退出编辑后调用：宿主据此退订并把通道切回浏览。 */
  onExit?: () => void;
}

/**
 * 创建编辑通道状态机。
 *
 * @param options 可选配置与宿主回调。
 * @returns 编辑通道 API（由 `useProjectPagePreview` 组合后注入给面板）。
 */
export function useGlideEditor(options: UseGlideEditorOptions = {}): GlideEditorApi {
  const timeoutMs =
    typeof options.timeoutMs === 'number' && options.timeoutMs > 0
      ? options.timeoutMs
      : GLIDE_EDITOR_TIMEOUT_MS;
  const stopTimeoutMs =
    typeof options.stopTimeoutMs === 'number' && options.stopTimeoutMs > 0
      ? options.stopTimeoutMs
      : GLIDE_STOP_TIMEOUT_MS;
  const resolveBridge = options.bridge ?? getGlideBridge;

  const channel = ref<GlideChannel>('browse');
  const phase = ref<GlideEditorPhase>('idle');
  const serviceState = ref<GlideServiceState>('idle');
  const failureLayer = ref<GlideFailureLayer>('');
  const editorUrl = ref<string>('');
  const editorOrigin = ref<string>('');
  const targetPort = ref<number>(0);
  const editorPort = ref<number>(0);
  const version = ref<string>('');
  const logTail = ref<readonly string[]>([]);
  const serviceError = ref<string>('');
  const failureCode = ref<number>(0);
  const failureDetail = ref<string>('');
  const generation = ref<number>(0);
  const prefillApplied = ref<boolean>(false);
  const prefillHint = ref<string>('');
  const writeUnconfirmedText = ref<string>('');
  const savedNotice = ref<string>('');
  const workspaceRoot = ref<string>('');
  const proxyPath = ref<string>('');

  let timer: ReturnType<typeof setTimeout> | undefined;
  let exitPromise: Promise<void> | null = null;
  let lastAddress = '';
  let lastContext: GlideSessionContext | null = null;

  const clearTimer = (): void => {
    if (timer !== undefined) {
      clearTimeout(timer);
      timer = undefined;
    }
  };

  /**
   * 为指定代起一次编辑器层超时计时器。
   *
   * <p>超时只改提示、**不销毁**实例：迟到的成功仍会更新状态（阶段一同款粘性口径）。</p>
   *
   * @param attempt 计时器归属的 generation。
   */
  const armTimeout = (attempt: number): void => {
    clearTimer();
    timer = setTimeout(() => {
      if (attempt !== generation.value) {
        return;
      }
      if (phase.value === 'loadingEditor') {
        phase.value = 'timeout';
      }
    }, timeoutMs);
  };

  /**
   * 预填编辑器地址（fail-soft：失败只提示，不抛错、不阻塞）。
   *
   * @param attempt 发起预填时的 generation。
   */
  const runPrefill = async (attempt: number): Promise<void> => {
    const bridge = resolveBridge();
    const path = proxyPath.value;
    if (!bridge || !path || !editorOrigin.value || attempt !== generation.value) {
      return;
    }
    let result: {ok: boolean; data?: GlidePrefillResult} | undefined;
    try {
      result = await bridge.prefill({editorOrigin: editorOrigin.value, proxyPath: path});
    } catch {
      result = undefined;
    }
    // 迟到的预填结果不得污染新一代状态。
    if (attempt !== generation.value) {
      return;
    }
    const applied = Boolean(result && result.ok && result.data && result.data.applied);
    prefillApplied.value = applied;
    prefillHint.value = applied ? '' : t('glideEditor.prefillManualHint', {path});
  };

  /**
   * 主进程诊断事件的唯一归并入口。
   *
   * <p>⚠️ 两道闸门：代次（`generation`）与通道（只在 edit 下生效）。两者任一被去掉，
   * 都会让旧连接/旧通道的事件改到当前状态。</p>
   *
   * @param event 主进程推送的事件。
   */
  const applyEvent = (event: GlideDiagnosticEvent): void => {
    if (!event || typeof event !== 'object' || typeof event.type !== 'string') {
      return;
    }
    // 代次守卫：旧地址/旧尝试的迟到结果一律丢弃。
    if (event.generation !== generation.value) {
      return;
    }
    if (channel.value !== 'edit') {
      return;
    }
    const layer: GlideFrameLayer = event.layer === 'editor' ? 'editor' : 'page';
    if (event.type === 'did-fail-load') {
      if (layer === 'page' && failureLayer.value === 'editor') {
        // 编辑器都没起来，内层不属于本通道的失败证据。
        return;
      }
      clearTimer();
      failureLayer.value = layer;
      failureCode.value = typeof event.errorCode === 'number' ? event.errorCode : 0;
      failureDetail.value = typeof event.errorDescription === 'string' ? event.errorDescription : '';
      phase.value = 'failed';
      return;
    }
    if (event.type === 'did-finish-load') {
      if (layer === 'editor') {
        if (phase.value === 'failed' && failureLayer.value === 'editor') {
          return;
        }
        clearTimer();
        if (phase.value !== 'editing') {
          phase.value = 'editorReady';
        }
        // 编辑器就绪后才预填：DOM 钩子（#app-url / loadApp）那时才存在。
        void runPrefill(event.generation);
        return;
      }
      if (failureLayer.value === 'editor') {
        return;
      }
      if (phase.value === 'failed' && failureLayer.value === 'page') {
        return;
      }
      failureLayer.value = '';
      failureCode.value = 0;
      failureDetail.value = '';
      phase.value = 'editing';
      return;
    }
    // did-start-loading
    if (layer === 'editor' && phase.value === 'loadingEditor') {
      // 编辑器页内二次加载：语义上重新开始等，必须重开计时器。
      armTimeout(event.generation);
    }
  };

  /**
   * `glide:state` 推送入口：只认本实例的 workspaceRoot。
   *
   * @param snapshots 全部实例快照。
   */
  const applyServiceSnapshot = (snapshots: readonly GlideStatusSnapshot[]): void => {
    if (!Array.isArray(snapshots) || !workspaceRoot.value) {
      return;
    }
    const entry = snapshots.find((item) => item && item.workspaceRoot === workspaceRoot.value);
    if (!entry) {
      return;
    }
    serviceState.value = entry.state;
    logTail.value = Array.isArray(entry.logTail) ? entry.logTail.slice(-20) : [];
    if (entry.state === 'failed' && phase.value !== 'failed') {
      clearTimer();
      failureLayer.value = 'service';
      phase.value = 'failed';
      serviceError.value = entry.lastError
        ? t('glideEditor.serviceFailureWithCode', {code: entry.lastError})
        : t('glideEditor.serviceFailureGeneric');
    }
  };

  /**
   * 写入回执入口：界面「已保存」字样的唯一开关。
   *
   * @param receipt 上游事务回执。
   */
  const applyWriteReceipt = (receipt: GlideWriteReceipt): void => {
    if (!isWriteConfirmed(receipt)) {
      // 失败或「无改动」都必须清掉上一次的成功提示，避免张冠李戴。
      savedNotice.value = '';
      return;
    }
    savedNotice.value = t('glideEditor.savedFiles', {
      count: receipt.changedFiles.length,
      files: receipt.changedFiles.join(', '),
    });
  };

  /**
   * 进入编辑通道。
   *
   * @param address 项目页面地址。
   * @param context 会话上下文。
   */
  const enterEdit = async (address: string, context: GlideSessionContext): Promise<void> => {
    if (exitPromise) {
      // 上一次退出还没走完（在途回执），先等它收尾再进，避免两条链路同时动服务。
      await exitPromise;
    }
    channel.value = 'edit';
    phase.value = 'validating';
    clearTimer();
    lastAddress = typeof address === 'string' ? address.trim() : '';
    lastContext =
      context && typeof context.sessionId !== 'undefined' && context.sessionId !== null
        ? {baseUrl: String(context.baseUrl || ''), sessionId: String(context.sessionId)}
        : null;
    failureLayer.value = '';
    failureCode.value = 0;
    failureDetail.value = '';
    serviceError.value = '';
    logTail.value = [];
    savedNotice.value = '';
    writeUnconfirmedText.value = '';
    prefillApplied.value = false;
    prefillHint.value = '';

    const checked = validateEditableAddress(lastAddress);
    if (!checked.ok) {
      phase.value = 'idle';
      channel.value = 'browse';
      options.onAddressRejected?.(t(checked.key));
      return;
    }
    if (!lastContext || !/^\d+$/.test(lastContext.sessionId)) {
      phase.value = 'idle';
      channel.value = 'browse';
      options.onAddressRejected?.(t('glideEditor.rejectNoSession'));
      return;
    }

    const bridge = resolveBridge();
    if (!bridge) {
      serviceState.value = 'failed';
      failureLayer.value = 'service';
      phase.value = 'failed';
      serviceError.value = t('glideEditor.serviceUnavailable');
      return;
    }

    // 换代：任何在途结果（含上一次 start 的回执）都作废。
    generation.value += 1;
    const attempt = generation.value;
    targetPort.value = checked.port;
    proxyPath.value = buildProxyPath(checked.url);
    phase.value = 'starting';

    let result: Awaited<ReturnType<ElectronGlideAPI['start']>> | undefined;
    try {
      result = await bridge.start({
        baseUrl: lastContext.baseUrl,
        sessionId: lastContext.sessionId,
        targetUrl: checked.url,
      });
    } catch {
      result = undefined;
    }
    if (attempt !== generation.value) {
      return;
    }
    if (!result || !result.ok) {
      serviceState.value = 'failed';
      failureLayer.value = 'service';
      phase.value = 'failed';
      const code = result && !result.ok ? result.code : undefined;
      const reason = result && !result.ok ? result.error : '';
      serviceError.value = code
        ? t('glideEditor.serviceFailureWithCode', {code})
        : reason || t('glideEditor.serviceFailureGeneric');
      return;
    }
    const data: GlideStartResult = result.data;
    editorUrl.value = data.editorUrl;
    editorOrigin.value = originOf(data.editorUrl);
    editorPort.value = typeof data.editorPort === 'number' ? data.editorPort : 0;
    targetPort.value = typeof data.targetPort === 'number' ? data.targetPort : checked.port;
    version.value = typeof data.version === 'string' ? data.version : '';
    workspaceRoot.value = typeof data.workspaceRoot === 'string' ? data.workspaceRoot : '';
    serviceState.value = 'ready';
    phase.value = 'loadingEditor';
    armTimeout(attempt);
    // 订阅必须换成「两层」：editorOrigin 参与 frame 归因。
    options.onWatchNeeded?.();
  };

  /**
   * 退出编辑通道：先等在途回执（≤ stopTimeoutMs），再销毁实例并换代。
   *
   * <p>⚠️ 「关闭面板 / 切会话 / 切工作区」都必须走这里。直接清状态会让在途写入既没有回执
   * 也没有提示，用户以为写进去了。</p>
   *
   * @returns 收尾完成后 resolve。
   */
  const exitEdit = (): Promise<void> => {
    if (exitPromise) {
      return exitPromise;
    }
    phase.value = 'stopping';
    clearTimer();
    exitPromise = (async () => {
      const bridge = resolveBridge();
      let unconfirmed = false;
      if (bridge) {
        let stopTimer: ReturnType<typeof setTimeout> | undefined;
        const timeout = new Promise<'timeout'>((resolve) => {
          stopTimer = setTimeout(() => resolve('timeout'), stopTimeoutMs);
        });
        const call = Promise.resolve()
          .then(() => bridge.stop())
          .then((result) => (result && result.ok ? {kind: 'ok' as const, data: result.data} : {kind: 'error' as const}))
          .catch(() => ({kind: 'error' as const}));
        const outcome = await Promise.race([call, timeout]);
        if (stopTimer !== undefined) {
          clearTimeout(stopTimer);
        }
        if (outcome === 'timeout') {
          unconfirmed = true;
        } else if (outcome.kind === 'ok' && outcome.data && outcome.data.writesUnconfirmed) {
          unconfirmed = true;
        }
      }
      writeUnconfirmedText.value = unconfirmed ? t('glideEditor.writeUnconfirmed') : '';
      editorUrl.value = '';
      editorOrigin.value = '';
      editorPort.value = 0;
      workspaceRoot.value = '';
      logTail.value = [];
      serviceState.value = 'idle';
      prefillApplied.value = false;
      prefillHint.value = '';
      proxyPath.value = '';
      failureLayer.value = '';
      failureCode.value = 0;
      failureDetail.value = '';
      serviceError.value = '';
      savedNotice.value = '';
      phase.value = 'idle';
      channel.value = 'browse';
      // 换代：编辑器 iframe 以 generation 作 key，退出后旧代事件必然被丢弃。
      generation.value += 1;
      options.onExit?.();
    })().finally(() => {
      exitPromise = null;
    });
    return exitPromise;
  };

  /**
   * 按失败层重试。
   *
   * <p>三层共用一个入口：服务层重启服务，编辑器层重建实例，页面层重新预填一次
   * （内层页面由用户自己的 dev server 决定，宿主不替它重启）。</p>
   */
  const retry = async (): Promise<void> => {
    if (!lastAddress || !lastContext) {
      return;
    }
    await enterEdit(lastAddress, lastContext);
  };

  /**
   * 切换通道。
   *
   * @param next 目标通道。
   * @param context 切到 `edit` 时的会话上下文（省略则用上一次的）。
   */
  const switchChannel = async (next: GlideChannel, context?: GlideSessionContext): Promise<void> => {
    if (next === 'browse') {
      await exitEdit();
      return;
    }
    const address = lastAddress || (options.addressProvider ? options.addressProvider() : '');
    const resolvedContext = context ?? lastContext;
    if (!resolvedContext) {
      options.onAddressRejected?.(t('glideEditor.rejectNoSession'));
      return;
    }
    await enterEdit(address, resolvedContext);
  };

  const editing: ComputedRef<boolean> = computed(() => channel.value === 'edit');

  /** 阶段文案（三层各自一句，互不复用）。 */
  const phaseText: ComputedRef<string> = computed(() => {
    if (failureLayer.value !== '') {
      return t('glideEditor.phaseFailed');
    }
    return t(PHASE_KEYS[phase.value]);
  });

  /**
   * 失败标题：按归属层取不同 key。
   *
   * <p>⚠️ 三层必须是三句不同的话。把它们合并成一句「加载失败」就等于让用户去猜
   * 是 Glide 挂了还是他的 dev server 挂了（计划书 §3.3）。</p>
   */
  const failureTitle: ComputedRef<string> = computed(() => {
    if (failureLayer.value === 'service') {
      return t('glideEditor.failureServiceTitle');
    }
    if (failureLayer.value === 'editor') {
      return t('glideEditor.failureEditorTitle');
    }
    if (failureLayer.value === 'page') {
      return t('glideEditor.failurePageTitle');
    }
    return '';
  });

  /** 失败说明 + 下一步动作（同样按层分派）。 */
  const failureHint: ComputedRef<string> = computed(() => {
    const detail = failureDetail.value ? `（${failureDetail.value}）` : '';
    if (failureLayer.value === 'service') {
      return serviceError.value || t('glideEditor.serviceFailureGeneric');
    }
    if (failureLayer.value === 'editor') {
      // 编辑器层：明说是编辑器被拒/无响应，并把浏览通道作为兜底路径指出来。
      return detail
        ? t('glideEditor.failureEditorHintWithDetail', {detail})
        : t('glideEditor.failureEditorHint');
    }
    if (failureLayer.value === 'page') {
      return t('glideEditor.failurePageHint', {port: targetPort.value, detail});
    }
    return '';
  });

  /** 是否允许重试：只有真的失败过才给按钮（超时用「重新加载」语义更清楚）。 */
  const canRetry: ComputedRef<boolean> = computed(
    () => phase.value === 'failed' && failureLayer.value !== '',
  );

  return {
    channel,
    phase,
    serviceState,
    failureLayer,
    editorUrl,
    editorOrigin,
    targetPort,
    editorPort,
    version,
    logTail: logTail as Ref<readonly string[]>,
    serviceError,
    failureCode,
    failureDetail,
    generation,
    prefillApplied,
    prefillHint,
    writeUnconfirmedText,
    savedNotice,
    editing: editing as unknown as Ref<boolean>,
    phaseText: phaseText as unknown as Ref<string>,
    failureTitle: failureTitle as unknown as Ref<string>,
    failureHint: failureHint as unknown as Ref<string>,
    canRetry: canRetry as unknown as Ref<boolean>,
    enterEdit,
    exitEdit,
    retry,
    applyEvent,
    applyServiceSnapshot,
    applyWriteReceipt,
    switchChannel,
  };
}
