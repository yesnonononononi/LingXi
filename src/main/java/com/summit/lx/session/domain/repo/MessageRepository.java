package com.summit.lx.session.domain.repo;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.lx.session.domain.model.SessionMessage;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** session_message 表仓储。 */
public interface MessageRepository extends RepositoryTemplate<SessionMessage, Long> {
    Optional<SessionMessage> findByResumeRequestId(Long sessionId, String requestId);

    /** 只查本轮的补充要求，按消息主键递增供执行游标消费。 */
    List<SessionMessage> findResumeSupplements(Long sessionId, Long turnId);

    /**
     * 按响应身份取已落库的 AI 行，用于「同一轮重复落库」的幂等拦截。
     *
     * <p>走 {@code (session_id, response_id)} 唯一索引，而非在内存里全量扫描比对
     * —— 幂等检查在每一轮模型输出时都会执行，扫描会随会话长度线性变慢。</p>
     *
     * @param responseId 框架下发的响应身份；{@code null} 表示身份未知，恒返回空
     */
    Optional<SessionMessage> findByResponseId(Long sessionId, String responseId);

    /** 会话全部消息，按雪花主键升序（旧 → 新）。 */
    List<SessionMessage> findBySessionId(Long sessionId);

    /**
     * 游标分页：按雪花主键 {@code id} 倒序取最多 limit 条，返回顺序为"新 → 旧"。
     *
     * @param cursorId 游标消息主键，取 {@code id < cursorId} 的更早消息；为空表示从最新一条开始
     */
    List<SessionMessage> findLatest(Long sessionId, Long cursorId, int limit);

    /**
     * 按轮次集合取消息，按雪花主键升序（旧 → 新）。
     *
     * <p><b>为什么按轮次而非按主键区间取</b>：分页单位从「消息行」改为「完整轮次」后，
     * 一页的内容由「一组 turnId」确定，而不是「一段主键区间」。这样同一轮次的
     * USER / AI / TOOL 行必然整组落在同一页，前端不必再处理「同一轮横跨两页」。</p>
     *
     * <p>只取 {@code turn_id IN (...)} 的行：归属未知的旧行（{@code turn_id} 为 null）
     * 不在此列，它们由 {@link #findOrphanPage(Long, int)} 单独兜底。</p>
     *
     * @param turnIds 本页轮次 ID 集合；空集合返回空列表
     */
    List<SessionMessage> findByTurnIds(Long sessionId, Collection<Long> turnIds);

    /**
     * 只取该轮的用户行（窄查询），按主键升序。
     *
     * <p><b>为什么不用 {@link #findByTurnIds}</b>：单块推送只需要「提问 / 图片 / 补录 / 用户消息 id」，
     * 它们全部挂在 USER 行上；按轮次取全类型会把 AI 行的长 {@code content} CLOB 一并读回，
     * H2 侧就是一次临时 LOB 落盘写放大。</p>
     *
     * @param sessionId 会话归属
     * @param turnId    目标轮次；{@code null} 表示归属未知，返回空
     */
    List<SessionMessage> findUserMessages(Long sessionId, Long turnId);

    /**
     * 取「归属未知」的历史消息（{@code turn_id IS NULL}），升序返回。
     *
     * <p>本次改造之前的旧数据没有轮次归属，无法进入按轮次分页的口径；把它们整批放在
     * 历史最前面一次性返回，避免「按轮次翻页时旧消息凭空消失」。这些行按定义必然早于
     * 任何一轮，因此不与轮次分页的边界冲突。</p>
     *
     * @param limit 上限，防止历史脏数据把一页撑爆
     */
    List<SessionMessage> findOrphanPage(Long sessionId, int limit);

    /**
     * 落库并随通知带上根身份。
     *
     * @param rootSessionId v3 投递目标（根会话）；子会话消息必须传根，否则投错连接桶
     */
    void save(SessionMessage message, Long rootSessionId);

    /**
     * 追加用户可见的 transcript 消息，不改写更早历史。
     *
     * <p><b>一次往返</b>：主键由 {@code TranscriptRecordAssembler} 预生成，批量插入不需要驱动回填；
     * 逐行 {@code save} 会让「一轮 30 个工具」变成 31 条 INSERT。</p>
     *
     * @param sessionId     实体归属会话（子会话即子会话自身）
     * @param rootSessionId v3 投递目标（根会话）；子会话消息必须传根，否则投错连接桶
     */
    void appendAll(Long sessionId, Long rootSessionId, List<SessionMessage> messages);

    /**
     * 锁定会话行，用于把「同一轮的重复落库判定」串行化（{@code SELECT ... FOR UPDATE}）。
     *
     * <p>为什么锁会话行而不是轮次行：轮次仅在正常路径存在（异常构造的执行没有 chat_turn 行），
     * 而落库必须对每个会话无条件可用。锁对象只要**同一会话的并发落库共用同一个**即可完成串行化，
     * 会话行满足这一点且必然存在。</p>
     *
     * <p>必须与 {@link #findByResponseId} 在同一事务内调用：先锁再查，后到的并发方会阻塞在锁上，
     * 待先到方提交后才读到它写入的 AI 行 —— 否则「先查再插」的检查会被并发方穿透
     * （check-then-act 竞态），双方都通过检查再一起去撞 {@code uk_session_response_id}。</p>
     *
     * <p>只服务于落库幂等这一条路径，不在读路径引入间隙锁与额外死锁面。</p>
     */
    void lockSessionForAppend(Long sessionId);

    /**
     * 删除目标轮次及其之后的全部消息，返回删除行数。
     *
     * <p>transcript 唯一的删除入口，只服务「重发」的会话回滚；常规链路一律只追加。
     * 按 {@code turn_id} 切而不是按消息主键切：重发的目标本来就是「哪一轮」，
     * 轮次与消息因此用同一个切点，两个语义不必各找各的锚点。归属未知的旧行
     * （{@code turn_id} 为 null）不受影响，它们必然早于任何一轮。</p>
     */
    int deleteFromTurn(Long sessionId, Long fromTurnId);

    /** 会话的消息条数。 */
    long countBySessionId(Long sessionId);

    /** 会话内用户消息总条数（走 (session_id, type, id) 覆盖索引）。 */
    long countUserMessagesBySessionId(Long sessionId);

    /**
     * 按雪花主键游标倒序分页拉取会话内全部用户消息（新 → 旧），仅选展示历史列表所需列。
     *
     * @param sessionId 目标会话（根会话、侧栏会话、子会话均适用）
     * @param cursorId  上一页最老一条用户消息的主键；为 {@code null} 时从最新一条开始
     * @param limit     本次最多拉取条数
     */
    List<SessionMessage> findLatestUserMessages(Long sessionId, Long cursorId, int limit);

    void deleteBySessionId(Long sessionId);

    void batchDelBySessionIds(List<Long> ids);
}
