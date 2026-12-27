package com.summit.lx.session.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.UserMessageSearchText;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.session.domain.repo.SessionUserTextRepository;
import com.summit.lx.shared.vo.SessionSearchHitVO;
import com.summit.lx.shared.vo.SessionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 主页会话侧栏检索服务：按「会话标题 &gt; 纯用户消息并集」优先级返回命中会话及消息定位 ID。
 *
 * <p>并发受 {@link #SEARCH_PERMITS} 限制（最多 2 路同时查库），避免高频搜索抢占 Druid 连接池
 * 影响正在运行的 Agent 写入事务。</p>
 */
@Service
@RequiredArgsConstructor
public class SessionSearchService {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 100;
    /** 单次用户消息检索最多拉取的命中消息行数（按最新优先截断），防止高频单字打满内存。 */
    private static final int MAX_MESSAGE_MATCH_ROWS = 2000;
    /** 单个会话最多下发的命中消息 ID 数量（保留最新 200 条）。 */
    private static final int MAX_MATCHED_IDS_PER_SESSION = 200;
    /** 允许同时执行检索的最大并发数（连接池上限 8，保留余量给执行写路径）。 */
    private static final int MAX_CONCURRENT_SEARCHES = 2;
    private static final long ACQUIRE_TIMEOUT_MS = 2000L;

    private static final Semaphore SEARCH_PERMITS = new Semaphore(MAX_CONCURRENT_SEARCHES);

    private final SessionRepository sessionRepository;
    private final SessionUserTextRepository userTextRepository;
    private final SessionService sessionService;

    /**
     * 执行侧栏会话搜索。
     *
     * @param rawQuery 用户输入关键词；为空白时直接返回空列表
     * @param rawLimit 返回会话条数上限（默认 50，最大 100）
     */
    public Result<List<SessionSearchHitVO>> search(String rawQuery, Integer rawLimit) {
        String normalized = UserMessageSearchText.normalizeQuery(rawQuery);
        if (normalized == null) {
            return Result.success(List.of());
        }
        int limit = rawLimit == null || rawLimit < 1 ? DEFAULT_LIMIT : Math.min(rawLimit, MAX_LIMIT);
        String pattern = UserMessageSearchText.toLikePattern(normalized);

        boolean acquired;
        try {
            acquired = SEARCH_PERMITS.tryAcquire(ACQUIRE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Result.error("搜索已取消");
        }
        if (!acquired) {
            return Result.error("当前搜索繁忙，请稍后重试");
        }

        try {
            return Result.success(executeSearch(pattern, limit));
        } finally {
            SEARCH_PERMITS.release();
        }
    }

    private List<SessionSearchHitVO> executeSearch(String pattern, int limit) {
        // 阶段一：会话标题命中（最高优先级）
        List<Session> titleSessions = sessionRepository.searchRootByName(pattern, limit);

        // 阶段二：纯用户消息命中（按消息 ID 倒序 = 最新在前），同时为标题命中会话补齐命中消息 ID
        List<SessionUserTextRepository.UserMessageMatch> messageMatches =
                userTextRepository.searchMatches(pattern, MAX_MESSAGE_MATCH_ROWS);
        Map<Long, List<String>> matchedIdsBySession = groupMatchedMessageIds(messageMatches);

        Set<Long> titleSessionIds = new HashSet<>(titleSessions.size() * 2);
        for (Session session : titleSessions) {
            titleSessionIds.add(session.getId());
        }

        // 阶段三：补齐仅用户消息命中的会话（排除标题已命中集合，按主列表同口径排序）
        int remaining = limit - titleSessions.size();
        List<Session> messageOnlySessions = List.of();
        if (remaining > 0 && !matchedIdsBySession.isEmpty()) {
            List<Long> candidateIds = new ArrayList<>();
            for (Long sessionId : matchedIdsBySession.keySet()) {
                if (!titleSessionIds.contains(sessionId)) {
                    candidateIds.add(sessionId);
                }
            }
            if (!candidateIds.isEmpty()) {
                messageOnlySessions = sessionRepository.findRootByIdsOrdered(candidateIds, remaining);
            }
        }

        if (titleSessions.isEmpty() && messageOnlySessions.isEmpty()) {
            return List.of();
        }

        List<Session> ordered = new ArrayList<>(titleSessions.size() + messageOnlySessions.size());
        ordered.addAll(titleSessions);
        ordered.addAll(messageOnlySessions);

        List<SessionVO> views = sessionService.toViews(ordered);
        List<SessionSearchHitVO> hits = new ArrayList<>(views.size());
        int titleCount = titleSessions.size();
        for (int i = 0; i < views.size(); i++) {
            SessionVO vo = views.get(i);
            String matchType = i < titleCount ? SessionSearchHitVO.MATCH_TITLE : SessionSearchHitVO.MATCH_MESSAGE;
            List<String> matchedIds = matchedIdsBySession.getOrDefault(vo.getId(), List.of());
            hits.add(SessionSearchHitVO.builder()
                    .session(vo)
                    .matchType(matchType)
                    .matchedMessageIds(matchedIds)
                    .build());
        }
        return hits;
    }

    private static Map<Long, List<String>> groupMatchedMessageIds(
            List<SessionUserTextRepository.UserMessageMatch> matches) {
        if (matches == null || matches.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<String>> grouped = new LinkedHashMap<>();
        for (SessionUserTextRepository.UserMessageMatch match : matches) {
            List<String> ids = grouped.computeIfAbsent(match.sessionId(), ignored -> new ArrayList<>());
            if (ids.size() < MAX_MATCHED_IDS_PER_SESSION) {
                ids.add(String.valueOf(match.messageId()));
            }
        }
        return grouped;
    }
}
