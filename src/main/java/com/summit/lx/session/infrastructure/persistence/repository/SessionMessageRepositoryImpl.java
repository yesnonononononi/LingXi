package com.summit.lx.session.infrastructure.persistence.repository;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.lx.session.domain.model.ChatInputSchema;
import com.summit.lx.session.domain.model.MessageAttachment;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.session.domain.model.SessionSource;
import com.summit.lx.session.domain.model.UserMessageSearchText;
import com.summit.lx.session.domain.repo.MessageRepository;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionUserTextMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionMessagePO;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.session.infrastructure.persistence.po.SessionUserTextPO;
import com.summit.lx.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Slf4j
@Repository
public class SessionMessageRepositoryImpl
        extends AbstractRepository<SessionMessage, SessionMessagePO, Long>
        implements MessageRepository {
    private static final TypeReference<List<MessageAttachment>> ATTACHMENTS_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<ChatInputSchema>> INPUT_SCHEMAS_TYPE = new TypeReference<>() {
    };

    private final SessionMessageMapper messageMapper;
    private final SessionMapper sessionMapper;
    private final ObjectMapper objectMapper;
    /** 纯用户消息检索投影 Mapper：Spring 容器自动注入；仅构造器直连的旧单测可不设。 */
    private SessionUserTextMapper userTextMapper;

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

    /** 注入纯用户消息检索投影 Mapper，保证消息增删与投影同步落在同一事务内。 */
    @Autowired(required = false)
    public void setUserTextMapper(SessionUserTextMapper userTextMapper) {
        this.userTextMapper = userTextMapper;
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
        SessionMessage toPersist = ensureId(message);
        super.save(toPersist);
        syncUserTextRows(toPersist.getSessionId(), toPersist.getSessionId(), List.of(toPO(toPersist)));
    }

    /**
     * 落库并同步纯用户消息检索投影。
     *
     * <p>{@code rootSessionId} 用于识别子会话（与 {@code message.sessionId} 不等时跳过检索投影写入），
     * 口径与 {@link #appendAll(Long, Long, List)} 保持一致。</p>
     */
    @Override
    public void save(SessionMessage message, Long rootSessionId) {
        SessionMessage toPersist = ensureId(message);
        super.save(toPersist);
        syncUserTextRows(toPersist.getSessionId(), rootSessionId, List.of(toPO(toPersist)));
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
     * 该轮用户行的窄查询：只选提问/图片/补录/用户消息 id 与输入 Schema 用到的列，并下推 {@code type = USER}。
     *
     * <p>单块推送不再需要 AI 行与 TOOL 行，按轮次取全类型会把 AI 行的长 CLOB 一起读回
     * （H2 临时 LOB 写放大）。</p>
     *
     * <p><b>{@code input_schemas} 列必选</b>：轮次投影（{@code TurnViewVO.userInputSchemas}）
     * 在本查询的结果上装配，漏选它的话刷新后的历史与实时轮次都拿不到 Schema，
     * 图片评论与代码行评论会直接不渲染。</p>
     *
     * <p><b>{@code session_id} 列必选</b>：装配器按行自身的会话拼 Schema 图片的附件下载地址，
     * 漏选会让归属退化成形参拆箱的空值；它虽在 {@code WHERE} 里用过、投影仍要另取一次。</p>
     */
    @Override
    public List<SessionMessage> findUserMessages(Long sessionId, Long turnId) {
        if (sessionId == null || turnId == null) {
            return List.of();
        }
        return messageMapper.selectList(Wrappers.<SessionMessagePO>lambdaQuery()
                        .select(SessionMessagePO::getId, SessionMessagePO::getSessionId,
                                SessionMessagePO::getTurnId, SessionMessagePO::getType,
                                SessionMessagePO::getResumeRequestId, SessionMessagePO::getContent,
                                SessionMessagePO::getAttachments, SessionMessagePO::getInputSchemas,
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
                    .inputSchemas(message.getInputSchemas())
                    .createTime(message.getCreateTime())
                    .build()));
        }
        int inserted = messageMapper.insertBatch(rows);
        if (inserted != rows.size()) {
            throw new IllegalStateException("批量落库会话消息行数不符: 期望=" + rows.size() + ", 实际=" + inserted);
        }
        syncUserTextRows(sessionId, rootSessionId, rows);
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
    @Transactional
    public int deleteFromTurn(Long sessionId, Long fromTurnId) {
        if (sessionId == null || fromTurnId == null) return 0;
        if (userTextMapper != null) {
            userTextMapper.delete(Wrappers.<SessionUserTextPO>lambdaQuery()
                    .eq(SessionUserTextPO::getSessionId, sessionId)
                    .ge(SessionUserTextPO::getTurnId, fromTurnId));
        }
        return messageMapper.delete(Wrappers.<SessionMessagePO>lambdaQuery()
                .eq(SessionMessagePO::getSessionId, sessionId)
                .ge(SessionMessagePO::getTurnId, fromTurnId));
    }

    @Override
    public long countBySessionId(Long sessionId) {
        return messageMapper.countBySessionId(sessionId);
    }

    @Override
    public long countUserMessagesBySessionId(Long sessionId) {
        if (sessionId == null) return 0L;
        return messageMapper.countUserMessagesBySessionId(sessionId);
    }

    @Override
    public List<SessionMessage> findLatestUserMessages(Long sessionId, Long cursorId, int limit) {
        if (sessionId == null || limit <= 0) {
            return List.of();
        }
        LambdaQueryWrapper<SessionMessagePO> wrapper = Wrappers.<SessionMessagePO>lambdaQuery()
                .select(SessionMessagePO::getId, SessionMessagePO::getSessionId,
                        SessionMessagePO::getTurnId, SessionMessagePO::getType,
                        SessionMessagePO::getResumeRequestId, SessionMessagePO::getContent,
                        SessionMessagePO::getAttachments, SessionMessagePO::getInputSchemas,
                        SessionMessagePO::getCreateTime)
                .eq(SessionMessagePO::getSessionId, sessionId)
                .eq(SessionMessagePO::getType, SessionMessageType.USER.name());
        if (cursorId != null) {
            wrapper.lt(SessionMessagePO::getId, cursorId);
        }
        wrapper.orderByDesc(SessionMessagePO::getId)
                .last("LIMIT " + limit);
        return messageMapper.selectList(wrapper).stream().map(this::toModel).toList();
    }

    @Override
    @Transactional
    public void deleteBySessionId(Long sessionId) {
        if (userTextMapper != null && sessionId != null) {
            userTextMapper.delete(Wrappers.<SessionUserTextPO>lambdaQuery()
                    .eq(SessionUserTextPO::getSessionId, sessionId));
        }
        delete(sessionId, SessionMessagePO::getSessionId);
    }

    @Override
    @Transactional
    public void batchDelBySessionIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return;
        if (userTextMapper != null) {
            userTextMapper.delete(Wrappers.<SessionUserTextPO>lambdaQuery()
                    .in(SessionUserTextPO::getSessionId, ids));
        }
        messageMapper.delete(Wrappers.<SessionMessagePO>lambdaQuery()
                .in(SessionMessagePO::getSessionId, ids));
    }

    private SessionMessage ensureId(SessionMessage message) {
        if (message == null || message.getId() != null) {
            return message;
        }
        return SessionMessage.builder()
                .id(IdUtil.getSnowflakeNextId())
                .responseId(message.getResponseId())
                .resumeRequestId(message.getResumeRequestId())
                .sessionId(message.getSessionId())
                .turnId(message.getTurnId())
                .type(message.getType())
                .text(message.getText())
                .attachments(message.getAttachments())
                .inputSchemas(message.getInputSchemas())
                .createTime(message.getCreateTime())
                .build();
    }

    /**
     * 同步写入纯用户消息检索投影：只收录主列表可见根会话的非空纯用户提问。
     */
    private void syncUserTextRows(Long sessionId, Long rootSessionId, List<SessionMessagePO> rows) {
        if (userTextMapper == null || sessionId == null || rows == null || rows.isEmpty()) {
            return;
        }
        // 子会话（rootSessionId 与自身不等）直接跳过，避免无谓查会话表。
        if (rootSessionId != null && !Objects.equals(sessionId, rootSessionId)) {
            return;
        }
        List<SessionUserTextPO> candidates = new ArrayList<>();
        for (SessionMessagePO row : rows) {
            if (!SessionMessageType.USER.name().equals(row.getType())) {
                continue;
            }
            String plain = UserMessageSearchText.extractFromPayload(objectMapper, row.getContent());
            if (plain == null) {
                continue;
            }
            candidates.add(SessionUserTextPO.builder()
                    .messageId(row.getId())
                    .sessionId(sessionId)
                    .turnId(row.getTurnId())
                    .plainText(plain)
                    .build());
        }
        if (candidates.isEmpty() || !isSearchEligibleRootSession(sessionId)) {
            return;
        }
        userTextMapper.upsertBatch(candidates);
    }

    private boolean isSearchEligibleRootSession(Long sessionId) {
        SessionPO meta = sessionMapper.selectOne(Wrappers.<SessionPO>lambdaQuery()
                .select(SessionPO::getRootSessionId, SessionPO::getSource)
                .eq(SessionPO::getId, sessionId));
        if (meta == null) {
            return false;
        }
        if (meta.getRootSessionId() != null && meta.getRootSessionId() != SessionPO.ROOT_SESSION_ID) {
            return false;
        }
        SessionSource source = SessionSource.from(meta.getSource());
        return source != SessionSource.SCHEDULED && source != SessionSource.SIDE;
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
                .inputSchemas(writeInputSchemas(message.getInputSchemas()))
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
                .inputSchemas(readInputSchemas(po.getId(), po.getInputSchemas()))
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

    /**
     * 序列化结构化输入 Schema。
     *
     * <p><b>必须按接口类型写出</b>：{@code writeValueAsString(Object)} 会按运行时具体 record 找序列化器，
     * 而多态标注只在 {@link ChatInputSchema} 上，那样写出的 JSON 缺少 {@code type} 判别字段，
     * 回读时靠 {@code type} 解析的路径必然失败。按 {@code List<ChatInputSchema>} 根类型写出，
     * 判别字段由接口上的类型标注提供，每个 Schema 恰写一个 {@code type}。</p>
     */
    private String writeInputSchemas(List<ChatInputSchema> inputSchemas) {
        if (inputSchemas == null || inputSchemas.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writerFor(INPUT_SCHEMAS_TYPE).writeValueAsString(inputSchemas);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("序列化消息输入 Schema 失败: " + error.getOriginalMessage(), error);
        }
    }

    /**
     * 读结构化输入 Schema；{@code NULL}（旧数据）或解析失败一律降级为空列表。
     *
     * <p>降级而不是拒绝：展示层对空列表已有纯文本兼容路径，一条旧消息读不出来不该把整页历史拖垮。</p>
     */
    private List<ChatInputSchema> readInputSchemas(Long messageId, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<ChatInputSchema> parsed = objectMapper.readValue(json, INPUT_SCHEMAS_TYPE);
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (JsonProcessingException | ClientException error) {
            log.warn("读取消息输入 Schema 失败，按空列表降级: messageId={}, error={}", messageId, error.getMessage());
            return List.of();
        }
    }

    @Override
    protected BaseMapper<SessionMessagePO> mapper() {
        return messageMapper;
    }
}
