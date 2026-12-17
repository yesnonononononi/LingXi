package com.summit.dp.session.infrastructure.persistence.repository;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.session.domain.model.MessageAttachment;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.dp.session.infrastructure.persistence.po.SessionMessagePO;
import com.summit.dp.session.infrastructure.persistence.po.SessionPO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.util.*;

@Slf4j
@Repository
public class SessionMessageRepositoryImpl
        extends AbstractRepository<SessionMessage, SessionMessagePO, Long>
        implements MessageRepository {
    private static final TypeReference<List<MessageAttachment>> ATTACHMENTS_TYPE = new TypeReference<>() {
    };

    private final SessionMessageMapper messageMapper;
    private final SessionMapper sessionMapper;
    private final ObjectMapper objectMapper;

    @Autowired
    public SessionMessageRepositoryImpl(SessionMessageMapper messageMapper,
                                        SessionMapper sessionMapper,
                                        ObjectMapper objectMapper) {
        this.messageMapper = messageMapper;
        this.sessionMapper = sessionMapper;
        this.objectMapper = objectMapper;
    }

    /** 兼容既有双参装配入口（未传序列化器时使用默认实例）。 */
    public SessionMessageRepositoryImpl(SessionMessageMapper messageMapper, SessionMapper sessionMapper) {
        this(messageMapper, sessionMapper, new ObjectMapper());
    }

    @Override
    public Optional<SessionMessage> findByResumeRequestId(Long sessionId, String requestId) {
        return Optional.ofNullable(messageMapper.selectOne(Wrappers.<SessionMessagePO>lambdaQuery()
                .eq(SessionMessagePO::getSessionId, sessionId)
                .eq(SessionMessagePO::getResumeRequestId, requestId))).map(this::toModel);
    }

    @Override
    public List<SessionMessage> findResumeSupplements(Long sessionId, Long turnId) {
        return messageMapper.selectList(Wrappers.<SessionMessagePO>lambdaQuery()
                .eq(SessionMessagePO::getSessionId, sessionId)
                .eq(SessionMessagePO::getTurnId, turnId)
                .eq(SessionMessagePO::getType, SessionMessageType.USER.name())
                .isNotNull(SessionMessagePO::getResumeRequestId)
                .orderByAsc(SessionMessagePO::getId)).stream().map(this::toModel).toList();
    }

    @Override
    public void save(SessionMessage message) {
        super.save(message);
    }

    /**
     * 落库并保留根身份入参。
     *
     * <p>{@code rootSessionId} 曾是投影的投递目标；协议渲染移除后该参数不再参与投递，
     * 但接口保留以免调用方到处改动。</p>
     */
    @Override
    public void save(SessionMessage message, Long rootSessionId) {
        super.save(message);
    }

    @Override
    public Optional<SessionMessage> findByResponseId(Long sessionId, String responseId) {
        if (responseId == null) return Optional.empty();
        return Optional.ofNullable(messageMapper.selectOne(Wrappers.<SessionMessagePO>lambdaQuery()
                .eq(SessionMessagePO::getSessionId, sessionId)
                .eq(SessionMessagePO::getResponseId, responseId))).map(this::toModel);
    }

    @Override
    public List<SessionMessage> findBySessionId(Long sessionId) {
        return messageMapper.selectList(Wrappers.<SessionMessagePO>lambdaQuery()
                        .eq(SessionMessagePO::getSessionId, sessionId)
                        .orderByAsc(SessionMessagePO::getId))
                .stream().map(this::toModel).toList();
    }

    @Override
    public List<SessionMessage> findLatest(Long sessionId, Long cursorId, int limit) {
        LambdaQueryWrapper<SessionMessagePO> wrapper = Wrappers.<SessionMessagePO>lambdaQuery()
                .eq(SessionMessagePO::getSessionId, sessionId)
                .ne(SessionMessagePO::getType,SessionMessageType.SYSTEM.name());  // filter system message
        if (cursorId != null) {
            // 雪花主键严格单调：id 更小即更早，(session_id, id) 索引可直接倒序范围扫描
            wrapper.lt(SessionMessagePO::getId, cursorId);
        }
        wrapper.orderByDesc(SessionMessagePO::getId)
                .last("LIMIT " + Math.max(limit, 1));
        return messageMapper.selectList(wrapper).stream().map(this::toModel).toList();
    }

    @Override
    public List<SessionMessage> findByTurnIds(Long sessionId, Collection<Long> turnIds) {
        if (sessionId == null || turnIds == null || turnIds.isEmpty()) {
            return List.of();
        }
        // 分页单位是完整轮次：一页给一组 turnId，整轮的行一次取回，不再按主键区间切。
        return messageMapper.selectList(Wrappers.<SessionMessagePO>lambdaQuery()
                        .eq(SessionMessagePO::getSessionId, sessionId)
                        .in(SessionMessagePO::getTurnId, turnIds)
                        .ne(SessionMessagePO::getType, SessionMessageType.SYSTEM.name())
                        .orderByAsc(SessionMessagePO::getId))
                .stream().map(this::toModel).toList();
    }

    /**
     * 该轮用户行的窄查询：只选提问/图片/补录/用户消息 id 用到的列，并下推 {@code type = USER}。
     *
     * <p>单块推送不再需要 AI 行与 TOOL 行，按轮次取全类型会把 AI 行的长 CLOB 一起读回
     * （H2 临时 LOB 写放大）。</p>
     */
    @Override
    public List<SessionMessage> findUserMessages(Long sessionId, Long turnId) {
        if (sessionId == null || turnId == null) {
            return List.of();
        }
        return messageMapper.selectList(Wrappers.<SessionMessagePO>lambdaQuery()
                        .select(SessionMessagePO::getId, SessionMessagePO::getTurnId,
                                SessionMessagePO::getType, SessionMessagePO::getResumeRequestId,
                                SessionMessagePO::getContent, SessionMessagePO::getAttachments,
                                SessionMessagePO::getCreateTime)
                        .eq(SessionMessagePO::getSessionId, sessionId)
                        .eq(SessionMessagePO::getTurnId, turnId)
                        .eq(SessionMessagePO::getType, SessionMessageType.USER.name())
                        .orderByAsc(SessionMessagePO::getId))
                .stream().map(this::toModel).toList();
    }

    /**
     * 取归属未知的旧消息（{@code turn_id IS NULL}）。
     *
     * <p>这些行早于「归属落到消息行」的改造，无法进入按轮次分页的口径。整批放到历史最前面
     * 一次性返回，让它们照常可见；按定义它们必然早于任何一轮，不与轮次分页的边界冲突。</p>
     */
    @Override
    public List<SessionMessage> findOrphanPage(Long sessionId, int limit) {
        if (sessionId == null) {
            return List.of();
        }
        return messageMapper.selectList(Wrappers.<SessionMessagePO>lambdaQuery()
                        .eq(SessionMessagePO::getSessionId, sessionId)
                        .isNull(SessionMessagePO::getTurnId)
                        .ne(SessionMessagePO::getType, SessionMessageType.SYSTEM.name())
                        .orderByAsc(SessionMessagePO::getId)
                        .last("LIMIT " + Math.max(limit, 1)))
                .stream().map(this::toModel).toList();
    }

    /**
     * 批量追加：一条 INSERT 落全部行。
     *
     * <p>主键是预生成雪花，批量写入不依赖驱动回填；插入行数不符即视为落库异常并抛错，
     * 让事务回滚，而不是带着缺行继续回填工具锚点。</p>
     *
     * <p><b>会话的最后活动时间在这里推进</b>：消息落库就是唯一真实的会话活动，
     * 侧栏排序与「多久没动过」标签都读它。写在这条所有消息都必经的落库路径上，
     * 才不会被以后的调用方忘掉。</p>
     */
    @Override
    public void appendAll(Long sessionId, Long rootSessionId, List<SessionMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return;
        }
        List<SessionMessagePO> rows = new ArrayList<>(messages.size());
        for (SessionMessage message : messages) {
            rows.add(toPO(SessionMessage.builder()
                    .id(message.getId())
                    .responseId(message.getResponseId())
                    .resumeRequestId(message.getResumeRequestId())
                    .sessionId(sessionId)
                    .turnId(message.getTurnId())
                    .type(message.getType())
                    .text(message.getText())
                    .attachments(message.getAttachments())
                    .createTime(message.getCreateTime())
                    .build()));
        }
        int inserted = messageMapper.insertBatch(rows);
        if (inserted != rows.size()) {
            throw new IllegalStateException("批量落库会话消息行数不符: 期望=" + rows.size() + ", 实际=" + inserted);
        }
        // 推进最后活动时间：用库侧 CURRENT_TIMESTAMP，与列默认值同一时钟，不和 Java 时钟混用。
        sessionMapper.update(null, Wrappers.<SessionPO>lambdaUpdate()
                .eq(SessionPO::getId, sessionId)
                .setSql("last_activity_time = CURRENT_TIMESTAMP"));
    }

    /** 追加前锁定会话行，同一会话的幂等判断与写入必须串行提交。 */
    @Override
    public void lockSessionForAppend(Long sessionId) {
        if (sessionId == null) return;
        SessionPO locked = sessionMapper.selectOne(Wrappers.<SessionPO>lambdaQuery()
                .select(SessionPO::getId)
                .eq(SessionPO::getId, sessionId).last("FOR UPDATE"));
        if (locked == null) {
            throw new IllegalStateException("落库前锁定会话失败: sessionId=" + sessionId + " 不存在");
        }
    }

    @Override
    public int deleteFromTurn(Long sessionId, Long fromTurnId) {
        if (sessionId == null || fromTurnId == null) return 0;
        return messageMapper.delete(Wrappers.<SessionMessagePO>lambdaQuery()
                .eq(SessionMessagePO::getSessionId, sessionId)
                .ge(SessionMessagePO::getTurnId, fromTurnId));
    }

    @Override
    public long countBySessionId(Long sessionId) {
        return messageMapper.countBySessionId(sessionId);
    }

    @Override
    public Map<Long, Long> countBySessionIds(Collection<Long> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) return Map.of();
        QueryWrapper<SessionMessagePO> wrapper = Wrappers.<SessionMessagePO>query()
                .select("session_id", "COUNT(*) AS cnt")
                .in("session_id", sessionIds)
                .groupBy("session_id");
        Map<Long, Long> counts = new HashMap<>();
        for (Map<String, Object> row : messageMapper.selectMaps(wrapper)) {
            Object sessionId = row.get("session_id");
            Object cnt = row.get("cnt");
            if (sessionId == null) continue;
            counts.put(((Number) sessionId).longValue(), cnt == null ? 0L : ((Number) cnt).longValue());
        }
        return counts;
    }

    @Override
    public void deleteBySessionId(Long sessionId) {
        delete(sessionId, SessionMessagePO::getSessionId);
    }

    @Override
    public void batchDelBySessionIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return;
        messageMapper.delete(Wrappers.<SessionMessagePO>lambdaQuery()
                .in(SessionMessagePO::getSessionId, ids));
    }

    @Override
    protected SessionMessagePO toPO(SessionMessage message) {
        // 雪花主键由应用层统一生成：趋势递增，插入集中在索引最右侧，页分裂概率接近自增
        Long id = message.getId() == null ? IdUtil.getSnowflakeNextId() : message.getId();
        return SessionMessagePO.builder().id(id).sessionId(message.getSessionId())
                .responseId(message.getResponseId())
                .resumeRequestId(message.getResumeRequestId())
                .turnId(message.getTurnId())
                .type(message.getType() == null ? null : message.getType().name())
                .content(message.getText())
                .attachments(writeAttachments(message.getAttachments()))
                .createTime(message.getCreateTime()).build();
    }

    @Override
    protected SessionMessage toModel(SessionMessagePO po) {
        return SessionMessage.builder().id(po.getId()).sessionId(po.getSessionId())
                .responseId(po.getResponseId())
                .resumeRequestId(po.getResumeRequestId())
                .turnId(po.getTurnId())
                .type(po.getType() == null ? null : SessionMessageType.valueOf(po.getType()))
                .text(po.getContent())
                .attachments(readAttachments(po.getId(), po.getAttachments()))
                .createTime(po.getCreateTime()).build();
    }

    private String writeAttachments(List<MessageAttachment> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(attachments);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("序列化消息文件附件失败: " + error.getOriginalMessage(), error);
        }
    }

    private List<MessageAttachment> readAttachments(Long messageId, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<MessageAttachment> parsed = objectMapper.readValue(json, ATTACHMENTS_TYPE);
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (JsonProcessingException error) {
            log.warn("读取消息文件附件元数据失败，按空列表降级: messageId={}, error={}", messageId, error.getMessage());
            return List.of();
        }
    }

    @Override
    protected BaseMapper<SessionMessagePO> mapper() {
        return messageMapper;
    }
}
