package com.summit.dp.session.application.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.summit.dp.session.application.port.SessionBulkClearPort;
import com.summit.dp.session.application.port.SessionExecutionGuard;
import com.summit.dp.session.domain.exception.SessionNoFoundException;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionExecutionBinding;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.model.CursorResult;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** 在应用层聚合 session 与 session_message 两个仓储。 */
@Service
@Slf4j
public class SessionAggregateService {
    private static final int DEFAULT_MESSAGE_PAGE_SIZE = 50;
    private static final int MAX_MESSAGE_PAGE_SIZE = 200;

    private final SessionRepository sessionRepository;
    private final MessageRepository messageRepository;
    /** 历史分页的游标维度：分页单位是完整轮次，轮次仓储是取数与游标的真源。 */
    private final ChatTurnRepository chatTurnRepository;
    /** 执行闸门：还有线程在跑的会话一律拒绝删除 / 换绑。 */
    private final SessionExecutionGuard executionGuard;
    /** 一个会话一个短事务地删：树多大都不会构成一个大事务。 */
    private final SessionNodeDeletion nodeDeletion;
    private final ApplicationEventPublisher events;
    /** 整库清空端口：按表独立短事务批量截断并回收磁盘目录，避免 N+1 与长事务。 */
    private final SessionBulkClearPort bulkClear;

    @Autowired
    public SessionAggregateService(SessionRepository sessionRepository,
                                   MessageRepository messageRepository,
                                   ChatTurnRepository chatTurnRepository,
                                   SessionExecutionGuard executionGuard,
                                   SessionNodeDeletion nodeDeletion,
                                   ApplicationEventPublisher events,
                                   SessionBulkClearPort bulkClear) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.chatTurnRepository = chatTurnRepository;
        this.executionGuard = executionGuard;
        this.nodeDeletion = nodeDeletion;
        this.events = events;
        this.bulkClear = bulkClear;
    }

    /** 兼容既有单测构造器（未传入 bulkClear 时退化为逐节点清理）。 */
    public SessionAggregateService(SessionRepository sessionRepository,
                                   MessageRepository messageRepository,
                                   ChatTurnRepository chatTurnRepository,
                                   SessionExecutionGuard executionGuard,
                                   SessionNodeDeletion nodeDeletion,
                                   ApplicationEventPublisher events) {
        this(sessionRepository, messageRepository, chatTurnRepository, executionGuard, nodeDeletion, events, null);
    }


    @Transactional
    public Long save(Session session) {
        boolean exists = session.getId() != null && sessionRepository.findById(session.getId()).isPresent();
        Long id;
        if (exists) {
            sessionRepository.updateById(session);
            id = session.getId();
        } else {
            id = sessionRepository.saveAndReturnId(session);
        }
        return id;
    }

    /** 终结执行未采集用量时保留旧值，不能把缺失数据写成零。 */
    @Transactional
    public void saveContextUsage(Long sessionId, Long tokenCount, Integer maxTokens, Double ratio) {
        Session session = sessionRepository.findById(sessionId).orElseThrow(SessionNoFoundException::new);
        session.changeContextUsage(tokenCount, maxTokens, ratio);
        sessionRepository.updateById(session);
    }

    /**
     * 整笔覆盖会话的执行绑定（团队 / 单 Agent / 权限档位），{@code null} 表示清空该维。
     *
     * <p><b>唯一写入口</b>：三字段都进执行快照，所以闸门在改字段之前，且拦住的是<b>整轮执行</b>
     * （含挂起）：这一次执行的编排身份——团队 → 主理人 → 系统提示词与成员名单，以及权限档位
     * 决定的本轮工具集——已在快照里固化，恢复不重建提示词与工具集。中途改写会让主理人顶着旧队的
     * 人设、委派却按新队解析，连之前的队员都不认识。要改就等这一轮结束
     * （见 {@link SessionExecutionGuard#requireNoUnfinishedExecution}）。</p>
     *
     * <p><b>同值直接返回</b>：前端下拉重复选中同一个值，不该因为会话正在跑而报错。</p>
     *
     * <p>发送意图不走本方法：它不参与执行快照（本轮已按轮次固化），锁定语义与本方法相反，
     * 见 {@link #changeSubmitMode(Session, SubmitMode)}。</p>
     */
    @Transactional
    public void rebindExecutionBinding(Session session, SessionExecutionBinding binding) {
        SessionExecutionBinding target = binding == null ? SessionExecutionBinding.empty() : binding;
        boolean unchanged = Objects.equals(session.getTeamId(), target.teamId())
                && Objects.equals(session.getExecutorAgentId(), target.executorAgentId())
                && session.getPermissionMode() == target.permissionMode();
        if (unchanged) {
            return;
        }
        executionGuard.requireNoUnfinishedExecution(List.of(session.getId()),
                "本轮执行尚未结束（挂起待审批也算），请先结束这一轮再更改执行设置");
        session.changeExecutionBinding(target);
        sessionRepository.updateById(session);
    }

    /**
     * 切换会话的发送意图（下一轮默认模式）：<b>不锁</b>。
     *
     * <p>它只决定下一轮带什么意图，已发出的一轮按轮次快照固化，所以运行中切换不会把
     * 跑到一半的执行改成另一套口径；也因此它不跟执行绑定共用同一道闸门。</p>
     */
    @Transactional
    public void changeSubmitMode(Session session, SubmitMode submitMode) {
        SubmitMode target = submitMode == null ? SubmitMode.AUTO : submitMode;
        if (session.getSubmitMode() == target) {
            return;
        }
        session.changeSubmitMode(target);
        sessionRepository.updateById(session);
    }

    /**
     * 按主键取会话；查不到即视为不存在。
     *
     * <p>本地单实例（HC-1）没有归属维度：会话的可见性由「知道 id」这一事实承载，
     * 与消息、工作空间一致。</p>
     */
    public Session requireOwned(Long sessionId) {
        return sessionRepository.findById(sessionId)
                .orElseThrow(SessionNoFoundException::new);
    }

    /**
     * 历史代际的持有会话：普通会话取自身，子会话归所属根会话。
     *
     * <p>子会话的父级有不是会话行的情况，根 id 在会话表里查不到时退回子会话自身，
     * 否则这条历史读路径会按「会话不存在」报 403。</p>
     */
    public Session historyRevisionOwner(Session session) {
        if (!session.isSubSession()) {
            return session;
        }
        return sessionRepository.findById(session.getRootSessionId()).orElse(session);
    }

    public Optional<Session> findById(Long id) {
        return sessionRepository.findById(id).map(session -> withMessages(session,
                messageRepository.findBySessionId(id)));
    }

    /**
     * 按「根会话 + Agent」取已存在的子代理会话（不含消息，调用方按需再取）。
     *
     * <p>委派工具用它实现「优先复用、按需派生」：同一根会话下同一 Agent 只维护一个子会话，
     * 复用时把新任务作为新 USER 消息追加进去，让子 Agent 带着历史继续。</p>
     */
    public Optional<Session> findByRootAndAgent(Long rootSessionId, Long agentId) {
        return sessionRepository.findByRootAndAgent(rootSessionId, agentId);
    }

    /**
     * 删除整棵会话树，并把属于这些会话的一切都带走。
     *
     * <p><b>顺序不能动</b>（每一步都有原因）：</p>
     * <ol>
     *   <li>先解析树：后面每一步都要按这批 id 干活，删完再查就没有了；</li>
     *   <li>再问执行：仍有线程在跑的会话一律拒绝，否则线程收尾时会写出指向已删会话的孤儿行；</li>
     *   <li>逐个会话删（子会话先、根最后），每个会话一个独立短事务；</li>
     *   <li>最后发事件：待放行的排队请求见到会话已消失即作废。</li>
     * </ol>
     *
     * <p><b>为什么整棵树不打包成一个事务</b>：那样事务长度随会话规模线性增长 —— 持锁时间同样
     * 线性增长，删除期间库基本不可用。拆成「一个会话一个短事务」后，单次锁窗口只覆盖一个会话；
     * 中途失败也天然可重入，重跑会从库里仍存在的会话继续。</p>
     *
     * <p>文件（检查点目录、上下文正文、图片目录、编辑基线目录）一律由各自的模块在<b>提交之后</b>删：
     * 库是唯一权威，文件删不掉只是垃圾，由孤儿清扫带走。</p>
     */
    public boolean deleteById(Long id) {
        List<Long> ids = sessionRepository.resolveTreeIds(id);
        if (ids.isEmpty()) {
            // 幂等：目标早就不在了。绝不能报失败 —— 侧栏残留的幽灵行会因此永远删不掉。
            log.info("删除会话: 目标已不存在, 视为已完成, sessionId={}", id);
            return true;
        }
        // 先问执行再动手：仍在跑的会话一律拒绝，否则线程收尾会写出指向已删会话的孤儿行。
        executionGuard.requireNoRunningExecution(ids);
        deleteNodesLeafFirst(ids);
        events.publishEvent(new SessionTreeDeleted(ids));
        log.info("删除会话树: rootSessionId={}, sessionCount={}", id, ids.size());
        return true;
    }

    /**
     * 清空全部会话（含子会话）及其附属执行、检查点与文件编辑记录，保留重要配置与敏感信息表。
     *
     * <p>任一会话仍有执行在跑时整批拒绝，避免留下指向已删会话的孤儿行；
     * 库表由 {@link SessionBulkClearPort} 按表独立短事务批量截断，避免 N+1 与长事务。</p>
     */
    public int deleteAll() {
        executionGuard.requireNoAnyRunningExecution();
        List<Long> ids = sessionRepository.findAllIds();
        if (bulkClear != null) {
            bulkClear.clearAllSessionData();
        } else if (!ids.isEmpty()) {
            deleteNodesLeafFirst(ids);
        }
        if (!ids.isEmpty()) {
            events.publishEvent(new SessionTreeDeleted(ids));
        }
        log.info("清空全部会话: sessionCount={}", ids.size());
        return ids.size();
    }

    /**
     * 逆 id 序逐个删：子会话后建、id 更大，先走；根会话最后走。
     *
     * <p>根行留到最后的意义：根行一消失，会话列表里就看不到这棵树，剩下的子会话也不会在
     * 删除中途以「半棵树」的形态被人打开。</p>
     */
    private void deleteNodesLeafFirst(List<Long> ids) {
        List<Long> ordered = new ArrayList<>(ids);
        ordered.sort(Comparator.reverseOrder());
        for (Long sessionId : ordered) {
            nodeDeletion.deleteNode(sessionId);
        }
    }

    /**
     * 按**轮次**游标取一页历史：分页单位是「完整的一轮」而非「一行消息」。
     *
     * <p><b>为什么换单位</b>：按消息行切时，同一轮次可横跨两页 —— 前端必须逐页累计再聚合，
     * 否则同一轮会被建成两个气泡。按轮次切从根上消除这种跨页，前端的对账逻辑随之收敛为一套。</p>
     *
     * <p><b>游标是轮次主键</b>：雪花主键单调递增，{@code chat_turn.id} 天然表达先后。
     * 多取一条（limit+1）判断是否还有更早的一页，再丢掉多出来的那条，不把整会话读进内存。</p>
     *
     * <p><b>归属未知的旧行</b>（{@code turn_id IS NULL}）无法进入轮次分页，整批拼在历史最前面
     * 一次返回 —— 它们按定义早于任何一轮，不与游标边界冲突。</p>
     *
     * @param cursor 上一页最老一轮的 id，为空表示从最新一轮开始
     */
    public CursorResult<SessionMessage> messageSlice(Long sessionId, String cursor, Integer size) {
        int pageSize = Math.clamp(size == null || size < 1 ? DEFAULT_MESSAGE_PAGE_SIZE : size, 1,
                MAX_MESSAGE_PAGE_SIZE);

        Long cursorTurnId = parseCursor(cursor);

        // 先取轮次（一页 + 多取一条用于判断 hasMore），再按这批轮次整组取消息。
        List<ChatTurn> fetchedTurns = chatTurnRepository.findLatest(sessionId, cursorTurnId, pageSize + 1);

        boolean hasMore = fetchedTurns.size() > pageSize;

        List<ChatTurn> pageTurns = hasMore ? fetchedTurns.subList(0, pageSize) : fetchedTurns;

        // 首屏（无游标）才拼旧的无归属行：翻页时它们必然早已随第一页返回，重复拼会翻倍。
        List<SessionMessage> records = new ArrayList<>();
        if (cursorTurnId == null) {
            records.addAll(messageRepository.findOrphanPage(sessionId, MAX_MESSAGE_PAGE_SIZE));
        }
        if (!pageTurns.isEmpty()) {
            List<Long> turnIds = pageTurns.stream().map(ChatTurn::getId).toList();
            records.addAll(messageRepository.findByTurnIds(sessionId, turnIds));
            records.sort(Comparator.comparing(SessionMessage::getId, Comparator.nullsLast(Comparator.naturalOrder())));
        }

        if (records.isEmpty()) {
            return CursorResult.empty();
        }
        // 下一页游标 = 本页最老一轮的 id（pageTurns 已按 id 降序，末位即最老）。
        Long nextCursorTurnId = hasMore ? pageTurns.getLast().getId() : null;
        return new CursorResult<>(records, nextCursorTurnId == null ? null : String.valueOf(nextCursorTurnId), hasMore);
    }

    /** 会话是否存在，用于参数校验；不加载消息。 */
    public boolean exists(Long id) {
        return sessionRepository.findById(id).isPresent();
    }

    /**
     * 会话树：根会话 + 其下全部子会话，一次查询平铺返回（列表里含根会话自身）。
     * <p>只取会话元数据，不加载消息正文：前端用 {@code id == rootSessionId} 判根，
     * 子会话详情再按其 id 单独分页拉消息。
     *
     * @param sessionId 根会话 id 或任意子会话 id，会自动解析出真正的根会话
     */
    public SessionTree sessionTree(Long sessionId) {
        Session session = requireOwned(sessionId);
        Long rootSessionId = session.isSubSession() ? session.getRootSessionId() : session.getId();
        return new SessionTree(rootSessionId,
                sessionRepository.findSessionTree(rootSessionId));
    }

    /** 会话消息条数。 */
    public long countMessages(Long sessionId) {
        return messageRepository.countBySessionId(sessionId);
    }

    /** 批量统计会话消息条数，一次查询代替逐会话 count。 */
    public Map<Long, Long> countMessages(Collection<Long> sessionIds) {
        return messageRepository.countBySessionIds(sessionIds);
    }

    /**
     * 根会话分页。列表视图只需要会话元数据，不加载消息正文（消息按需走
     * {@link #messageSlice(Long, String, Integer)} 游标分页）。
     */
    public Page<Session> page(int current, int size) {
        IPage<Session> source = sessionRepository.queryRootPage(current, size);
        Page<Session> result = new Page<>(source.getCurrent(), source.getSize(), source.getTotal());
        result.setRecords(source.getRecords());
        return result;
    }

    private Session withMessages(Session session, List<SessionMessage> messages) {
        return session.toBuilder().messages(messages).build();
    }

    /** 会话树查询结果：根会话 id + 平铺的会话列表（其中 id == rootSessionId 的那条即根会话）。 */
    public record SessionTree(Long rootSessionId, List<Session> sessions) {
    }

    /** 游标 = 本页最老一轮的 {@code chat_turn.id}；下一页取 id 更小的（更早的）轮次。 */
    private static Long parseCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) return null;
        try {
            return Long.valueOf(cursor.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
