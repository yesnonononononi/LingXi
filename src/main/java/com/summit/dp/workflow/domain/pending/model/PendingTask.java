package com.summit.dp.workflow.domain.pending.model;

import com.summit.dp.session.domain.model.MessageAttachment;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.turn.domain.model.SubmitMode;

import java.time.Instant;
import java.util.List;

/**
 * 待发送任务：排队消息的唯一权威事实。
 *
 * <p>状态迁移只在这里发生；调用方（应用层）负责锁与事务，领域对象只保证「迁到非法状态会报错」。</p>
 */
public class PendingTask {
    /** 失败原因会展示给用户，长度与列宽一致，超长截断在写库前完成。 */
    public static final int MAX_FAILURE_LENGTH = 500;

    private final Long id;
    private final long sessionId;
    private String input;
    /** 队列任务携带的会话附件元数据（统一承载图片、文档与纯文本引用）。 */
    private List<MessageAttachment> attachments;
    private Long modelId;
    private Long agentId;
    private final Long workspaceId;
    private SubmitMode mode;
    /**
     * 这次发送的幂等键：由入队请求带入，派发时原样用作轮次受理键。
     *
     * <p>没有它就等于「排队中的消息」与「已受理的轮次」无法对上：用户在受理失败后重试，
     * 同一内容可能既进了队列又落了轮次，最终发出两条一样的提问。</p>
     */
    private final String commandId;
    private PendingTaskStatus status;
    private String failure;
    private final Instant createdAt;
    private Instant updatedAt;

    private PendingTask(Long id, long sessionId, String input, List<MessageAttachment> attachments,
                        Long modelId, Long agentId, Long workspaceId, SubmitMode mode, String commandId,
                        PendingTaskStatus status, String failure, Instant createdAt, Instant updatedAt) {
        this.id = id;
        this.sessionId = sessionId;
        this.input = input == null ? "" : input;
        this.attachments = List.copyOf(attachments == null ? List.of() : attachments);
        this.modelId = modelId;
        this.agentId = agentId;
        this.workspaceId = workspaceId;
        this.mode = mode == null ? SubmitMode.AUTO : mode;
        this.commandId = commandId;
        this.status = status;
        this.failure = failure;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    /** 入队：本进程受理的新任务，立即可派发。 */
    public static PendingTask enqueue(long id, long sessionId, String input, List<MessageAttachment> attachments,
                                      Long modelId, Long agentId, Long workspaceId, SubmitMode mode,
                                      String commandId, Instant now) {
        List<MessageAttachment> safeAttachments = attachments == null ? List.of() : attachments;
        requireContentPresent(input, safeAttachments);
        int imageCount = (int) safeAttachments.stream().filter(MessageAttachment::isImage).count();
        UploadRules.ensureImageCount(imageCount);
        UploadRules.ensureDocumentCount(safeAttachments.size() - imageCount);
        return new PendingTask(id, sessionId, input == null ? "" : input, safeAttachments,
                modelId, agentId, workspaceId, mode, commandId, PendingTaskStatus.PENDING, null, now, now);
    }

    /** 仓储装配：库里的行原样还原，不做二次校验（历史行可能来自更早的规则）。 */
    public static PendingTask restore(Long id, long sessionId, String input, List<MessageAttachment> attachments,
                                      Long modelId, Long agentId, Long workspaceId, SubmitMode mode,
                                      String commandId, PendingTaskStatus status, String failure,
                                      Instant createdAt, Instant updatedAt) {
        return new PendingTask(id, sessionId, input, attachments,
                modelId, agentId, workspaceId, mode, commandId, status, failure, createdAt, updatedAt);
    }

    /** 原地修改文本；附件集合由 {@link #changeAttachments} 更新。 */
    public void changeInput(String input, Instant now) {
        requireContentPresent(input, this.attachments);
        this.input = input == null ? "" : input;
        this.updatedAt = now;
    }

    /** 整笔替换附件集合；交并（保留哪些、删哪些文件）由应用层算完再传进来。 */
    public void changeAttachments(List<MessageAttachment> attachments, Instant now) {
        this.attachments = List.copyOf(attachments == null ? List.of() : attachments);
        this.updatedAt = now;
    }

    /** 编辑时改发送意图：与文本、附件同一次提交，派发时照此构造命令。 */
    public void changeMode(SubmitMode mode, Instant now) {
        this.mode = mode == null ? SubmitMode.AUTO : mode;
        this.updatedAt = now;
    }

    /** 编辑时改模型：{@code null} 表示不指定，改由 Agent 预设或会话默认决定。 */
    public void changeModel(Long modelId, Instant now) {
        this.modelId = requirePositiveId(modelId, "模型标识不合法");
        this.updatedAt = now;
    }

    /** 编辑时改执行体：{@code null} 表示不指定，走会话默认。 */
    public void changeAgent(Long agentId, Instant now) {
        this.agentId = requirePositiveId(agentId, "执行体标识不合法");
        this.updatedAt = now;
    }

    /** 派发失败：停在原地等用户处理，原因要能跨重启展示。 */
    public void fail(String reason, Instant now) {
        this.status = PendingTaskStatus.PAUSED;
        String text = reason == null || reason.isBlank() ? "发送失败" : reason;
        this.failure = text.length() > MAX_FAILURE_LENGTH ? text.substring(0, MAX_FAILURE_LENGTH) : text;
        this.updatedAt = now;
    }

    /** 用户确认继续：回到 PENDING，派发流程会重新捡起它。 */
    public void resume(Instant now) {
        throwIf(status == PendingTaskStatus.PENDING, "该消息已在等待发送");
        this.status = PendingTaskStatus.PENDING;
        this.failure = null;
        this.updatedAt = now;
    }

    /** 启动时把上次进程遗留的任务标成待确认：它们不得被自动派发。 */
    public void markAwaitingConfirm(Instant now) {
        this.status = PendingTaskStatus.AWAITING_CONFIRM;
        this.updatedAt = now;
    }

    /** 会话被停止：队头任务暂停，整队随之停摆（派发只认队头，见 {@link com.summit.dp.workflow.domain.pending.repo.PendingTaskRepository#findDispatchableHead}）。 */
    public void pause(String reason, Instant now) {
        if (status != PendingTaskStatus.PENDING) {
            return;
        }
        fail(reason, now);
    }

    public boolean dispatchable() {
        return status == PendingTaskStatus.PENDING;
    }

    /** 获取图片类附件。 */
    public List<MessageAttachment> imageAttachments() {
        return attachments.stream().filter(MessageAttachment::isImage).toList();
    }

    /** 获取文档与文本类附件。 */
    public List<MessageAttachment> documentAttachments() {
        return attachments.stream().filter(attachment -> !attachment.isImage()).toList();
    }

    /** 只判空（文本与附件不能全空）：长度上限由应用层 {@code ChatInputRules} 校验。 */
    private static void requireContentPresent(String input, List<MessageAttachment> attachments) {
        boolean hasText = input != null && !input.isBlank();
        boolean hasAttachments = attachments != null && !attachments.isEmpty();
        throwIf(!hasText && !hasAttachments, "待发送内容不能为空");
    }

    /** 标识要么不指定（{@code null}），要么是正数：0 与负数只可能是调用方没清理干净的占位值。 */
    private static Long requirePositiveId(Long id, String err) {
        throwIf(id != null && id <= 0, err);
        return id;
    }

    private static void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }

    public Long getId() {
        return id;
    }

    public long getSessionId() {
        return sessionId;
    }

    public String getInput() {
        return input;
    }

    public List<MessageAttachment> getAttachments() {
        return attachments;
    }

    public Long getModelId() {
        return modelId;
    }

    public Long getAgentId() {
        return agentId;
    }

    public Long getWorkspaceId() {
        return workspaceId;
    }

    /** 本次发送意图；历史行缺值时为普通提问。 */
    public SubmitMode getMode() {
        return mode;
    }

    /** 这次发送的幂等键；历史行可能为空（早于本字段落库）。 */
    public String getCommandId() {
        return commandId;
    }

    public PendingTaskStatus getStatus() {
        return status;
    }

    public String getFailure() {
        return failure;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
