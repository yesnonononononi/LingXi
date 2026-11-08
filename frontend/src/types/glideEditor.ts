/**
 * 项目页面「编辑通道」的类型契约（阶段二）。
 *
 * <p>与阶段一的 {@code projectPagePreview} 类型分开文件、分开命名，原因是这两条通道的
 * 失败归属完全不同：浏览态只关心「目标页面有没有起来」，编辑态还多出一层「Glide 编辑器
 * 有没有被拒绝嵌入」和一层「Glide 服务进程本身有没有起来」。三层共用一套类型就会逼着调用方
 * 猜「这个 errorCode 是哪一层的」，界面就会把编辑器加载失败说成你的 dev server 挂了。</p>
 */
import type {InjectionKey, Ref} from 'vue';

/**
 * 通道：浏览（阶段一原样）与编辑（Glide）。
 *
 * <p>默认 {@code browse}：这样阶段一的使用方式（注入后直接用浏览状态机）一字不改。</p>
 */
export type GlideChannel = 'browse' | 'edit';

/**
 * 编辑状态机的阶段。
 *
 * <p>只有 {@code editing} 才表示「编辑器 + 内层项目页面都就绪」。渲染层不允许把
 * {@code editorReady} 说成「可以改了」——那时内层页面可能还没起来。</p>
 */
export type GlideEditorPhase =
  | 'idle'
  | 'validating'
  | 'starting'
  | 'loadingEditor'
  | 'editorReady'
  | 'editing'
  | 'timeout'
  | 'failed'
  | 'stopping';

/** Glide 服务进程状态（主进程 {@code glide:state} 推送的口径）。 */
export type GlideServiceState = 'idle' | 'starting' | 'ready' | 'failed' | 'stopping';

/**
 * 帧层级：编辑器（Glide 自己的页面）与内层项目页面（用户 dev server）。
 *
 * <p>空串表示「还没归因」——只有主进程明确给出 layer 时才允许写具体层级的文案。</p>
 */
export type GlideFrameLayer = '' | 'editor' | 'page';

/**
 * 失败归属：服务 / 编辑器 / 页面。
 *
 * <p>⚠️ 三层的文案**互不复用**（计划书 §3.3）。这一条是验收第 1 条与第 5 条的落地方式：
 * 「Glide 没起来」和「你的 dev server 没起来」对用户是两个完全不同的动作。</p>
 */
export type GlideFailureLayer = '' | 'service' | 'editor' | 'page';

/** 主进程返回的错误码（与 `electron/glide-service.cjs` 的 `ERROR_CODES` 一一对应）。 */
export type GlideErrorCode =
  | 'BAD_REQUEST'
  | 'WORKSPACE_UNAVAILABLE'
  | 'PORT_EXHAUSTED'
  | 'RUNTIME_MISSING'
  | 'SPAWN_FAILED'
  | 'READY_TIMEOUT'
  | 'ALREADY_RUNNING_OTHER_WORKSPACE';

/** 渲染层提交的启动请求（**不允许**带路径：工作区由主进程从后端解析）。 */
export interface GlideStartRequest {
  /** 本地后端地址（用于主进程查询会话与工作区）。 */
  baseUrl: string;
  /** 会话标识（数字串）；工作区由它间接决定。 */
  sessionId: string;
  /** 用户要编辑的项目页面地址（必须是 http 回环地址）。 */
  targetUrl: string;
  /** 可选：指定编辑器端口（调试用）。 */
  requestedEditorPort?: number;
}

/** 启动成功后的结果。 */
export interface GlideStartResult {
  editorUrl: string;
  editorPort: number;
  targetPort: number;
  workspaceRoot: string;
  pid: number;
  version: string;
  /** 实际用的 Node 运行时来源：`electron`（首选）或 `system-node`。 */
  runtimeSource: string;
}

/** `glide:status` / `glide:state` 的单个实例快照。 */
export interface GlideStatusSnapshot {
  workspaceRoot: string;
  editorPort: number;
  editorUrl: string;
  targetPort: number;
  state: GlideServiceState;
  pid: number;
  version: string;
  runtimeSource: string;
  startedAt: number;
  lastError: string;
  logPath: string;
  logTail: string[];
}

/** 编辑通道 IPC 的统一返回形状（沿用阶段一 `ProjectPageIpcResult`）。 */
export type GlideIpcResult<T> =
  | {ok: true; data: T}
  | {ok: false; error: string; code?: GlideErrorCode};

/** 预填请求：只接受 `/__glide_proxy__/...` 相对路径（绝对 URL 会丢 hash）。 */
export interface GlidePrefillRequest {
  editorOrigin: string;
  proxyPath: string;
}

/** 预填结果（fail-soft：applied=false 时界面给手工粘贴提示，不抛错）。 */
export interface GlidePrefillResult {
  applied: boolean;
  reason?: string;
}

/** 停服结果。 */
export interface GlideStopResult {
  stopped: boolean;
  writesUnconfirmed: boolean;
}

/**
 * 宿主为什么不显示「已保存」（T06-E 结论，别再补一个只有测试在用的预留函数）。
 *
 * <p>上游的写入是在**编辑器页面内部**完成的，回执只进它自己的 toast；主进程能拿到的是
 * 「进程还在、`glide-components.json` 在动」这类间接信号，拿不到事务级
 * `{success, changedFiles}`。所以宿主侧没有任何可靠的「已保存」判据 —— 与其挂一个永远
 * 不会被调用的 `applyWriteReceipt`（自我指涉的假守卫），不如明确：</p>
 * <ul>
 *   <li>「已保存」由上游编辑器自己的 toast 表示，宿主不复述；</li>
 *   <li>宿主能负责的是**反向**提示：停服时在途事务未确认 → {@link GlideStopResult.writesUnconfirmed}，
 *       界面说「写入未确认」；</li>
 *   <li>真正的成功判据在验收脚本里：读磁盘差异（`verify-glide-phase2.mjs`，D6）。</li>
 * </ul>
 */

/** 编辑通道的会话上下文（由 ChatView 提供，切换会话/工作区后重取）。 */
export interface GlideSessionContext {
  baseUrl: string;
  sessionId: string;
}

/**
 * 编辑状态机的公开 API（由 {@code useProjectPagePreview} 组合并注入）。
 *
 * <p>全部状态都是只读 Ref：渲染层只渲染，不写状态。所有状态迁移只能经过本接口的方法。</p>
 */
export interface GlideEditorApi {
  /** 当前通道：`browse`（阶段一语义）或 `edit`。 */
  readonly channel: Ref<GlideChannel>;
  /** 编辑阶段。 */
  readonly phase: Ref<GlideEditorPhase>;
  /** Glide 服务状态（主进程口径）。 */
  readonly serviceState: Ref<GlideServiceState>;
  /** 失败归属层（空串表示没有失败）。 */
  readonly failureLayer: Ref<GlideFailureLayer>;
  /** 编辑器地址（空串表示没有活着的编辑器实例）。 */
  readonly editorUrl: Ref<string>;
  /** 编辑器 origin（用于主进程 frame 匹配与预填）。 */
  readonly editorOrigin: Ref<string>;
  /** 目标端口（用户 dev server）。 */
  readonly targetPort: Ref<number>;
  /** 编辑器端口（Glide 服务）。 */
  readonly editorPort: Ref<number>;
  /** 运行时版本（排障用）。 */
  readonly version: Ref<string>;
  /** 服务日志尾部（失败时展示，最多 20 行）。 */
  readonly logTail: Ref<readonly string[]>;
  /** 服务层失败文案（错误码 + 主进程消息）。 */
  readonly serviceError: Ref<string>;
  /** 帧层失败的错误码与描述（editor / page 层）。 */
  readonly failureCode: Ref<number>;
  readonly failureDetail: Ref<string>;
  /** 编辑器的加载尝试序号；编辑器 iframe 以它作 key。 */
  readonly generation: Ref<number>;
  /** 预填是否真的生效（false 时界面给手工粘贴提示）。 */
  readonly prefillApplied: Ref<boolean>;
  /** 预填失败时提示用户粘贴的路径（空串表示无需提示）。 */
  readonly prefillHint: Ref<string>;
  /** 停服时在途写入未确认的提示（空串表示没有）。 */
  readonly writeUnconfirmedText: Ref<string>;
  /** 是否处于编辑通道（模板里省一次字符串比较）。 */
  readonly editing: Ref<boolean>;
  /** 阶段文案（三层失败各自一句）。 */
  readonly phaseText: Ref<string>;
  /** 失败标题（按归属层分派，三层互不复用）。 */
  readonly failureTitle: Ref<string>;
  /** 失败说明与下一步动作。 */
  readonly failureHint: Ref<string>;
  /** 是否给「重试」按钮。 */
  readonly canRetry: Ref<boolean>;

  /**
   * 进入编辑通道。
   *
   * @param address 项目页面地址（必须是 http 回环地址且带端口）。
   * @param context 会话上下文（baseUrl + sessionId）。
   * @returns 完成后 resolve；失败时状态里反映归属层，不抛异常。
   */
  enterEdit: (address: string, context: GlideSessionContext) => Promise<void>;
  /**
   * 退出编辑通道：先等在途回执（≤ stopTimeoutMs），再销毁编辑器实例。
   *
   * @returns 完成后 resolve；停服未确认时状态里给出「未确认」提示。
   */
  exitEdit: () => Promise<void>;
  /** 按失败层重试（服务层重启、编辑器层重建、页面层重新预填）。 */
  retry: () => Promise<void>;
  /** 主进程诊断事件入口（含 generation 失效保护与 layer 归属）。 */
  applyEvent: (event: GlideDiagnosticEvent) => void;
  /** 主进程 `glide:state` 推送入口（按 workspaceRoot 匹配本实例）。 */
  applyServiceSnapshot: (snapshots: readonly GlideStatusSnapshot[]) => void;
  /** 切换通道；`edit` 需要先用 {@link GlideEditorApi.enterEdit} 或提供上下文。 */
  switchChannel: (next: GlideChannel, context?: GlideSessionContext) => Promise<void>;
}

/** 主进程诊断事件（阶段一类型 + 阶段二的 layer 字段）。 */
export interface GlideDiagnosticEvent {
  type: 'did-start-loading' | 'did-finish-load' | 'did-fail-load';
  generation: number;
  url?: string;
  errorCode?: number;
  errorDescription?: string;
  /** 主进程按 frame origin 归因出的层；缺省（老主进程）时按 `page` 处理。 */
  layer?: 'editor' | 'page';
}

/** 编辑通道状态的注入 key（由 ChatView provide，面板 inject；与阶段一 key 分开）。 */
export const GLIDE_EDITOR_KEY: InjectionKey<GlideEditorApi> = Symbol('glide-editor');
