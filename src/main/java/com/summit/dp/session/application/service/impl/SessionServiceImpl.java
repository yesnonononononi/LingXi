package com.summit.dp.session.application.service.impl;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.agent.domain.model.Agent;
import com.summit.dp.agent.domain.repository.AgentRepository;
import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.execution.application.service.ExecutionQueryService;
import com.summit.dp.execution.domain.model.ExecutionStatus;
import com.summit.dp.session.application.command.SessionCommand;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.application.service.SessionMessageQueryService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.application.service.TurnViewService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionNameRules;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.model.CursorResult;
import com.summit.dp.shared.vo.*;
import com.summit.dp.shared.vo.block.TurnViewVO;
import com.summit.dp.team.application.service.TeamService;
import com.summit.dp.team.application.vo.TeamVO;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.toolcall.domain.model.ToolCallType;
import com.summit.dp.turn.application.convert.ChatTurnConverter;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.application.vo.ChatTurnVO;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.workspace.application.service.WorkspaceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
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
@Slf4j
public class SessionServiceImpl implements SessionService {
    private final SessionAggregateService sessionAggregateService;
    private final WorkspaceService workspaceService;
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
    /** 工作流运行实例读侧：批量判断会话是否触发过工作流，供侧栏按工作区收敛分组。 */
    private final WorkflowRunService workflowRunService;

    @Autowired
    public SessionServiceImpl(SessionAggregateService sessionAggregateService,
                              WorkspaceService workspaceService,
                              SessionRepository sessionRepository,
                              SessionMessageQueryService messageQueryService,
                              ExecutionQueryService executionQueryService,
                              TeamService teamService,
                              AgentRepository agentRepository,
                              ChatTurnService chatTurnService,
                              ChatTurnConverter chatTurnConverter,
                              TurnViewService turnViewService,
                              WorkflowRunService workflowRunService) {
        this.sessionAggregateService = sessionAggregateService;
        this.workspaceService = workspaceService;
        this.sessionRepository = sessionRepository;
        this.messageQueryService = messageQueryService;
        this.executionQueryService = executionQueryService;
        this.teamService = teamService;
        this.agentRepository = agentRepository;
        this.chatTurnService = chatTurnService;
        this.chatTurnConverter = chatTurnConverter;
        this.turnViewService = turnViewService;
        this.workflowRunService = workflowRunService;
    }

    /** 兼容既有单测构造器（未传入 workflowRunService 时，hasWorkflowRuns 回落 false）。 */
    public SessionServiceImpl(SessionAggregateService sessionAggregateService,
                              WorkspaceService workspaceService,
                              SessionRepository sessionRepository,
                              SessionMessageQueryService messageQueryService,
                              ExecutionQueryService executionQueryService,
                              TeamService teamService,
                              AgentRepository agentRepository,
                              ChatTurnService chatTurnService,
                              ChatTurnConverter chatTurnConverter,
                              TurnViewService turnViewService) {
        this(sessionAggregateService, workspaceService, sessionRepository, messageQueryService,
                executionQueryService, teamService, agentRepository, chatTurnService, chatTurnConverter,
                turnViewService, null);
    }

    @Override
    public Result<List<SessionVO>> applicationStates() {
        List<Session> sessions = sessionRepository.findApplicationSessions();
        Map<Long, List<ExecutionStatus>> states = executionQueryService.latestStatesBySession(
                sessions.stream().map(Session::getId).toList());
        Map<Long, Boolean> pinned = resolvePinnedBySessionId(sessions);
        Set<Long> workflowRunSessionIds = resolveWorkflowRunSessionIds(sessions);

        return Result.success(sessions.stream()
                .map(session -> toVO(session, new SessionViewContext(
                        states.get(session.getId()), null, null,
                        pinned.getOrDefault(session.getId(), false),
                        workflowRunSessionIds.contains(session.getId()))))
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
    public Result<SessionVO> ensureDraft(String input, Long workspaceId, Long teamId) {
        // 工作空间由 findById 校验存在性；不存在直接抛「工作空间不存在」，
        // 不会出现「用无效 workspaceId 建会话」的悬挂绑定。
        if (workspaceId != null) workspaceService.findById(workspaceId);

        String draftKey = draftKeyFor(workspaceId);
        Optional<Long> existing = sessionRepository.findIdByDraftKey(draftKey);
        if (existing.isPresent()) {
            return findById(existing.get());
        }

        Session session = Session.builder().id(IdUtil.getSnowflakeNextId())
                // 预建时没有提问：用默认名，首条消息受理时按提问内容改名（见 promoteDraft）。
                .name(SessionNameRules.toName(input))
                .nameAuto(true)
                .draftKey(draftKey)
                .workspaceId(workspaceId)
                // 首轮团队绑定；null=非团队会话。此后可经 bindTeam 换绑。
                .teamId(teamId)
                .build();
        Long sessionId;
        try {
            sessionId = sessionAggregateService.save(session);
        } catch (DuplicateKeyException concurrent) {
            // 两个请求同时点「新会话」：唯一索引裁决了胜负，输的一方再查一次拿同一条。
            sessionId = sessionRepository.findIdByDraftKey(draftKey).orElseThrow(() -> concurrent);
        }
        return findById(sessionId);
    }

    /** 草稿去重键：绑了工作空间按工作空间，没绑则全局一个 {@code ws:none}。 */
    private static String draftKeyFor(Long workspaceId) {
        return "ws:" + (workspaceId == null ? "none" : workspaceId);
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
     * 换绑协作团队：前端团队下拉框的选中即写入此处。
     *
     * <p>接口在本类只做存在性校验与幂等短路；「执行中拒绝换绑」的闸门与落库都在
     * {@link SessionAggregateService#rebindTeam} —— 与删除会话同一层、同一份判据。</p>
     */
    @Override
    public Result<Void> bindTeam(Long sessionId, Long teamId) {
        if (sessionId == null) throw new ClientException("会话ID不能为空");
        Session session = sessionAggregateService.requireOwned(sessionId);
        if (teamId != null) requireTeam(teamId);
        sessionAggregateService.rebindTeam(session, teamId);
        return Result.success();
    }

    /** 团队存在性校验：换绑到一个不存在的团队会让后续编排在指挥者回落处才报错，提前拦下更清晰。 */
    private void requireTeam(Long teamId) {
        TeamVO team = teamService.findById(teamId).getData();
        if (team == null) throw new ClientException("未找到指定的团队: " + teamId);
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
    public Result<SessionVO> createScheduledSession(long scheduledTaskId, String name, Long workspaceId) {
        if (workspaceId != null) {
            workspaceService.findById(workspaceId);
        }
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
                .workspaceId(workspaceId)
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
    public Result<PageResult<SessionVO>> list(Integer page, Integer pageSize) {
        int current = page == null || page < 1 ? 1 : page;
        int size = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 100);
        Page<Session> source = sessionAggregateService.page(current, size);
        PageResult<SessionVO> result = new PageResult<>(
                source.getCurrent(),
                source.getSize(),
                source.getTotal(),
                toSessionVOs(source.getRecords())
        );
        return Result.success(result);
    }

    private List<SessionVO> toSessionVOs(List<Session> sessions) {
        if (sessions == null || sessions.isEmpty()) {
            return List.of();
        }
        // 一次 IN 批量取执行状态列表，逐会话组合展示状态（避免逐条查询）。
        Map<Long, List<ExecutionStatus>> statesBySession = executionQueryService.latestStatesBySession(
                sessions.stream().map(Session::getId).toList());
        List<Long> agentIds = sessions.stream().map(Session::getAgentId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> agentNames = agentIds.isEmpty() ? Collections.emptyMap() :
                agentRepository.findList(agentIds).stream().collect(Collectors.toMap(Agent::getId, Agent::getName, (a, b) -> a));
        // 列表只建根会话，但沿用同一个解析入口：查询口径一旦分叉，「哪里该继承」就会各写一遍。
        Map<Long, Boolean> pinned = resolvePinnedBySessionId(sessions);
        Set<Long> workflowRunSessionIds = resolveWorkflowRunSessionIds(sessions);
        return sessions.stream()
                .map(session -> toVO(session, new SessionViewContext(
                        statesBySession.get(session.getId()), null,
                        agentNames.get(session.getAgentId()),
                        pinned.getOrDefault(session.getId(), false),
                        workflowRunSessionIds.contains(session.getId()))))
                .toList();
    }

    @Override
    public Result<SessionVO> findById(Long id) {
        // 查不到即抛「会话不存在」（全局处理器转 403），不回 200 + null：
        // 那会让调用方把「不存在」读成「这个会话是空的」。
        Session session = sessionAggregateService.requireOwned(id);
        String agentName = session.getAgentId() != null
                ? agentRepository.findById(session.getAgentId()).map(Agent::getName).orElse(null)
                : null;
        Map<Long, Boolean> pinned = resolvePinnedBySessionId(List.of(session));
        Set<Long> workflowRunSessionIds = resolveWorkflowRunSessionIds(List.of(session));
        return Result.success(toVO(session, new SessionViewContext(
                executionQueryService.latestStatesBySession(List.of(id)).get(id), null,
                agentName, pinned.getOrDefault(session.getId(), false),
                workflowRunSessionIds.contains(session.getId()))));
    }

    @Override
    public Result<SessionMessagePageVO> messages(Long sessionId, String cursor, Integer size) {
        throwIf(sessionId == null, "会话ID不能为空");

        // 先确认会话存在，再取一页消息。
        Session ownedSession = sessionAggregateService.requireOwned(sessionId);
        Long rootId = ownedSession.isSubSession() ? ownedSession.getRootSessionId() : sessionId;
        Long revision = sessionAggregateService.requireOwned(rootId).getHistoryRevision();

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

        throwIf(!Objects.equals(revision, sessionAggregateService.requireOwned(rootId).getHistoryRevision()),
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
        Map<Long, Long> counts = sessionAggregateService.countMessages(ids);
        // 执行状态列表与消息条数同为「一次 IN 批量取」，逐会话组合。
        Map<Long, List<ExecutionStatus>> statesBySession = executionQueryService.latestStatesBySession(ids);
        List<Long> agentIds = sessions.stream().map(Session::getAgentId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> agentNames = agentIds.isEmpty() ? Collections.emptyMap() :
                agentRepository.findList(agentIds).stream().collect(Collectors.toMap(Agent::getId, Agent::getName, (a, b) -> a));
        // 树里的子会话没有自己的置顶，按所属根会话继承（见 resolvePinnedBySessionId）。
        Map<Long, Boolean> pinned = resolvePinnedBySessionId(sessions);
        Set<Long> workflowRunSessionIds = resolveWorkflowRunSessionIds(sessions);
        return Result.success(SessionTreeVO.builder()
                .rootSessionId(tree.rootSessionId())
                .sessions(sessions.stream()
                        .map(session -> toVO(session, new SessionViewContext(
                                statesBySession.get(session.getId()),
                                counts.getOrDefault(session.getId(), 0L),
                                agentNames.get(session.getAgentId()),
                                pinned.getOrDefault(session.getId(), false),
                                workflowRunSessionIds.contains(session.getId()))))
                        .toList())
                .build());
    }

    /**
     * 工作空间与会话的绑定只发生在创建那一刻，此后不可变。
     *
     * <p>保留本方法仅为兼容接口签名，一律拒绝：绑定时机若允许出现在创建之后，
     * 就等于给「换一个工作空间」留了后门 —— 会话已有消息时改 workspace 会让历史
     * 消息与新工作目录对不上，而 workspace 的 hostDir 又是宿主机绝对路径，
     * 后置改写等于把会话引到另一个目录去执行。</p>
     */
    @Override
    public Result<Void> bindWorkspace(Long sessionId, Long workspaceId) {
        throw new ClientException("工作空间与会话的绑定在创建时确定，不支持后续变更");
    }

    /**
     * 会话视图。{@code workspaceId} 为 null 表示「这个会话没有工作空间」，是合法状态
     * （创建时可以不选），因此不能去查工作空间 —— 那样会变成「拿 null 查实体」。
     * 查回来为空同样按「无工作空间」处理：只影响 workDir 这一展示字段，
     * 不该让整个会话读取失败。
     *
     * <p>展示状态（{@code runStatus}/{@code lastOutcome}）由执行状态列表组合而来，
     * 而非会话自身字段——会话不持有执行状态。</p>
     */
    private SessionVO toVO(Session session, SessionViewContext ctx) {
        WorkspaceVO workspace = workspaceOrDefault(session.getWorkspaceId());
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
                .rootSessionId(session.getRootSessionId()).createTime(session.getCreateTime())
                .branchSourceSessionId(session.getBranchSourceSessionId())
                .sideSourceSessionId(session.getSideSourceSessionId())
                .updateTime(session.getUpdateTime())
                .workspaceId(session.getWorkspaceId())
                .teamId(session.getTeamId())
                .source((session.getSource() == null ? SessionSource.USER : session.getSource()).name())
                .hasWorkflowRuns(ctx.hasWorkflowRuns())
                .scheduledTaskId(session.getScheduledTaskId())
                .workDir(workspace == null ? null : workspace.workDir())
                .messageCount(ctx.messageCount())
                .contextTokenCount(contextTokensOf(session))
                .contextMaxTokens(session.getContextMaxTokens())
                .contextRatio(session.getContextRatio())
                .build();
    }

    /** 批量判断哪些根会话触发过工作流运行：只查主会话，子会话不独立发起工作流运行。 */
    private Set<Long> resolveWorkflowRunSessionIds(List<Session> sessions) {
        if (workflowRunService == null || sessions == null || sessions.isEmpty()) {
            return Set.of();
        }
        List<Long> rootIds = sessions.stream()
                .filter(session -> !session.isSubSession())
                .map(Session::getId)
                .filter(Objects::nonNull)
                .toList();
        return rootIds.isEmpty() ? Set.of() : workflowRunService.findSessionIdsWithRuns(rootIds);
    }

    private record SessionViewContext(List<ExecutionStatus> states, Long messageCount, String agentName,
                                      boolean pinned, boolean hasWorkflowRuns) {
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
            Long rootId = session.isSubSession() ? session.getRootSessionId() : session.getId();
            if (rootId != null && !pinnedByRootId.containsKey(rootId)) {
                missingRootIds.add(rootId);
            }
        }
        if (!missingRootIds.isEmpty()) {
            pinnedByRootId.putAll(sessionRepository.findPinnedByIds(missingRootIds));
        }
        Map<Long, Boolean> pinnedBySessionId = new HashMap<>();
        for (Session session : sessions) {
            Long rootId = session.isSubSession() ? session.getRootSessionId() : session.getId();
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

    /**
     * 按 id 取工作空间用于视图装配；id 为空返回 null（「该会话没有工作空间」是合法状态）。
     *
     * <p>会话本身已解析过，这里的失败只影响 workDir 这一个展示字段，
     * 不该让整个会话读取失败，所以吞掉异常返回 null。</p>
     */
    private WorkspaceVO workspaceOrDefault(Long workspaceId) {
        if (workspaceId == null) return null;
        try {
            return workspaceService.findById(workspaceId).getData();
        } catch (RuntimeException e) {
            log.warn("会话关联的工作空间 {} 无法解析，workDir 置空: {}", workspaceId, e.getMessage());
            return null;
        }
    }
}
