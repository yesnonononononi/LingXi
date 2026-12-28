package com.summit.lx.session.application.service.impl;

import cn.hutool.core.util.IdUtil;
import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.execution.application.service.ExecutionQueryService;
import com.summit.lx.execution.domain.model.ExecutionStatus;
import com.summit.lx.session.application.command.SessionCommand;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionMessageQueryService;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.session.application.service.TurnViewService;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionExecutionBinding;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionNameRules;
import com.summit.lx.session.domain.model.SessionSource;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.CursorResult;
import com.summit.lx.shared.model.PageSlice;
import com.summit.lx.shared.vo.*;
import com.summit.lx.shared.vo.block.TurnViewVO;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallType;
import com.summit.lx.turn.application.convert.ChatTurnConverter;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.turn.application.vo.ChatTurnVO;
import com.summit.lx.turn.domain.model.ChatTurn;
import com.summit.lx.workspace.application.policy.WorkspaceDirResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 会话应用服务。
 *
 * <p><b>本地单实例（HC-1）</b>：没有账号归属，会话的可见性由「知道 id」承载，
 * 读路径一律按主键直查。工作空间绑定时机不变：仅在 {@link #initialize} 创建时确定。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SessionServiceImpl implements SessionService {
    private final SessionAggregateService sessionAggregateService;
    private final SessionRepository sessionRepository;
    private final SessionMessageQueryService messageQueryService;
    /**
     * 执行查询服务：读侧唯一入口，批量取会话的执行状态列表用于展示状态组合。
     * 会话不持有执行状态，展示状态一律经此服务查询时组合（见 2026-09 状态技术债设计）。
     */
    private final ExecutionQueryService executionQueryService;
    /** 团队校验入口：换绑前确认目标团队存在，避免把会话挂到一个查不到的团队上。 */
    private final TeamService teamService;
    private final AgentRepository agentRepository;
    /** 业务轮次读侧：历史接口按 executionId 批量反查轮次（一次 IN，不做 N+1）。 */
    private final ChatTurnService chatTurnService;
    private final ChatTurnConverter chatTurnConverter;
    /** 轮次 Block 视图装配：历史与实时共用同一口径（见 TurnViewService 类注释）。 */
    private final TurnViewService turnViewService;

    @Override
    public Result<List<SessionVO>> applicationStates() {
        List<Session> sessions = sessionRepository.findApplicationSessions();
        Map<Long, List<ExecutionStatus>> states = executionQueryService.latestStatesBySession(
                sessions.stream().map(Session::getId).toList());
        Map<Long, Boolean> pinned = resolvePinnedBySessionId(sessions);
        AgentMetadata agents = resolveAgentMetadata(sessions);

        return Result.success(sessions.stream()
                .map(session -> toVO(session, new SessionViewContext(
                        states.get(session.getId()),
                        agents.nameOf(session.getAgentId()), agents.nameOf(session.getExecutorAgentId()),
                        agents.externalPeerKeyOf(session),
                        pinned.getOrDefault(session.getId(), false))))
                .toList());
    }

    /**
     * 幂等预建草稿会话。
     *
     * <p><b>本方法不能加 {@code @Transactional}</b>：并发请求撞唯一键时要接住
     * {@link DuplicateKeyException} 再查一次，而约束冲突已经把事务标成 rollback-only ——
     * 外层事务一旦存在，接住异常也提交不了。{@code sessionAggregateService#save} 自己是事务边界，
     * 冲突只回滚它自己那一笔。</p>
     */
    @Override
    public Result<SessionVO> ensureDraft(String input, String cwd, SessionExecutionBinding binding) {
        String resolvedCwd = WorkspaceDirResolver.resolveOptionalExisting(cwd);
        SessionExecutionBinding initial = binding == null ? SessionExecutionBinding.empty() : binding;
        if (initial.teamId() != null) requireTeam(initial.teamId());
        Long executorAgentId = resolveExecutorAgentId(initial.executorAgentId());

        String draftKey = WorkspaceDirResolver.draftKeyForCwd(resolvedCwd);
        Optional<Long> existing = sessionRepository.findIdByDraftKey(draftKey);
        if (existing.isPresent()) {
            // 仅当调用方显式传入了执行绑定时同步空草稿（经唯一写入口）；普通未传绑定请求原样保留草稿已有选择。
            if (initial.teamId() != null || initial.executorAgentId() != null) {
                Session draft = sessionAggregateService.requireOwned(existing.get());
                sessionAggregateService.rebindExecutionBinding(draft,
                        new SessionExecutionBinding(initial.teamId(), executorAgentId));
            }
            return findById(existing.get());
        }

        Session session = Session.builder().id(IdUtil.getSnowflakeNextId())
                .name(SessionNameRules.toName(input))
                .nameAuto(true)
                .draftKey(draftKey)
                .cwd(resolvedCwd)
                .teamId(initial.teamId())
                .executorAgentId(executorAgentId)
                .build();
        Long sessionId;
        try {
            sessionId = sessionAggregateService.save(session);
        } catch (DuplicateKeyException concurrent) {
            sessionId = sessionRepository.findIdByDraftKey(draftKey).orElseThrow(() -> concurrent);
        }
        return findById(sessionId);
    }

    @Override
    public Result<Void> update(SessionCommand command) {
        if (command == null || command.id() == null) throw new ClientException("会话ID不能为空");
        // requireOwned 查不到会抛「会话不存在」。工作空间不在本方法可改范围内（见类注释）。
        Session session = sessionAggregateService.requireOwned(command.id());
        if (command.name() != null && !command.name().isBlank()) session.rename(command.name());
        sessionAggregateService.save(session);
        return Result.success();
    }

    /**
     * 整笔覆盖会话的执行绑定（团队 / 单 Agent）。
     *
     * <p>接口层只负责存在性校验；「执行中拒绝更改」的闸门与落库都在
     * {@link SessionAggregateService#rebindExecutionBinding} —— 与删除会话同一层、同一份判据。</p>
     *
     * <p>整笔覆盖两个维度：执行体给空就是「回到内置默认智能体」—— 会话永远有一个 Agent 在
     * 执行，不再写得出「没有执行体」这个状态。不存在「没传就不改」的隐含语义 —— 那会让界面上
     * 看到的与库里存的不一致。</p>
     */
    @Override
    public Result<SessionVO> updateExecutionBinding(Long sessionId, SessionExecutionBinding binding) {
        if (sessionId == null) throw new ClientException("会话ID不能为空");
        if (binding == null) throw new ClientException("执行绑定参数不能为空");
        Session session = sessionAggregateService.requireOwned(sessionId);
        if (binding.teamId() != null) requireTeam(binding.teamId());
        SessionExecutionBinding normalized = new SessionExecutionBinding(binding.teamId(),
                resolveExecutorAgentId(binding.executorAgentId()));
        boolean unchanged = Objects.equals(session.getTeamId(), normalized.teamId())
                && Objects.equals(session.getExecutorAgentId(), normalized.executorAgentId());
        if (!unchanged && session.getDraftKey() == null) {
            // 正式会话（首条消息已转正、或分叉/侧栏/定时任务会话）：外部 ACP 绑定独立远端上下文，禁止原地跨驱动换绑。
            boolean currentExternal = isExternalBinding(session.getTeamId(), session.getExecutorAgentId());
            boolean targetExternal = isExternalBinding(normalized.teamId(), normalized.executorAgentId());
            if (currentExternal || targetExternal) {
                throw new ClientException("外部 ACP 会话绑定独立上下文，请新建会话切换智能体");
            }
        }
        sessionAggregateService.rebindExecutionBinding(session, normalized);
        return findById(sessionId);
    }

    /** 判定一组执行绑定是否落到外部 ACP 智能体（团队取指挥者，单聊取 executorAgentId）。 */
    private boolean isExternalBinding(Long teamId, Long executorAgentId) {
        Long effectiveAgentId = executorAgentId;
        if (teamId != null) {
            TeamVO team = teamService.findById(teamId).getData();
            if (team != null && team.getCommanderAgentId() != null) {
                effectiveAgentId = team.getCommanderAgentId();
            }
        }
        if (effectiveAgentId == null) {
            return false;
        }
        return agentRepository.findById(effectiveAgentId).map(Agent::isExternal).orElse(false);
    }

    /**
     * 会话写侧的执行体：未指定即内置默认智能体，显式指定的必须存在。
     *
     * <p>三个写入口（新建草稿 / 换绑 / 定时任务会话）共用这一份判据，与读侧的
     * {@code RequestPreparer#resolveBinding} 同一个落点：未指定即默认智能体。</p>
     */
    private Long resolveExecutorAgentId(Long boundAgentId) {
        if (boundAgentId == null) {
            return agentRepository.requireDefault().getId();
        }
        requireAgent(boundAgentId);
        return boundAgentId;
    }

    /** 团队存在性校验：换绑到一个不存在的团队会让后续编排在指挥者回落处才报错，提前拦下更清晰。 */
    private void requireTeam(Long teamId) {
        TeamVO team = teamService.findById(teamId).getData();
        if (team == null) throw new ClientException("未找到指定的团队: " + teamId);
    }

    /** 执行体存在性校验：单 Agent 已被删除时不能把它写进会话，否则下一轮才会在解析处报错。 */
    private void requireAgent(Long agentId) {
        Agent agent = agentRepository.findById(agentId).orElse(null);
        if (agent == null) throw new ClientException("未找到指定的 Agent: " + agentId);
    }

    @Override
    public Result<Void> del(Long id) {
        sessionAggregateService.deleteById(id);
        return Result.success();
    }

    @Override
    public Result<SessionBatchDeleteVO> batchDel(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new ClientException("请选择要删除的会话");
        }
        int deleted = 0;
        List<String> failedIds = new ArrayList<>();
        for (String rawId : ids) {
            Long sessionId = parseSessionId(rawId);
            try {
                sessionAggregateService.deleteById(sessionId);
                deleted++;
            } catch (ClientException rejected) {
                // 只吞「业务拒绝」这一种：会话仍有线程在写（执行闸门），删它会让收尾线程
                // 写出指向已删会话的孤儿行。这一条记下来继续下一条 —— 整批回滚等于替用户
                // 把本来能删的会话也一起保住了。
                log.info("批量删除会话: 单条被拒绝, sessionId={}, reason={}", rawId, rejected.getMessage());
                failedIds.add(rawId);
            }
        }
        log.info("批量删除会话: 请求 {} 条, 成功 {}, 失败 {}", ids.size(), deleted, failedIds.size());
        return Result.success(SessionBatchDeleteVO.builder().deleted(deleted).failedIds(failedIds).build());
    }

    /** 解析前端下发的会话 id；非法值属于请求错误，明确拒绝而不是静默跳过。 */
    private static Long parseSessionId(String rawId) {
        try {
            return Long.valueOf(rawId);
        } catch (NumberFormatException e) {
            throw new ClientException("会话 id 格式不正确: " + rawId);
        }
    }

    @Override
    public Result<Integer> clearAll() {
        return Result.success(sessionAggregateService.deleteAll());
    }

    @Override
    public Result<SessionVO> createScheduledSession(long scheduledTaskId, String name, String cwd,
                                                    SessionExecutionBinding binding) {
        String resolvedCwd = WorkspaceDirResolver.resolveOptionalExisting(cwd);
        SessionExecutionBinding initial = binding == null ? SessionExecutionBinding.empty() : binding;
        Long executorAgentId = resolveExecutorAgentId(initial.executorAgentId());
        String resolvedName = (name == null || name.isBlank()) ? "定时任务" : name.trim();
        if (resolvedName.length() > Session.MAX_SESSION_NAME_LENGTH) {
            resolvedName = resolvedName.substring(0, Session.MAX_SESSION_NAME_LENGTH);
        }
        Session session = Session.builder()
                .id(IdUtil.getSnowflakeNextId())
                .name(resolvedName)
                .nameAuto(false)
                .draftKey(null)
                .isRead(false)
                .cwd(resolvedCwd)
                .executorAgentId(executorAgentId)
                .source(SessionSource.SCHEDULED)
                .scheduledTaskId(scheduledTaskId)
                .build();
        Long sessionId = sessionAggregateService.save(session);
        return findById(sessionId);
    }

    @Override
    public Result<List<SessionVO>> listByScheduledTask(Long scheduledTaskId) {
        if (scheduledTaskId == null) {
            return Result.success(List.of());
        }
        List<Session> sessions = sessionRepository.findByScheduledTaskId(scheduledTaskId);
        if (sessions.isEmpty()) {
            return Result.success(List.of());
        }
        return Result.success(toSessionVOs(sessions));
    }

    @Override
    public void deleteByScheduledTask(long scheduledTaskId) {
        for (Session session : sessionRepository.findByScheduledTaskId(scheduledTaskId)) {
            sessionAggregateService.deleteById(session.getId());
        }
    }

    @Override
    public Result<List<SessionVO>> listSideChats(Long sourceSessionId) {
        if (sourceSessionId == null) {
            return Result.success(List.of());
        }
        List<Session> sessions = sessionRepository.findBySideSourceId(sourceSessionId);
        if (sessions.isEmpty()) {
            return Result.success(List.of());
        }
        return Result.success(toSessionVOs(sessions));
    }

    @Override
    public Result<PageResult<SessionVO>> list(Integer page, Integer pageSize, String cwd) {
        int current = page == null || page < 1 ? 1 : page;
        int size = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 100);
        PageSlice<Session> source = sessionAggregateService.page(current, size, cwd);
        PageResult<SessionVO> result = new PageResult<>(
                source.current(),
                source.size(),
                source.total(),
                toSessionVOs(source.records())
        );
        return Result.success(result);
    }

    @Override
    public List<SessionVO> toViews(List<Session> sessions) {
        return toSessionVOs(sessions);
    }

    private List<SessionVO> toSessionVOs(List<Session> sessions) {
        if (sessions == null || sessions.isEmpty()) {
            return List.of();
        }
        // 一次 IN 批量取执行状态列表，逐会话组合展示状态（避免逐条查询）。
        Map<Long, List<ExecutionStatus>> statesBySession = executionQueryService.latestStatesBySession(
                sessions.stream().map(Session::getId).toList());
        AgentMetadata agents = resolveAgentMetadata(sessions);
        // 列表只建根会话，但沿用同一个解析入口：查询口径一旦分叉，「哪里该继承」就会各写一遍。
        Map<Long, Boolean> pinned = resolvePinnedBySessionId(sessions);
        return sessions.stream()
                .map(session -> toVO(session, new SessionViewContext(
                        statesBySession.get(session.getId()),
                        agents.nameOf(session.getAgentId()), agents.nameOf(session.getExecutorAgentId()),
                        agents.externalPeerKeyOf(session),
                        pinned.getOrDefault(session.getId(), false))))
                .toList();
    }

    @Override
    public Result<SessionVO> findById(Long id) {
        // 查不到即抛「会话不存在」（全局处理器转 403），不回 200 + null：
        // 那会让调用方把「不存在」读成「这个会话是空的」。
        Session session = sessionAggregateService.requireOwned(id);
        AgentMetadata agents = resolveAgentMetadata(List.of(session));
        Map<Long, Boolean> pinned = resolvePinnedBySessionId(List.of(session));
        return Result.success(toVO(session, new SessionViewContext(
                executionQueryService.latestStatesBySession(List.of(id)).get(id),
                agents.nameOf(session.getAgentId()), agents.nameOf(session.getExecutorAgentId()),
                agents.externalPeerKeyOf(session),
                pinned.getOrDefault(session.getId(), false))));
    }

    @Override
    public Result<SessionMessagePageVO> messages(Long sessionId, String cursor, Integer size) {
        throwIf(sessionId == null, "会话ID不能为空");

        // 先确认会话存在，再取一页消息。历史代际的持有者由聚合服务解析：普通会话取自身，
        // 子会话取所属根会话；取不到根（工作流节点子会话挂在运行实例上）时退回会话自身。
        Session ownedSession = sessionAggregateService.requireOwned(sessionId);
        Session revisionOwner = sessionAggregateService.historyRevisionOwner(ownedSession);
        Long revision = revisionOwner.getHistoryRevision();

        CursorResult<SessionMessage> slice = sessionAggregateService.messageSlice(sessionId, cursor, size);
        List<SessionMessage> pageMessages = slice.records();

        // 单页 tool_call 只查一次：这一批权威工具调用既用于挂载消息 VO，也用于按轮装配块。
        // 两处各查一次就是同一批 CLOB 读两遍 —— 这正是历史读路径上最大的写放大来源。
        Map<String, ToolCall> toolCalls = turnViewService.loadToolCalls(pageMessages);

        // 转换 + 按已装载的字典挂载工具调用（本方法内不再查库）。
        // 归属直接从消息行的 turn_id 读出，**不需要再做「执行 ID → 轮次」映射** ——
        // 这正是把归属落到消息行自己的收益。
        SessionMessageQueryService.SessionMessageQueryResult loaded = messageQueryService.query(pageMessages, toolCalls);

        // 一次 IN 批量装配本页涉及的轮次字典（含会话归属校验）。
        Map<Long, ChatTurn> ownedTurns = resolveOwnedTurns(sessionId,
                chatTurnService.findByIds(collectTurnIds(loaded.records())));

        // 本页统一的「查询时刻」：进行中的轮次用它算「截至此刻的已历时」。
        // 整页共用一个基准，避免同页不同行差几毫秒。
        Instant now = Instant.now();

        throwIf(!Objects.equals(revision,
                        sessionAggregateService.requireOwned(revisionOwner.getId()).getHistoryRevision()),
                "历史正在变更，请重新加载本页");

        return Result.success(SessionMessagePageVO.builder()
                .promptCards(promiseCards(loaded.records()))
                .toolCallCount(loaded.toolCallCount())
                .turns(buildTurnViews(ownedTurns, now))
                .turnViews(buildBlockViews(ownedSession, ownedTurns, pageMessages, toolCalls))
                .historyRevision(revision)
                .messageCursor(slice.nextCursor())
                .nextCursor(slice.nextCursor())
                .hasMore(slice.hasMore())
                .build());
    }

    /**
     * 装配本页轮次的 Block 视图。
     *
     * <p><b>复用当页数据</b>：{@code ownedTurns} 已做过归属校验与一次 IN 装载，
     * 当页的 {@code session_message} 也已经在 {@code slice} 里了 —— 直接交给
     * {@link TurnViewService#assembleTurnViews} 按 turnId 分组装配，不再逐轮回查消息与工具调用
     * （那会把一页变成 2N 次查询）。历史与实时仍是同一装配口径。</p>
     *
     * <p>{@code viewVersion} 用轮次自身的版本（{@code chat_turn.version} 快照）：
     * 历史是「已落定的批次」，前端拿到更小的批次号（乱序的旧帧）应丢弃。</p>
     *
     * @param toolCalls 本页已装载的工具调用字典，与消息 VO 挂载共用（同一批只读一次）
     */
    private Map<String, TurnViewVO> buildBlockViews(Session session, Map<Long, ChatTurn> ownedTurns,
                                                    List<SessionMessage> pageMessages,
                                                    Map<String, ToolCall> toolCalls) {
        return turnViewService.assembleTurnViews(session, ownedTurns.values(), pageMessages, toolCalls);
    }

    /**
     * 本页要下发的「人工在环」卡片：只取 {@link ToolCallType#PROMISE}。
     *
     * <p>前端唯一的消费方是 {@code attachPromptCards}，它只把 PROMISE 卡片挂到气泡上；
     * EXECUTE 一类的工具结果走 {@code turnViews} 的块视图，消息行本身不再下发。
     * 这里不过滤的话，一页就会把全页的工具入参出参再传一遍。</p>
     */
    private static List<ToolCallVO> promiseCards(List<SessionMessageVO> records) {
        List<ToolCallVO> cards = new ArrayList<>();
        for (SessionMessageVO record : records) {
            ToolCallVO card = record == null ? null : record.getToolCall();
            if (card != null && ToolCallType.PROMISE.name().equals(card.getType())) {
                cards.add(card);
            }
        }
        return cards;
    }

    /** 收集本页去重后的轮次 ID，用于一次 IN 批量装配轮次字典。 */
    private static Set<Long> collectTurnIds(List<SessionMessageVO> records) {
        Set<Long> ids = new LinkedHashSet<>();
        if (records == null) {
            return ids;
        }
        for (SessionMessageVO record : records) {
            if (record != null && record.getTurnId() != null) {
                ids.add(record.getTurnId());
            }
        }
        return ids;
    }

    /**
     * 归属校验：只保留属于本会话的轮次。
     *
     * <p>缺了这道闸，一个串错的轮次 ID 就能让 A 会话显示 B 会话的统计 ——
     * 统计口径错了比没有统计更糟。</p>
     *
     * <p>归属不符的轮次不下发，于是那条消息的 {@code turnId} 在字典里查不到，
     * 前端按「无轮次信息」降级展示，消息本身照常显示。</p>
     */
    private void throwIf(boolean condition, String err) { if (condition) throw new ClientException(err); }

    private Map<Long, ChatTurn> resolveOwnedTurns(Long sessionId, Map<Long, ChatTurn> turnsById) {
        if (turnsById.isEmpty()) {
            return Map.of();
        }
        Map<Long, ChatTurn> owned = new LinkedHashMap<>();
        for (Map.Entry<Long, ChatTurn> entry : turnsById.entrySet()) {
            ChatTurn turn = entry.getValue();
            if (!Objects.equals(turn.getSessionId(), sessionId)) {
                log.warn("轮次与会话归属不符，已丢弃: sessionId={}, turnId={}, actualSessionId={}",
                        sessionId, turn.getId(), turn.getSessionId());
                continue;
            }
            owned.put(entry.getKey(), turn);
        }
        return owned;
    }

    /** 只返回已校验归属的轮次，避免混入其他会话状态。 */
    private Map<String, ChatTurnVO> buildTurnViews(Map<Long, ChatTurn> ownedTurns, Instant now) {
        Map<String, ChatTurnVO> result = new LinkedHashMap<>();
        ownedTurns.values().forEach(turn ->
                result.put(String.valueOf(turn.getId()), chatTurnConverter.toVO(turn, now)));
        return result;
    }

    @Override
    public Result<SessionTreeVO> tree(Long sessionId) {
        if (sessionId == null) throw new ClientException("会话ID不能为空");
        SessionAggregateService.SessionTree tree = sessionAggregateService.sessionTree(sessionId);
        List<Session> sessions = tree.sessions();
        List<Long> ids = sessions.stream().map(Session::getId).toList();
        // 执行状态列表一次 IN 批量取，逐会话组合。
        Map<Long, List<ExecutionStatus>> statesBySession = executionQueryService.latestStatesBySession(ids);
        AgentMetadata agents = resolveAgentMetadata(sessions);
        // 树里的子会话没有自己的置顶，按所属根会话继承（见 resolvePinnedBySessionId）。
        Map<Long, Boolean> pinned = resolvePinnedBySessionId(sessions);
        return Result.success(SessionTreeVO.builder()
                .rootSessionId(tree.rootSessionId())
                .sessions(sessions.stream()
                        .map(session -> toVO(session, new SessionViewContext(
                                statesBySession.get(session.getId()),
                                agents.nameOf(session.getAgentId()),
                                agents.nameOf(session.getExecutorAgentId()),
                                agents.externalPeerKeyOf(session),
                                pinned.getOrDefault(session.getId(), false))))
                        .toList())
                .build());
    }

    private SessionVO toVO(Session session, SessionViewContext ctx) {
        List<ExecutionStatus> states = ctx.states();
        return SessionVO.builder().id(session.getId()).name(session.getName())
                .isRead(session.isRead())
                .isPinned(ctx.pinned())
                .isDraft(session.getDraftKey() != null)
                .renderStatus(resolveRenderStatus(states))
                .version(session.getVersion()).historyRevision(session.getHistoryRevision())
                .runStatus(resolveRunStatus(states))
                .lastOutcome(resolveLastOutcome(states))
                .agentId(session.getAgentId())
                .agentName(ctx.agentName())
                .executorAgentId(session.getExecutorAgentId())
                .executorAgentName(ctx.executorAgentName())
                .externalPeerKey(ctx.externalPeerKey())
                .rootSessionId(session.getRootSessionId()).createTime(session.getCreateTime())
                .branchSourceSessionId(session.getBranchSourceSessionId())
                .sideSourceSessionId(session.getSideSourceSessionId())
                .updateTime(session.getUpdateTime())
                .lastActivityTime(session.getLastActivityTime())
                .cwd(session.getCwd())
                .modelId(session.getModelId())
                .teamId(session.getTeamId())
                .source((session.getSource() == null ? SessionSource.USER : session.getSource()).name())
                .scheduledTaskId(session.getScheduledTaskId())
                .contextTokenCount(contextTokensOf(session))
                .contextMaxTokens(session.getContextMaxTokens())
                .contextRatio(session.getContextRatio())
                .build();
    }

    private record SessionViewContext(List<ExecutionStatus> states, String agentName,
                                      String executorAgentName, String externalPeerKey, boolean pinned) {
    }

    /** 一次批量装配出的 Agent 字典与团队指挥者映射，供名称展示与外部 ACP 会话标识复用。 */
    private record AgentMetadata(Map<Long, Agent> agentsById, Map<Long, Long> commanderByTeamId) {

        String nameOf(Long agentId) {
            Agent agent = agentId == null ? null : agentsById.get(agentId);
            return agent == null ? null : agent.getName();
        }

        String externalPeerKeyOf(Session session) {
            if (session == null) {
                return null;
            }
            Long effectiveAgentId;
            if (session.isSubSession()) {
                effectiveAgentId = session.getAgentId();
            } else if (session.getTeamId() != null && commanderByTeamId.containsKey(session.getTeamId())) {
                effectiveAgentId = commanderByTeamId.get(session.getTeamId());
            } else {
                effectiveAgentId = session.getExecutorAgentId();
            }
            Agent agent = effectiveAgentId == null ? null : agentsById.get(effectiveAgentId);
            return agent != null && agent.isExternal() ? agent.getExternalPeerKey() : null;
        }
    }

    /**
     * 批量装配 Agent 信息（键 = Agent id）：一次 {@code IN} 同时取「子会话归属 Agent」、
     * 「会话执行体 Agent」与「团队指挥者 Agent」，供展示名称与外部 ACP 标识共用，不做 N+1。
     */
    private AgentMetadata resolveAgentMetadata(List<Session> sessions) {
        Map<Long, Long> commanderByTeamId = new HashMap<>();
        if (teamService != null) {
            sessions.stream()
                    .map(Session::getTeamId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .forEach(teamId -> {
                        Result<TeamVO> result = teamService.findById(teamId);
                        TeamVO team = result == null ? null : result.getData();
                        if (team != null && team.getCommanderAgentId() != null) {
                            commanderByTeamId.put(teamId, team.getCommanderAgentId());
                        }
                    });
        }
        Set<Long> agentIds = new LinkedHashSet<>();
        for (Session session : sessions) {
            if (session.getAgentId() != null) agentIds.add(session.getAgentId());
            if (session.getExecutorAgentId() != null) agentIds.add(session.getExecutorAgentId());
        }
        agentIds.addAll(commanderByTeamId.values());
        if (agentIds.isEmpty()) {
            return new AgentMetadata(Collections.emptyMap(), commanderByTeamId);
        }
        Map<Long, Agent> agentsById = agentRepository.findList(List.copyOf(agentIds)).stream()
                .collect(Collectors.toMap(Agent::getId, agent -> agent, (first, second) -> first));
        return new AgentMetadata(agentsById, commanderByTeamId);
    }

    /**
     * 展示用置顶状态（键 = 会话 id）：根会话取自身，子会话取所属根会话。
     *
     * <p>子会话没有自己的置顶，而它在二级树里就挂在父会话下面；父置顶、子显示未置顶是自相矛盾的
     * 视图，所以继承口径统一在本方法里，四个读入口（applicationStates / list / findById / tree）
     * 共用同一份，别各写一遍。</p>
     *
     * <p>整批只补查缺的那些根：列表页本身只含根会话，一次都不用查库；
     * 树/详情里出现的子会话才需要把它的根捞回来，且是**一条 IN**，不按子会话逐条查。</p>
     *
     * @param sessions 待装配的会话（可含子会话）
     * @return 会话 id → 是否置顶（缺省 false）
     */
    private Map<Long, Boolean> resolvePinnedBySessionId(List<Session> sessions) {
        Map<Long, Boolean> pinnedByRootId = new HashMap<>();
        for (Session session : sessions) {
            if (!session.isSubSession()) {
                pinnedByRootId.put(session.getId(), session.isPinned());
            }
        }
        Set<Long> missingRootIds = new LinkedHashSet<>();
        for (Session session : sessions) {
            Long rootId = session.ownerRootSessionId();
            if (rootId != null && !pinnedByRootId.containsKey(rootId)) {
                missingRootIds.add(rootId);
            }
        }
        if (!missingRootIds.isEmpty()) {
            pinnedByRootId.putAll(sessionRepository.findPinnedByIds(missingRootIds));
        }
        Map<Long, Boolean> pinnedBySessionId = new HashMap<>();
        for (Session session : sessions) {
            Long rootId = session.ownerRootSessionId();
            pinnedBySessionId.put(session.getId(), Boolean.TRUE.equals(pinnedByRootId.get(rootId)));
        }
        return pinnedBySessionId;
    }

    /**
     * 已用 token 收敛为 {@link Integer}：域模型是 {@code Long}（列 BIGINT），对外 VO 必须与
     * {@code contextMaxTokens} 同为数值（见 {@code SessionVO#contextTokenCount} 的说明）。
     *
     * <p>显式饱和而不是直接强转：{@code Long} 拆箱成 {@code int} 会静默截断成负数，
     * 让「上下文用量」指示器画出负值。</p>
     *
     * @param session 会话实体，不能为空
     * @return 非负的已用 token；未采集或数据异常时为 {@code null}（未知，不是 0）
     */
    private static Integer contextTokensOf(Session session) {
        Long tokens = session.getContextTokenCount();
        if (tokens == null || tokens < 0) {
            return null;
        }
        return tokens > Integer.MAX_VALUE ? Integer.MAX_VALUE : tokens.intValue();
    }

    /**
     * 进行中状态出参（唯一组合点）：由执行状态列表映射为词表 {@code IDLE | RUNNING | SUSPENDED}。
     *
     * <p>缺省（无执行 / 状态列表缺失 / 无进行中状态）输出 {@code IDLE}，前端免判空。
     * {@code CREATED} 归并入 {@code RUNNING}：对展示层无区分意义。</p>
     */
    private static String resolveRunStatus(List<ExecutionStatus> states) {
        if (states == null) return "IDLE";
        for (ExecutionStatus state : states) {
            switch (state) {
                case CREATED, RUNNING: return "RUNNING";
                case SUSPENDED: return "SUSPENDED";
                case COMPLETED, FAILED, CANCELLED: break;
            }
        }
        return "IDLE";
    }

    private static String resolveRenderStatus(List<ExecutionStatus> states) {
        return switch (resolveRunStatus(states)) {
            case "RUNNING" -> "RUNNING";
            case "SUSPENDED" -> "WAITING";
            default -> {
                String outcome = resolveLastOutcome(states);
                yield "COMPLETED".equals(outcome) || "FAILED".equals(outcome) ? outcome : null;
            }
        };
    }

    /** 最近终态与进行态独立选择，二者可以同时存在。 */
    private static String resolveLastOutcome(List<ExecutionStatus> states) {
        if (states == null) return null;
        for (ExecutionStatus state : states) {
            switch (state) {
                case COMPLETED, FAILED, CANCELLED: return state.name();
                case CREATED, RUNNING, SUSPENDED: break;
            }
        }
        return null;
    }

}
