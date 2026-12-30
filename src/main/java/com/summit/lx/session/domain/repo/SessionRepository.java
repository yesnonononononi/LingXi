package com.summit.lx.session.domain.repo;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.shared.model.PageSlice;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** session 表仓储，只负责会话元数据。 */
public interface SessionRepository extends RepositoryTemplate<Session, Long> {
    Long saveAndReturnId(Session session);

    Optional<Session> lockById(Long sessionId);

    /** 已读状态由单语句条件更新裁决，避免旧读取覆盖新状态。 */
    boolean markReadIfUnread(Long sessionId, Long expectedVersion);

    void updateRead(Session session);

    /**
     * 只翻转置顶状态：版本自增 +1 供前端帧序比较。
     *
     * <p>与 {@code updateRead} 同理走单语句条件更新，不参与聚合 {@code updateById}：
     * 否则旁路写会拿旧快照把刚 pin 的行覆盖回去。</p>
     *
     * @param sessionId 会话 id
     * @param pinned    目标状态
     * @return 是否命中该行（会话不存在时为 false）
     */
    boolean updatePinned(Long sessionId, boolean pinned);

    /**
     * 批量读取这些会话的置顶状态（键 = 会话 id）。
     *
     * <p>子会话渲染时没有自己的置顶，必须继承所属根会话：整棵树一次 {@code IN} 查回根会话的
     * {@code is_pinned}，避免逐个子会话再查一次。</p>
     *
     * @param sessionIds 会话 id；空入参返回空表
     * @return 会话 id → 是否置顶（查不到的行不出现在结果里）
     */
    Map<Long, Boolean> findPinnedByIds(Collection<Long> sessionIds);

    /** 草稿键去重：同一工作空间只保留一个待发草稿。命中即返回既有会话 id（{@code id} 是权威标识）。 */
    Optional<Long> findIdByDraftKey(String draftKey);

    /**
     * 首条消息受理：把草稿会话转正 —— 改名并清掉草稿键，一条语句完成。
     *
     * <p><b>为什么单语句而不是 updateById</b>：整行回写会拿旧快照覆盖并发写进来的字段
     * （团队绑定、上下文用量都是旁路写的）。这里只碰 name / draft_key / version，
     * 且条件里已含「还是草稿」（{@code draft_key IS NOT NULL}）与「名字仍是自动生成的」
     * （{@code name_auto = TRUE}），所以重发、非首轮天然幂等跳过，不需要先读一次再判断。</p>
     *
     * <p>列表位置靠 {@code last_activity_time}，它由消息落库推进（首条消息的 appendUser 就在同一事务里），
     * 本语句不必碰时间列：{@code update_time} 的刷新只是行写入的常规语义。</p>
     *
     * <p><b>{@code name_auto} 谓词只是护栏，不是清标记的条件</b>：清标记必须无条件发生
     * （首条消息落库即转正），用户改过名或无正文的情况由 {@link #releaseDraftKey} 负责。
     * 把两件事绑在同一个 WHERE 里会让 draft_key 永久残留，同一工作空间的新会话永远复用旧会话。</p>
     *
     * @param sessionId 会话 id
     * @param name      新名字（由 {@code SessionNameRules} 生成，已截断）
     */
    void promoteDraft(Long sessionId, String name);

    /**
     * 只清草稿键，不动名字（用户改过名，或首条消息没有正文）。
     *
     * <p>与 {@link #promoteDraft} 分开的原因就是那两件事必须解耦：转正（清 draft_key）是
     * 「首条消息已落库」的必然结果，改名则要看名字是否仍归系统所有、有没有正文可用。
     * 绑成一个条件时，一旦不改名就永远不清标记，同一工作空间的草稿键被永久占住。</p>
     *
     * @param sessionId 会话 id
     */
    void releaseDraftKey(Long sessionId);

    /**
     * 草稿首条命令建出工作树后，把会话的物理工作目录改到新目录。
     *
     * <p>条件带「还是草稿」，所以并发转正后本语句命中 0 行 —— 调用方据此判定迁移已被别处抢先，
     * 抛错让整个受理事务回滚。{@code project_dir} 不动：它记的是逻辑归属的项目目录。</p>
     *
     * @param sessionId 会话 id
     * @param cwd       新的物理工作目录（已归一的工作树路径）
     * @return 是否命中该行（未命中即会话已不是草稿）
     */
    boolean relocateDraftCwd(Long sessionId, String cwd);

    /**
     * 系统自动改名：模型命名结果回填，只在「会话已转正且名字仍归系统所有」时生效。
     *
     * <p>两个谓词各挡一类真实的竞态：{@code draft_key IS NULL} 挡掉草稿期间的回填
     * （转正时 {@link #promoteDraft} 才是改名的权威入口），{@code name_auto = TRUE} 挡掉
     * 「用户在命名回来之前手动改了名」——名字一旦归用户所有，任何自动写入都必须落空。</p>
     *
     * <p>改名不是会话活动：本语句不碰 {@code last_activity_time}，会话在列表中的位置不变。</p>
     *
     * @param sessionId 会话 id
     * @param name      新名字（已由 {@code SessionNameRules} 清洗截断）
     * @return 是否命中该行（未命中即本次改名被忽略，不是失败）
     */
    boolean renameAuto(Long sessionId, String name);


    List<Session> findRootSessions();

    /** 应用状态快照必须包含子会话，供重连补齐未读状态。 */
    List<Session> findApplicationSessions();

    /**
     * 根会话分页：过滤掉子代理会话与定时任务会话，可选按规范化 cwd 过滤。
     *
     * <p>{@code IPage} 不进领域：分页结果用领域值对象 {@link PageSlice} 返回，
     * 持久层分页类留在实现内转换。</p>
     */
    PageSlice<Session> queryRootPage(int current, int size, String cwd);

    /**
     * 按会话名称检索主列表可见根会话（已按置顶、运行态与最近活跃度排序）。
     *
     * @param likePattern 已小写化并转义通配符的 LIKE 包含模式
     * @param limit       返回上限
     */
    List<Session> searchRootByName(String likePattern, int limit);

    /**
     * 按会话 ID 集合检索主列表可见根会话（与主列表排序口径一致）。
     */
    List<Session> findRootByIdsOrdered(Collection<Long> ids, int limit);

    /** 按定时任务 ID 查询该任务产生的根审计会话（按创建时间倒序）。 */
    List<Session> findByScheduledTaskId(Long scheduledTaskId);

    /**
     * 查询依附在某个会话名下的侧栏聊天会话（按 id 倒序）。
     *
     * <p>侧栏不进主列表，这是它唯一的找回入口。</p>
     */
    List<Session> findBySideSourceId(Long sourceSessionId);

    /** 会话树：根会话自身 + 其下全部子会话，平铺返回（按主键升序）。 */
    List<Session> findSessionTree(Long rootSessionId);

    /**
     * 按「根会话 + Agent」取已存在的子代理会话。
     *
     * <p>这是「主理人委派时优先复用而非无脑派生」的反查入口：命中则复用其上下文继续对话。
     * 取最新一条（id 倒序 = 最大 seq 那一行）：同根同 Agent 可有多路并行子会话，缺省接上的
     * 就是「上次聊到哪接到哪」。</p>
     *
     * @param rootSessionId 根会话 id
     * @param agentId       子 Agent id
     * @return 命中的子会话；不存在时为 {@link Optional#empty()}
     */
    Optional<Session> findByRootAndAgent(Long rootSessionId, Long agentId);

    /**
     * 同根同 Agent 的下一个子会话序号（{@code MAX(seq)+1}，无行时为 1）。
     *
     * <p>调用方必须已经在根会话控制锁内取号并建行，否则并发两路会拿到同一个号；
     * 唯一索引只是不变式兑底。</p>
     */
    int nextSeqByRootAndAgent(Long rootSessionId, Long agentId);

    /** 按主键删掉这批会话行。 */
    int deleteByIds(Collection<Long> ids);

    /**
     * 解析出 {@code id} 所属整棵会话树的会话 id（**只读，不删**）。
     *
     * <p>删除前必须先知道要删哪些会话：执行闸门、级联清理都按这批 id 走。
     * 根解析只有这一处，避免「查的是这棵树、删的是另一棵」。</p>
     *
     * <p>{@code id} 不存在时返回空列表而不是抛异常：唯一调用方是删除入口，删除必须幂等，
     * 「目标本来就不在」不等于失败。</p>
     *
     * @param id 根会话或子会话 id
     * @return 整棵树的会话 id（含根），按主键升序；目标不存在时为空列表
     */
    List<Long> resolveTreeIds(Long id);

    /** 查询全部会话 id（含子会话），用于整库清空。 */
    List<Long> findAllIds();
    /**
     * 查某个宿主目录下的全部<b>根会话</b>（按主键升序）：匹配物理目录 {@code cwd} 或逻辑归属项目目录
     * {@code project_dir}，路径先归一。
     *
     * <p>这是「会话属于哪个目录」的唯一口径：删工作空间与删工作树（扫描受影响会话 + 级联清理）都走它。</p>
     *
     * @param cwd 宿主机目录路径；为空或非法返回空列表
     * @return 该目录下的根会话，按主键升序
     */
    List<Session> findRootSessionsByCwd(String cwd);


    /**
     * 把存量会话的空 {@code executor_agent_id} 一次性回填为「迁移前的全局默认 Agent」。
     *
     * <p><b>只填空列、不覆盖已填行</b>（谓词写在 SQL 里）：迁移可能因写文件失败而下次启动重试，
     * 而此时用户已经改过的会话不能被重新倒回去。</p>
     *
     * <p>只搬这一个可空列：权限档位是全局设置（不再有会话列），发送意图没有历史值
     * （新行/旧行一律 {@code AUTO}，DDL 默认已覆盖）。</p>
     *
     * @param legacyAgentId 迁移前落在全局设置里的默认 Agent；{@code null} 表示无旧值，直接返回
     */
    void backfillExecutorAgent(Long legacyAgentId);

    /**
     * 统计一批 Agent 各被多少个会话用作执行体（删除 Agent 前的引用校验）。
     *
     * <p>一次分组查询取回整批映射：勾选 N 个智能体就是一条 SQL，不逐个查。
     * 没有会话引用的 Agent 不在返回值里，调用方按下标取 0。</p>
     *
     * @param executorAgentIds 执行体 Agent id；空入参返回空映射
     * @return Agent id → 引用了它的会话行数
     */
    Map<Long, Long> countByExecutorAgents(Collection<Long> executorAgentIds);

    /**
     * 从候选里挑出**仍然存在**的会话 id（一次 {@code IN} 查询）。
     *
     * <p>孤儿清扫拿它做存在性判定：逐个会话查一次会在历史几百个目录上变成 N 次往返。</p>
     *
     * @param ids 候选会话 id；空入参返回空列表
     * @return 库内仍存在的那些 id（顺序不保证）
     */
    List<Long> findExistingIds(Collection<Long> ids);
}
