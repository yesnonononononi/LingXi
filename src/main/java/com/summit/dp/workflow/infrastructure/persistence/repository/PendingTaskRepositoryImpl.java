package com.summit.dp.workflow.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.MessageAttachment;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.domain.pending.model.PendingTask;
import com.summit.dp.workflow.domain.pending.model.PendingTaskStatus;
import com.summit.dp.workflow.domain.pending.repo.PendingTaskRepository;
import com.summit.dp.workflow.infrastructure.persistence.mapper.PendingTaskMapper;
import com.summit.dp.workflow.infrastructure.persistence.po.PendingTaskPO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 待发送任务仓储实现：附件集合统一按 JSON 存在 {@code attachments} 列里。
 *
 * <p>读不出 JSON 时不做「容错成空集合」：那会把一条带图任务悄悄降级成纯文本发出去，
 * 用户只会看到「图没了」。宁可报错让队列停下等用户处理。</p>
 */
@Repository
@RequiredArgsConstructor
public class PendingTaskRepositoryImpl extends AbstractRepository<PendingTask, PendingTaskPO, Long>
        implements PendingTaskRepository {

    private static final TypeReference<List<MessageAttachment>> ATTACHMENTS = new TypeReference<>() {
    };
    private static final TypeReference<List<ChatInputSchema>> INPUT_SCHEMAS = new TypeReference<>() {
    };

    private final PendingTaskMapper pendingTaskMapper;
    private final ObjectMapper objectMapper;

    @Override
    protected BaseMapper<PendingTaskPO> mapper() {
        return pendingTaskMapper;
    }

    @Override
    protected PendingTaskPO toPO(PendingTask entity) {
        return PendingTaskPO.builder()
                .id(entity.getId())
                .sessionId(entity.getSessionId())
                // 新任务的顺序初值取雪花 id：它单调递增，于是新行天然排在队尾。
                .sortOrder(entity.getId())
                .inputText(entity.getInput())
                .attachments(writeAttachments(entity.getAttachments()))
                .inputSchemas(writeInputSchemas(entity.getInputSchemas()))
                .modelId(entity.getModelId())
                .agentId(entity.getAgentId())
                .workspaceId(entity.getWorkspaceId())
                .submitMode(entity.getMode().name())
                .commandId(entity.getCommandId())
                .status(entity.getStatus().name())
                .failure(entity.getFailure())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    @Override
    protected PendingTask toModel(PendingTaskPO po) {
        return PendingTask.restore(po.getId(), po.getSessionId(), po.getInputText(),
                readAttachments(po.getId(), po.getAttachments()),
                readInputSchemas(po.getId(), po.getInputSchemas()),
                po.getModelId(), po.getAgentId(), po.getWorkspaceId(),
                SubmitMode.parse(po.getSubmitMode()), po.getCommandId(),
                PendingTaskStatus.fromName(po.getStatus()), po.getFailure(),
                po.getCreatedAt(), po.getUpdatedAt());
    }

    @Override
    public List<PendingTask> findBySession(long sessionId) {
        return findListBy(new LambdaQueryWrapper<PendingTaskPO>()
                .eq(PendingTaskPO::getSessionId, sessionId)
                .orderByAsc(PendingTaskPO::getSortOrder));
    }

    @Override
    public Optional<PendingTask> findDispatchableHead(long sessionId) {
        // 只取顺序最前的一行，再判它能不能发：不能就给空，绝不继续捞第二条。
        PendingTaskPO head = pendingTaskMapper.selectOne(new LambdaQueryWrapper<PendingTaskPO>()
                .eq(PendingTaskPO::getSessionId, sessionId)
                .orderByAsc(PendingTaskPO::getSortOrder)
                .last("LIMIT 1"));
        return Optional.ofNullable(head)
                .filter(row -> PendingTaskStatus.PENDING.name().equals(row.getStatus()))
                .map(this::toModel);
    }

    @Override
    public void renumber(long sessionId, List<Long> orderedIds) {
        for (int position = 0; position < orderedIds.size(); position++) {
            // 显式 set 才能绕过 sort_order 上的 updateStrategy = NEVER（那一列只允许这样写）。
            pendingTaskMapper.update(null, new LambdaUpdateWrapper<PendingTaskPO>()
                    .eq(PendingTaskPO::getSessionId, sessionId)
                    .eq(PendingTaskPO::getId, orderedIds.get(position))
                    .set(PendingTaskPO::getSortOrder, (long) position));
        }
    }

    @Override
    public boolean existsBySession(long sessionId) {
        return pendingTaskMapper.selectCount(new LambdaQueryWrapper<PendingTaskPO>()
                .eq(PendingTaskPO::getSessionId, sessionId)) > 0;
    }

    @Override
    public int countBySession(long sessionId) {
        return Math.toIntExact(pendingTaskMapper.selectCount(new LambdaQueryWrapper<PendingTaskPO>()
                .eq(PendingTaskPO::getSessionId, sessionId)));
    }

    @Override
    public int countAll() {
        return Math.toIntExact(pendingTaskMapper.selectCount(null));
    }

    @Override
    public List<Long> findDispatchableSessions() {
        List<PendingTaskPO> rows = pendingTaskMapper.selectList(new LambdaQueryWrapper<PendingTaskPO>()
                .select(PendingTaskPO::getSessionId)
                .eq(PendingTaskPO::getStatus, PendingTaskStatus.PENDING.name())
                .groupBy(PendingTaskPO::getSessionId));
        return rows.stream().map(PendingTaskPO::getSessionId).toList();
    }

    @Override
    public int markLegacyAwaitingConfirm() {
        return pendingTaskMapper.update(null, new LambdaUpdateWrapper<PendingTaskPO>()
                .eq(PendingTaskPO::getStatus, PendingTaskStatus.PENDING.name())
                .set(PendingTaskPO::getStatus, PendingTaskStatus.AWAITING_CONFIRM.name())
                .set(PendingTaskPO::getUpdatedAt, Instant.now()));
    }

    @Override
    public int deleteBySession(long sessionId) {
        return pendingTaskMapper.delete(new LambdaQueryWrapper<PendingTaskPO>()
                .eq(PendingTaskPO::getSessionId, sessionId));
    }

    @Override
    public void updateEditable(PendingTask task) {
        PendingTaskPO row = toPO(task);
        int changed = pendingTaskMapper.update(null, new LambdaUpdateWrapper<PendingTaskPO>()
                .eq(PendingTaskPO::getId, task.getId())
                .set(PendingTaskPO::getInputText, row.getInputText())
                .set(PendingTaskPO::getAttachments, row.getAttachments())
                .set(PendingTaskPO::getInputSchemas, row.getInputSchemas())
                .set(PendingTaskPO::getModelId, row.getModelId())
                .set(PendingTaskPO::getAgentId, row.getAgentId())
                .set(PendingTaskPO::getSubmitMode, row.getSubmitMode())
                .set(PendingTaskPO::getStatus, row.getStatus())
                .set(PendingTaskPO::getFailure, row.getFailure())
                .set(PendingTaskPO::getUpdatedAt, row.getUpdatedAt()));
        if (changed == 0) {
            throw new ClientException("待发送消息不存在或已发送");
        }
    }

    private String writeAttachments(List<MessageAttachment> attachments) {
        try {
            return objectMapper.writeValueAsString(attachments == null ? List.of() : attachments);
        } catch (JsonProcessingException failure) {
            throw new ClientException("待发送附件信息保存失败: " + failure.getOriginalMessage());
        }
    }

    private List<MessageAttachment> readAttachments(Long taskId, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<MessageAttachment> parsed = objectMapper.readValue(json, ATTACHMENTS);
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (JsonProcessingException failure) {
            throw new ClientException("待发送附件信息读取失败: taskId=" + taskId);
        }
    }

    /**
     * 序列化输入 Schema；无 Schema 的任务写 NULL（与旧数据的降级口径一致）。
     *
     * <p><b>必须按接口类型写出</b>：{@code writeValueAsString(Object)} 按运行时具体 record 找序列化器，
     * 会丢掉标在 {@link ChatInputSchema} 上的 {@code type} 判别字段，派发时回读必然失败。
     * 按 {@code List<ChatInputSchema>} 根类型写出，每个 Schema 恰写一个 {@code type}。</p>
     */
    private String writeInputSchemas(List<ChatInputSchema> inputSchemas) {
        if (inputSchemas == null || inputSchemas.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writerFor(INPUT_SCHEMAS).writeValueAsString(inputSchemas);
        } catch (JsonProcessingException failure) {
            throw new ClientException("待发送输入 Schema 保存失败: " + failure.getOriginalMessage());
        }
    }

    /**
     * 读结构化输入 Schema；{@code NULL}（早于本列的任务）降级为空列表。
     *
     * <p>非空却解析不了时不隐身降级：丢一份 Schema 等于把一条图片评论任务悄悄变成空消息，
     * 宁可报错让队列停在队头等用户处理（与附件列同一口径）。</p>
     */
    private List<ChatInputSchema> readInputSchemas(Long taskId, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<ChatInputSchema> parsed = objectMapper.readValue(json, INPUT_SCHEMAS);
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (JsonProcessingException | ClientException failure) {
            throw new ClientException("待发送输入 Schema 读取失败: taskId=" + taskId);
        }
    }
}
