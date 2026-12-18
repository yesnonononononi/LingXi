package com.summit.dp.workflow.domain.pending.model;

import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.ImageReviewSchema;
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
    /**
     * 队列任务携带的结构化输入 Schema（代码行评论 / 图片截取评论）。
     *
     * <p>入队时已把草稿图引用归档成会话附件引用（草稿目录入队后即清理）；派发时原样透传回
     * {@code ChatCommand.inputSchemas()}，让排队与立即发送走同一条格式化链路。</p>
     */
    private List<ChatInputSchema> inputSchemas;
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
                        List<ChatInputSchema> inputSchemas,
                        Long modelId, Long agentId, Long workspaceId, SubmitMode mode, String commandId,
                        PendingTaskStatus status, String failure, Instant createdAt, Instant updatedAt) {
        this.id = id;
        this.sessionId = sessionId;
        this.input = input == null ? "" : input;
        this.attachments = List.copyOf(attachments == null ? List.of() : attachments);
        this.inputSchemas = List.copyOf(inputSchemas == null ? List.of() : inputSchemas);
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
        return enqueue(id, sessionId, input, attachments, List.of(),
                modelId, agentId, workspaceId, mode, commandId, now);
    }

    /**
     * 带结构化输入 Schema 的入队。
     *
     * <p>Schema 本身就是内容：纯图片评论不带正文也是合法任务。图片张数在这里就判 ——
     * 入队放行、派发时才拒会让用户看到一条「排队完成然后发送失败」的消息。</p>
     *
     * @param inputSchemas 已归档输入 Schema（图片引用带会话附件标识）
     */
    public static PendingTask enqueue(long id, long sessionId, String input, List<MessageAttachment> attachments,
                                      List<ChatInputSchema> inputSchemas,
                                      Long modelId, Long agentId, Long workspaceId, SubmitMode mode,
                                      String commandId, Instant now) {
        List<MessageAttachment> safeAttachments = attachments == null ? List.of() : attachments;
        List<ChatInputSchema> safeSchemas = inputSchemas == null ? List.of() : inputSchemas;
        requireContentPresent(input, safeAttachments, safeSchemas);
        int attachmentImages = (int) safeAttachments.stream().filter(MessageAttachment::isImage).count();
        UploadRules.ensureImageCount(attachmentImages + schemaImageCount(safeSchemas));
        UploadRules.ensureDocumentCount(safeAttachments.size() - attachmentImages);
        return new PendingTask(id, sessionId, input == null ? "" : input, safeAttachments, safeSchemas,
                modelId, agentId, workspaceId, mode, commandId, PendingTaskStatus.PENDING, null, now, now);
    }

    /** 仓储装配：库里的行原样还原，不做二次校验（历史行可能来自更早的规则）。 */
    public static PendingTask restore(Long id, long sessionId, String input, List<MessageAttachment> attachments,
                                      Long modelId, Long agentId, Long workspaceId, SubmitMode mode,
                                      String commandId, PendingTaskStatus status, String failure,
                                      Instant createdAt, Instant updatedAt) {
        return restore(id, sessionId, input, attachments, List.of(), modelId, agentId, workspaceId, mode,
                commandId, status, failure, createdAt, updatedAt);
    }

    /** 带结构化输入 Schema 的仓储装配（{@code NULL} 列降级为空列表，不做二次校验）。 */
    public static PendingTask restore(Long id, long sessionId, String input, List<MessageAttachment> attachments,
                                      List<ChatInputSchema> inputSchemas,
                                      Long modelId, Long agentId, Long workspaceId, SubmitMode mode,
                                      String commandId, PendingTaskStatus status, String failure,
                                      Instant createdAt, Instant updatedAt) {
        return new PendingTask(id, sessionId, input, attachments, inputSchemas,
                modelId, agentId, workspaceId, mode, commandId, status, failure, createdAt, updatedAt);
    }

    /** 原地修改文本；附件集合由 {@link #changeAttachments} 更新。 */
    public void changeInput(String input, Instant now) {
        requireContentPresent(input, this.attachments, this.inputSchemas);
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

    /**
     * 只判空（文本、附件与输入 Schema 不能全空）：长度上限由应用层 {@code ChatInputRules} 校验。
     *
     * <p>公开给应用层的编辑路径复用：入队与原地修改必须同一条「Schema 也是内容」的判据。</p>
     */
    public static void requireContentPresent(String input, List<MessageAttachment> attachments,
                                             List<ChatInputSchema> inputSchemas) {
        boolean hasText = input != null && !input.isBlank();
        boolean hasAttachments = attachments != null && !attachments.isEmpty();
        boolean hasSchemas = inputSchemas != null && !inputSchemas.isEmpty();
        throwIf(!hasText && !hasAttachments && !hasSchemas, "待发送内容不能为空");
    }

    /**
     * 输入 Schema 里的图片张数：主图 1 张 + 每条评论的裁剪图 1 张。
     *
     * <p>公开给应用层：图片张数上限要把普通图片与评论图算在一起，不得两套计数。</p>
     */
    public static int schemaImageCount(List<ChatInputSchema> schemas) {
        int count = 0;
        for (ChatInputSchema schema : schemas) {
            if (schema instanceof ImageReviewSchema review) {
                count += 1 + review.items().size();
            }
        }
        return count;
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

    /** 队列任务携带的结构化输入 Schema（非 null）。 */
    public List<ChatInputSchema> getInputSchemas() {
        return inputSchemas;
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
