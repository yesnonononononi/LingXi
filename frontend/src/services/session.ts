import http from './interceptor';
import type {Result} from './types';
import type {
  SessionBootstrapVO,
  SessionMessagePageVO,
  SessionSearchHitVO,
  SessionTreeVO,
  SessionUserMessagePageVO,
  SessionVO,
  SideChatVO
} from '../types/chat';
import {toServerId} from '../utils/ids';

/** 执行绑定的整笔覆盖入参（两字段各一维，null = 清空该维）。 */
export interface ExecutionBindingRequest {
  teamId?: number | string | null;
  executorAgentId?: number | string | null;
}

/** 标识空值归一：空串/null 一律 null（「清空该维」的下发形态）。 */
function toIdOrNull(value: number | string | null | undefined): string | null {
  const id = toServerId(value);
  return id === null || id === undefined || id === '' ? null : String(id);
}

/**
 * 整树删除的超时预算：一次请求要删掉根会话及其全部子会话，耗时与子会话/消息量成正比，
 * 不同于「点一下就该有反应」的交互请求，因此不吃默认的 {@link DEFAULT_REQUEST_TIMEOUT_MS}。
 *
 * <p>取值依据：删除按「一个会话一个短事务」逐个走（后端刻意不打包成大事务），单会话是毫秒级，
 * 60s 覆盖万级节点的量级，同时仍留一个上限——后端若真卡死，用户不至于无限等待。</p>
 */
const TREE_DELETE_TIMEOUT_MS = 60_000;

/**
 * 整库清空的超时预算：后端要按表逐个 TRUNCATE 14 张会话衍生表，再递归清空 4 个数据目录
 * （checkpoints / file-records / contexts / images），目录内容多时耗时是分钟级的。
 *
 * <p>与 {@link TREE_DELETE_TIMEOUT_MS} 分开取值，原因就是这里的量级明显更大：
 * 卡片目录里可能累计了成千上万个文件。超时只应该发生在「真的出问题」时，而不应该
 * 发生在「数据多」这种正常情况上。</p>
 */
const CLEAR_ALL_TIMEOUT_MS = 180_000;

/**
 * 批量删除会话的超时预算：一次请求里每条会话都走「整树解析 + 执行闸门 + 叶序短事务删」，
 * 成本随**勾选条数与各自的子会话/消息量**线性增长，与单条整树删除是同一个量级叠加。
 *
 * <p>按 {@link TREE_DELETE_TIMEOUT_MS} 的量级外推：单棵树 60s 覆盖万级节点，
 * 批量给 180s（与整库清空同档）能覆盖「几十条会话各自带子会话」这种正常规模，
 * 同时保留上限 —— 后端真卡死时用户不至于无限等待。</p>
 */
const BATCH_DELETE_TIMEOUT_MS = 180_000;

/** 批量删除会话的应答体（与后端 `SessionBatchDeleteVO` 对齐）。 */
export interface SessionBatchDeleteVO {
  /** 成功删除的根会话条数（每棵树的子会话随根一起走，不单独计数）。 */
  deleted: number;
  /** 删除失败的根会话 id（业务拒绝：仍在执行中）。 */
  failedIds: string[];
}

export interface SessionCreateRequest {
  name: string;
  cwd?: string | null;
  projectDir?: string | null;
}

/** 3. 会话 API (对应后端 SessionController) */
export class SessionAPI {
  static async applicationStates(): Promise<Result<SessionVO[]>> {
    return http.get<any, Result<SessionVO[]>>('/application/sessions');
  }

  static async read(id: string, expectedVersion?: string): Promise<Result<SessionVO>> {
    const query = expectedVersion === undefined ? '' : `?expectedVersion=${expectedVersion}`;
    return http.post<any, Result<SessionVO>>(`/session/${encodeURIComponent(id)}/read${query}`);
  }

  static async list(page = 1, pageSize = 50, cwd?: string): Promise<Result<any>> {
    const cwdParam = cwd ? `&cwd=${encodeURIComponent(cwd)}` : '';
    return http.get<any, Result<any>>(`/session/list?page=${page}&pageSize=${pageSize}${cwdParam}`);
  }

  /**
   * 侧栏会话搜索（标题 > 纯用户消息并集），支持 AbortSignal 取消在途旧请求。
   */
  static async search(
    query: string,
    limit = 50,
    signal?: AbortSignal,
  ): Promise<Result<SessionSearchHitVO[]>> {
    const params = new URLSearchParams();
    params.set('q', query);
    params.set('limit', String(limit));
    return http.get<any, Result<SessionSearchHitVO[]>>(`/session/search?${params.toString()}`, {
      signal,
    });
  }

  /**
   * 按雪花游标分页获取单个会话内的完整用户消息历史（最新在前）。
   */
  static async userMessages(
    id: number | string,
    cursor?: string | null,
    size = 30,
    signal?: AbortSignal,
  ): Promise<Result<SessionUserMessagePageVO>> {
    const params = new URLSearchParams();
    if (size) params.set('size', String(size));
    if (cursor && cursor.trim()) params.set('cursor', cursor.trim());
    const query = params.toString() ? `?${params.toString()}` : '';
    return http.get<any, Result<SessionUserMessagePageVO>>(
      `/session/${encodeURIComponent(String(id))}/user-messages${query}`,
      { signal },
    );
  }

  /**
   * 创建新会话（后端 ensureDraft：按 draft_key 幂等，同一工作目录只回同一条草稿）。
   * 对应后端 @PostMapping("/session/create")
   *
   * <p>返回体已从 `Long` 改为 `SessionVO`：前端必须直接吃后端给的权威会话实体
   * （id / cwd / runStatus 一次齐），不得再拿 id 自己在本地拼实体。</p>
   */
  static async create(data: SessionCreateRequest): Promise<Result<SessionVO>> {
    return http.post<any, Result<SessionVO>>('/session/create', {
      name: data.name,
      cwd: data.cwd ?? null,
      projectDir: data.projectDir ?? null,
    });
  }

  /**
   * 整笔覆盖会话的执行绑定（协作团队 / 单 Agent 执行体）。
   *
   * <p>对应后端 {@code PUT /session/{id}/execution-binding}。两个字段同生同灭：
   * 空值即清空该维，所以两个键一律要发（缺键与发 null 在语义上不对等）。
   * 本轮执行未结束时后端拒绝（非成功码），调用方按 {@code classifyResult} 判。</p>
   *
   * <p>雪花 id 按字符串下发：过 JSON 数字会被抹掉精度。</p>
   */
  static async updateExecutionBinding(
    id: number | string,
    binding: ExecutionBindingRequest,
  ): Promise<Result<SessionVO>> {
    return http.put<any, Result<SessionVO>>(`/session/${encodeURIComponent(String(id))}/execution-binding`, {
      teamId: toIdOrNull(binding.teamId),
      executorAgentId: toIdOrNull(binding.executorAgentId),
    });
  }

  /**
   * 按雪花主键游标分页拉取会话消息；cursor 为空表示拉取最新的一页，
   * 传入游标则拉取比它更早的一页
   * 对应后端 @GetMapping("/{id}/messages")
   */
  static async messages(
    id: number | string,
    cursor?: string | null,
    size = 50
  ): Promise<Result<SessionMessagePageVO>> {
    const params = new URLSearchParams();
    if (size) params.append('size', String(size));
    if (cursor && cursor.trim()) params.append('cursor', cursor.trim());
    const query = params.toString() ? `?${params.toString()}` : '';
    return http.get<any, Result<SessionMessagePageVO>>(`/session/${id}/messages${query}`);
  }

  /**
   * 置顶 / 取消置顶（同一端点，pinned=false 即取消，天然幂等）。
   * 对应后端 @PostMapping("/{id}/pin")；子会话会被后端拒绝，侧栏也不给它入口。
   */
  static async setPinned(id: number | string, pinned: boolean): Promise<Result<SessionVO>> {
    return http.post<any, Result<SessionVO>>(
      `/session/${encodeURIComponent(String(id))}/pin?pinned=${pinned}`
    );
  }

  static async update(id: number | string, name: string): Promise<Result<void>> {
    return http.post<any, Result<void>>('/session/update', { id, name });
  }

  /**
   * 会话分叉：把某一轮及之前的历史复制成一个新的独立根会话。
   *
   * <p>对应后端 {@code POST /sessions/{id}/fork}，将返回的统一快照映射为前端 {@code SessionVO}。</p>
   */
  static async branch(sessionId: number | string, turnId: number | string): Promise<Result<SessionVO>> {
    const res = await http.post<any, Result<{
      sessionId: string;
      cwd?: string | null;
      title?: string | null;
      status?: string;
      createdAt?: string;
    }>>(`/sessions/${encodeURIComponent(String(sessionId))}/fork`, {
      fromTurnId: String(turnId),
    });
    if (!res.data) {
      return res as unknown as Result<SessionVO>;
    }
    const snap = res.data;
    return {
      ...res,
      data: {
        id: snap.sessionId,
        name: snap.title ?? '',
        cwd: snap.cwd ?? null,
        workDir: snap.cwd ?? undefined,
        runStatus: snap.status as SessionVO['runStatus'],
        createTime: snap.createdAt,
        // 快照（SessionSnapshot）不回报版本号、已读、置顶与渲染态：分叉刚建出的会话尚无执行，
        // 渲染态为空；它是用户主动建出并立即切过去的那一条，视为已读、未置顶，版本号取初值。
        renderStatus: null,
        isRead: true,
        isPinned: false,
        version: '0',
      },
    };
  }

  /**
   * 删除会话树（对应后端 {@code DELETE /sessions/{id}}）。
   *
   * <p>超时必须单独给预算，见 {@link TREE_DELETE_TIMEOUT_MS}：默认 10s 会把正常的大树删除
   * 变成「失败」，而服务端可能已经删完了。</p>
   */
  static async del(id: number | string): Promise<Result<void>> {
    return http.delete<any, Result<void>>(`/sessions/${encodeURIComponent(String(id))}`, { timeout: TREE_DELETE_TIMEOUT_MS });
  }

  /**
   * 批量删除会话树（侧栏「批量操作」的落点）。
   *
   * <p>批量里单条失败（仍在执行）不算整批失败：后端回 {@code failedIds}，前端据此保留那几行。
   * 超时必须单独给预算，见 {@link BATCH_DELETE_TIMEOUT_MS}。</p>
   *
   * <p>id 按字符串下发：雪花 id 超出 JS 安全整数范围，走 JSON 数字会被抹掉精度。</p>
   */
  static async batchDelete(ids: readonly string[]): Promise<Result<SessionBatchDeleteVO>> {
    return http.post<any, Result<SessionBatchDeleteVO>>(
      '/session/batch-del',
      { ids },
      { timeout: BATCH_DELETE_TIMEOUT_MS }
    );
  }

  /**
   * 清空全部会话及其附属执行、检查点与文件编辑记录
   * 对应后端 @PostMapping("/session/clear")
   *
   * <p>超时必须单独给预算，见 {@link CLEAR_ALL_TIMEOUT_MS}。</p>
   */
  static async clear(): Promise<Result<number>> {
    return http.post<any, Result<number>>('/session/clear', null, { timeout: CLEAR_ALL_TIMEOUT_MS });
  }

  /**
   * 按 ID 查询单个会话元数据
   * 对应后端 @GetMapping("/{id}")
   */
  static async findById(id: number | string): Promise<Result<SessionVO>> {
    return http.get<any, Result<SessionVO>>(`/session/${id}`);
  }

  /**
   * 会话树：一次返回根会话 + 其下全部子会话（平铺列表）
   * 传根会话 id 或子会话 id 都可以，后端自动解析出真正的根会话
   * 对应后端 @GetMapping("/{id}/tree")
   */
  static async tree(id: number | string): Promise<Result<SessionTreeVO>> {
    return http.get<any, Result<SessionTreeVO>>(`/session/${id}/tree`);
  }

  /**
   * v3 显式同步入口：一次读回根会话树摘要、历史首屏、未决卡片、进行中轮次与活跃/挂起执行。
   *
   * <p>对应后端 {@code GET /session/{rootSessionId}/bootstrap}（design §8.2）。这是 v3 前端
   * 在收到 {@code STREAM_READY} 后发起的**唯一一次**持久化状态读取：实时帧只负责增量，
   * 断线期间的状态由它兜底，不靠超时轮询库（§1 禁止的读路径）。</p>
   *
   * @param rootSessionId 根会话 ID（传子会话 ID 后端也会解析到根）
   */
  static async bootstrap(rootSessionId: number | string): Promise<Result<SessionBootstrapVO>> {
    return http.get<any, Result<SessionBootstrapVO>>(
      `/session/${encodeURIComponent(String(rootSessionId))}/bootstrap`
    );
  }

  /**
   * 以来源会话（根或子）的已提交上下文为基架，开一个侧栏聊天会话。
   *
   * <p>对应后端 {@code POST /session/side}。侧栏会话是正式会话行（{@code source=SIDE}、
   * {@code root_session_id=0}），后续轮次 / 历史 / 导出全部走既有会话接口。</p>
   *
   * @param sourceSessionId 来源会话 id（传子会话 id 即以该子会话的上下文为基架）
   */
  static async createSideChat(sourceSessionId: number | string): Promise<Result<SideChatVO>> {
    return http.post<any, Result<SideChatVO>>(
      `/session/side?sourceSessionId=${encodeURIComponent(String(sourceSessionId))}`
    );
  }

  /**
   * 列出某会话名下挂着的侧栏会话（最新在前）。
   *
   * <p>对应后端 {@code GET /session/side}。侧栏不进主列表，这是它唯一的找回入口。</p>
   */
  static async listSideChats(sourceSessionId: number | string): Promise<Result<SessionVO[]>> {
    return http.get<any, Result<SessionVO[]>>(
      `/session/side?sourceSessionId=${encodeURIComponent(String(sourceSessionId))}`
    );
  }
}
