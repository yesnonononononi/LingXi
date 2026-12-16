package com.summit.dp.session.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.po.SessionPO;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Repository
@RequiredArgsConstructor
public class SessionRepositoryImpl extends AbstractRepository<Session, SessionPO, Long>
        implements SessionRepository {
    private final SessionMapper sessionMapper;

    @Override
    public Optional<Long> findIdByDraftKey(String draftKey) {
        if (draftKey == null || draftKey.isBlank()) {
            // 空键绝不能去查：唯一索引上多行 NULL 互不冲突，拿 null 等值查询只会白跑一次。
            return Optional.empty();
        }
        SessionPO row = sessionMapper.selectOne(new LambdaQueryWrapper<SessionPO>()
                .select(SessionPO::getId)
                .eq(SessionPO::getDraftKey, draftKey));
        return Optional.ofNullable(row).map(SessionPO::getId);
    }

    /**
     * 草稿转正：一条语句同时改名、清草稿键、版本自增。
     *
     * <p>两个条件都写在 WHERE 里，所以「重发 / 非首轮 / 用户改过名」全部自动跳过，
     * 不需要调用方先读一次再判断（读-判-写之间会漏掉并发提交）。</p>
     *
     * <p>{@code name_auto} 谓词是冗余护栏：清标记不依赖它，改不了名的那几类由
     * {@link #releaseDraftKey} 单独清。</p>
     */
    @Override
    public void promoteDraft(Long sessionId, String name) {
        if (sessionId == null || name == null || name.isBlank()) {
            return;
        }
        sessionMapper.update(null, Wrappers.<SessionPO>lambdaUpdate()
                .eq(SessionPO::getId, sessionId)
                // 还是草稿：draft_key 非空；首条消息之后它已被置 NULL，这里命中 0 行。
                .isNotNull(SessionPO::getDraftKey)
                // 名字仍自动生成：用户手动改过名就不再覆盖（只是护栏，清标记另有 releaseDraftKey）。
                .eq(SessionPO::getNameAuto, true)
                .set(SessionPO::getName, name)
                // draft_key 置 NULL 让位：同工作空间的下一个草稿才能建出来。
                .set(SessionPO::getDraftKey, null)
                // 版本自增走 SQL 表达式，避免「读出来 +1 再写回」的老快照覆盖问题。
                .setSql("version = version + 1"));
    }

    /**
     * 只清草稿键：名字原样保留（用户改过名，或首条消息没有正文可起名）。
     *
     * <p>条件里只有「还是草稿」，所以重复调用与后续轮次命中 0 行，天然幂等。
     * {@code draft_key} 的 null 写入依赖 PO 上的 {@code FieldStrategy.ALWAYS}。</p>
     */
    @Override
    public void releaseDraftKey(Long sessionId) {
        if (sessionId == null) {
            return;
        }
        sessionMapper.update(null, Wrappers.<SessionPO>lambdaUpdate()
                .eq(SessionPO::getId, sessionId)
                .isNotNull(SessionPO::getDraftKey)
                .set(SessionPO::getDraftKey, null)
                .setSql("version = version + 1"));
    }

    /**
     * 自动改名：一条条件语句，命中 0 行即「本次改名被忽略」，不抛异常。
     *
     * <p>{@code update_time = update_time} 是故意的：改名不改变会话在列表中的位置，
     * 不这么写 H2 的 ON UPDATE 会顺手刷新时间，把一条老会话顶到最前。</p>
     */
    @Override
    public boolean renameAuto(Long sessionId, String name) {
        if (sessionId == null || name == null || name.isBlank()) {
            return false;
        }
        return sessionMapper.update(null, Wrappers.<SessionPO>lambdaUpdate()
                .eq(SessionPO::getId, sessionId)
                // 已转正：草稿期间改名的权威入口是 promoteDraft。
                .isNull(SessionPO::getDraftKey)
                // 名字仍归系统所有：用户改过名就不再覆盖。
                .eq(SessionPO::getNameAuto, true)
                .set(SessionPO::getName, name)
                .setSql("version = version + 1, update_time = update_time")) == 1;
    }

    @Override
    public List<Session> findRootSessions() {
        return sessionMapper.selectList(Wrappers.<SessionPO>lambdaQuery()
                .eq(SessionPO::getRootSessionId, Session.ROOT_SESSION_ID)
                .orderByAsc(SessionPO::getId)).stream().map(this::toModel).toList();
    }

    @Override
    public List<Session> findApplicationSessions() {
        return sessionMapper.selectList(Wrappers.<SessionPO>lambdaQuery()
                .orderByAsc(SessionPO::getId)).stream().map(this::toModel).toList();
    }

    @Override
    public Optional<Session> lockById(Long sessionId) {
        // 先锁会话行，后续状态投影才能基于最新提交。
        return Optional.ofNullable(sessionMapper.selectOne(Wrappers.<SessionPO>lambdaQuery()
                .eq(SessionPO::getId, sessionId).last("FOR UPDATE"))).map(this::toModel);
    }

    /** 状态通过版本条件更新，避免旧读取覆盖新提交。 */
    @Override
    public boolean markReadIfUnread(Long sessionId, Long expectedVersion) {
        if (sessionId == null) {
            return false;
        }
        LambdaUpdateWrapper<SessionPO> wrapper = Wrappers.<SessionPO>lambdaUpdate()
                .eq(SessionPO::getId, sessionId)
                .eq(SessionPO::getIsRead, false)
                .set(SessionPO::getIsRead, true)
                // 版本自增走 SQL 表达式，避免「读出来 +1 再写回」的老快照覆盖问题
                .setSql("version = version + 1")
                .set(SessionPO::getUpdateTime, LocalDateTime.now());
        if (expectedVersion != null) {
            wrapper.eq(SessionPO::getVersion, expectedVersion);
        }
        return sessionMapper.update(null, wrapper) == 1;
    }

    @Override
    public void updateRead(Session session) {        long expected = session.getVersion();
        if (sessionMapper.update(null, Wrappers.<SessionPO>lambdaUpdate()
                .eq(SessionPO::getId, session.getId()).eq(SessionPO::getVersion, expected)
                .set(SessionPO::getIsRead, session.isRead()).set(SessionPO::getVersion, expected + 1)
                .set(SessionPO::getUpdateTime, session.getUpdateTime())) != 1) {
            throw new ClientException("会话状态已变化，请刷新后重试");
        }
        session.acceptPersistedVersion(expected + 1);
    }

    /** 置顶只翻转 is_pinned：不动 update_time（组内次序靠它），版本自增表达「这行变了」。 */
    @Override
    public boolean updatePinned(Long sessionId, boolean pinned) {
        if (sessionId == null) {
            return false;
        }
        return sessionMapper.update(null, Wrappers.<SessionPO>lambdaUpdate()
                .eq(SessionPO::getId, sessionId)
                .set(SessionPO::getIsPinned, pinned)
                // update_time 必须**显式赋成自己**：H2 的 ON UPDATE CURRENT_TIMESTAMP 会在这个列
                // 没被赋值时自动刷新，pin 顺手改了时间，组内次序与 unpin 后的位置就都回不去了。
                .setSql("version = version + 1, update_time = update_time")) == 1;
    }

    @Override
    public Map<Long, Boolean> findPinnedByIds(Collection<Long> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return Map.of();
        }
        return sessionMapper.selectList(new LambdaQueryWrapper<SessionPO>()
                        .select(SessionPO::getId, SessionPO::getIsPinned)
                        .in(SessionPO::getId, sessionIds))
                .stream()
                .collect(Collectors.toMap(SessionPO::getId, row -> Boolean.TRUE.equals(row.getIsPinned())));
    }

    @Override
    public void save(Session session) { saveAndReturnId(session); }

    @Override
    public void updateById(Session session) {
        SessionPO row = toPO(session);
        long expected = session.getVersion();
        row.setVersion(expected + 1);
        if (sessionMapper.update(row, Wrappers.<SessionPO>lambdaUpdate()
                .eq(SessionPO::getId, session.getId()).eq(SessionPO::getVersion, expected)) != 1) {
            throw new ClientException("会话状态已变化，请刷新后重试");
        }
        session.acceptPersistedVersion(expected + 1);
    }

    @Override
    public void update(Collection<Session> sessions) { sessions.forEach(this::updateById); }

    @Override
    public Long saveAndReturnId(Session session) {
        SessionPO row = toPO(session);
        sessionMapper.insert(row);
        return row.getId();
    }

    @Override
    public IPage<Session> queryRootPage(int current, int size) {
        long offset = (long) (Math.max(current, 1) - 1) * Math.max(size, 1);
        long total = sessionMapper.countRoot(Session.ROOT_SESSION_ID);
        List<SessionPO> source = sessionMapper.selectRootPage(SessionPO.ROOT_SESSION_ID, offset, Math.max(size, 1));
        Page<Session> result = new Page<>(current, size, total);
        result.setRecords(source.stream().map(this::toModel).toList());
        return result;
    }

    @Override
    public List<Session> findSessionTree(Long rootSessionId) {
        return sessionMapper.selectSessionTree(rootSessionId).stream().map(this::toModel).toList();
    }

    @Override
    public List<Session> findByScheduledTaskId(Long scheduledTaskId) {
        if (scheduledTaskId == null) {
            return List.of();
        }
        return sessionMapper.selectByScheduledTask(scheduledTaskId, SessionPO.ROOT_SESSION_ID)
                .stream().map(this::toModel).toList();
    }

    @Override
    public List<Session> findBySideSourceId(Long sourceSessionId) {
        if (sourceSessionId == null) {
            return List.of();
        }
        return sessionMapper.selectSideSessionsBySourceId(sourceSessionId).stream().map(this::toModel).toList();
    }

    /**
     * 按「根会话 + Agent」取已存在的子会话，取最新一条。
     *
     * <p>{@code null} 入参直接返回空：不做「拿 null 查实体」的无意义查询，也不让它匹配上
     * 任何一行（M8 的语义是「这个 Agent 的子会话是否已存在」）。</p>
     */
    @Override
    public Optional<Session> findByRootAndAgent(Long rootSessionId, Long agentId) {
        if (rootSessionId == null || agentId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(sessionMapper.selectLatestByRootAndAgent(rootSessionId, agentId))
                .map(this::toModel);
    }

    @Override
    public void markWorkflowSource(long sessionId) {
        sessionMapper.update(null, new LambdaUpdateWrapper<SessionPO>()
                .eq(SessionPO::getId, sessionId)
                .eq(SessionPO::getRootSessionId, Session.ROOT_SESSION_ID)
                .eq(SessionPO::getSource, SessionSource.USER.name())
                .set(SessionPO::getSource, SessionSource.WORKFLOW.name()));
    }

    /**
     * 解析要删的整棵树。{@code id} 是「根会话或子会话」的 id。
     *
     * <p>入参 id 先按主键解析成根会话 id，再走树查询收集整棵树的会话。</p>
     *
     * <p><b>找不到就返空，不抛「会话不存在」</b>：本方法只服务删除入口，而删除必须幂等 ——
     * 目标本来就不在，删除的目的已经达成。抛异常会把「早就没了」报成一次失败，
     * 现场表现就是侧栏留着一行已删会话，点一次弹一次「删除会话失败」。</p>
     */
    @Override
    public List<Long> resolveTreeIds(Long id) {
        if (id == null) {
            return List.of();
        }
        Optional<Session> owned = findBy(new LambdaQueryWrapper<SessionPO>()
                .eq(SessionPO::getId, id));
        if (owned.isEmpty()) {
            return List.of();
        }
        Long rootSessionId = owned.get().getRootSessionId();
        Long rootId = rootSessionId == null || rootSessionId == SessionPO.ROOT_SESSION_ID
                ? owned.get().getId()
                : rootSessionId;
        List<Long> treeIds = sessionMapper.selectSessionTree(rootId).stream().map(SessionPO::getId).toList();
        // 侧栏聊天会话 root_session_id = 0，不在任何会话树里：按依附列并入，否则删掉来源会话后它
        // 既进不了列表也没有入口，变成永远打不开的孤儿。来源可以是树里的子会话，所以按整棵树反查。
        List<Long> sideIds = sessionMapper.selectSideIdsBySourceIds(treeIds);
        if (sideIds.isEmpty()) {
            return treeIds;
        }
        List<Long> merged = new ArrayList<>(treeIds);
        merged.addAll(sideIds);
        return merged;
    }

    @Override
    public List<Long> findExistingIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return sessionMapper.selectList(new LambdaQueryWrapper<SessionPO>()
                        .select(SessionPO::getId)
                        .in(SessionPO::getId, ids))
                .stream().map(SessionPO::getId).toList();
    }

    /**
     * 某个工作空间下的根会话 id：一次 {@code (workspace_id, root_session_id)} 等值查询。
     *
     * <p>只取根（{@code root_session_id = 0}）：子会话的 {@code workspace_id} 可能为 {@code null}
     * （归属由根会话表达），按 workspace_id 批量删行会漏掉它们；整棵树由调用方交给
     * {@link #resolveTreeIds} 解析。</p>
     */
    @Override
    public List<Long> findRootSessionIdsByWorkspace(Long workspaceId) {
        if (workspaceId == null) {
            return List.of();
        }
        return sessionMapper.selectList(new LambdaQueryWrapper<SessionPO>()
                        .select(SessionPO::getId)
                        .eq(SessionPO::getWorkspaceId, workspaceId)
                        .eq(SessionPO::getRootSessionId, SessionPO.ROOT_SESSION_ID)
                        .orderByAsc(SessionPO::getId))
                .stream().map(SessionPO::getId).toList();
    }

    @Override
    public List<Long> findAllIds() {
        return sessionMapper.selectList(new LambdaQueryWrapper<SessionPO>()
                        .select(SessionPO::getId))
                .stream().map(SessionPO::getId).toList();
    }

    /**
     * 按主键删掉这批会话行。
     *
     * <p>只做最原始的按 id 删：会话树的删除按「一个会话一个短事务」推进，
     * 这里再包一层「解析整棵树」会把事务边界藏起来，调用方反而看不清一次事务删了几行。</p>
     */
    @Override
    public int deleteByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        return sessionMapper.deleteByIds(ids);
    }

    @Override
    protected SessionPO toPO(Session session) {
        return SessionPO.builder().id(session.getId()).name(session.getName()).workspaceId(session.getWorkspaceId())
                .nameAuto(session.isNameAuto())
                .draftKey(session.getDraftKey())
                .isRead(session.isRead())
                .isPinned(session.isPinned())
                .version(session.getVersion()).historyRevision(session.getHistoryRevision())
                .rootSessionId(session.getRootSessionId() == null ? SessionPO.ROOT_SESSION_ID
                        : session.getRootSessionId())
                .agentId(session.getAgentId())
                .teamId(session.getTeamId())
                .source((session.getSource() == null ? SessionSource.USER : session.getSource()).name())
                .scheduledTaskId(session.getScheduledTaskId())
                .branchSourceSessionId(session.getBranchSourceSessionId())
                .sideSourceSessionId(session.getSideSourceSessionId())
                .contextTokenCount(session.getContextTokenCount())
                .contextMaxTokens(session.getContextMaxTokens())
                .contextRatio(session.getContextRatio() == null ? null
                        : BigDecimal.valueOf(session.getContextRatio()))
                .build();
    }

    @Override
    protected Session toModel(SessionPO po) {
        return Session.builder().id(po.getId()).name(po.getName()).workspaceId(po.getWorkspaceId())
                // name_auto 缺省 TRUE：历史行与旧代码写出的行都按「自动名」解释，与列默认值一致。
                .nameAuto(po.getNameAuto() == null || Boolean.TRUE.equals(po.getNameAuto()))
                .draftKey(po.getDraftKey())
                .isRead(po.getIsRead())
                .isPinned(Boolean.TRUE.equals(po.getIsPinned()))
                .version(po.getVersion() == null ? 1L : po.getVersion())
                .historyRevision(po.getHistoryRevision() == null ? 1L : po.getHistoryRevision())
                .rootSessionId(po.getRootSessionId())
                .agentId(po.getAgentId())
                .teamId(po.getTeamId())
                .source(SessionSource.from(po.getSource()))
                .scheduledTaskId(po.getScheduledTaskId())
                .branchSourceSessionId(po.getBranchSourceSessionId())
                .sideSourceSessionId(po.getSideSourceSessionId())
                .contextTokenCount(po.getContextTokenCount())
                .contextMaxTokens(po.getContextMaxTokens())
                .contextRatio(po.getContextRatio() == null ? null : po.getContextRatio().doubleValue())
                .createTime(po.getCreateTime()).updateTime(po.getUpdateTime())
                .build();
    }

    @Override
    protected BaseMapper<SessionPO> mapper() {
        return sessionMapper;
    }
}
