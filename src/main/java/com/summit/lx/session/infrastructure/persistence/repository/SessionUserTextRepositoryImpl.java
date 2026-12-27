package com.summit.lx.session.infrastructure.persistence.repository;

import com.summit.lx.session.domain.repo.SessionUserTextRepository;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionUserTextMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;

/** 纯用户消息检索投影仓储实现。 */
@Repository
@RequiredArgsConstructor
public class SessionUserTextRepositoryImpl implements SessionUserTextRepository {

    private final SessionUserTextMapper userTextMapper;

    @Override
    public List<UserMessageMatch> searchMatches(String likePattern, int limit) {
        if (likePattern == null || likePattern.isBlank() || limit <= 0) {
            return List.of();
        }
        return userTextMapper.searchMatches(SessionPO.ROOT_SESSION_ID, likePattern, limit).stream()
                .map(row -> new UserMessageMatch(row.getSessionId(), row.getMessageId()))
                .toList();
    }
}
