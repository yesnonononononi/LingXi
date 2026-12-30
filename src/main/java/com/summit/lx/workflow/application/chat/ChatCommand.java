package com.summit.lx.workflow.application.chat;

import com.summit.lx.session.domain.model.ChatInputSchema;
import lombok.Builder;

import java.util.List;

/**
 * 聊天请求命令。归属概念已删除（HC-1），身份仅由会话本身承载。
 *
 * <p>{@code teamId} 已移除：团队是会话绑定（{@code session.team_id}）的属性，本轮编排按库中
 * 记录取值，请求不再携带、也无法覆盖。换绑走 {@code PUT /session/{id}/execution-binding}。</p>
 *
 * <p><b>收敛为五组件</b>：定位目标收进 {@link Target}，附件收进 {@link Attachments}；
 * 不接收 multipart 文件与宿主路径，字节在上传接口已落盘，发送时只传递会话内的无意义标识。</p>
 */
@Builder
public record ChatCommand(
        String input,
        Target target,
        /**
         * 本轮是否为 {@code /plan} 快捷命令：只约束本轮（以只读访问档位执行并允许 {@code create_plan}），
         * 既不落到会话行也不落到轮次行 —— 单轮指令开关，不是模式。
         */
        boolean plan,
        Attachments attachments,
        /**
         * 本轮的结构化输入 Schema（代码行评论 / 图片截取评论）：语义事实与图片引用，
         * 由 {@code ChatInputSchemaFormatter} 统一翻译成模型文本与有序图片。
         */
        List<ChatInputSchema> inputSchemas,
        /**
         * 本次发送的幂等键：前端每轮发送生成一个，<b>重试复用同一个</b>。
         *
         * <p>受理成功但执行没跑起来时，前端重试必须能命中同一条已落库轮次，
         * 否则会写出第二条一模一样的用户消息。为空表示调用方不参与幂等（后端自建命令仍会补一个）。
         */
        String commandId
) {

    /**
     * 本次对话的定位与路由目标（会话、模型、工作区、重发消息、工作树意图）。
     *
     * <p>{@code modelId} 只由服务端记录声明（定时任务在任务配置里显式保存的模型）；
     * 聊天请求不携带它，{@code ChatController#command} 一律传 {@code null}。</p>
     *
     * <p><b>本轮由哪个 Agent 执行不由请求声明</b>：真源是会话的执行绑定
     * （团队指挥者 / 会话执行体 / 未指定即内置默认智能体），见 {@code RequestPreparer#resolveBinding}。</p>
     *
     * @param worktreeIntent 首条命令要求在新工作树中启动的意图；{@code null} 表示不带
     */
    public record Target(Long sessionId, Long modelId, String cwd, Long messageId,
                         WorktreeIntent worktreeIntent) {

        /** 兼容存量调用点的四参构造：不带工作树意图。 */
        public Target(Long sessionId, Long modelId, String cwd, Long messageId) {
            this(sessionId, modelId, cwd, messageId, null);
        }

        public static Target empty() {
            return new Target(null, null, null, null, null);
        }

        public static Target ofSession(Long sessionId) {
            return new Target(sessionId, null, null, null, null);
        }
    }

    /**
     * 首条聊天命令携带的工作树创建意图。
     *
     * <p>只在待发草稿会话上成立：工作树在受理事务内建出来，会话的 {@code cwd} 随之迁到新目录，
     * 首条消息的转正与执行登记与之同事务完成。
     *
     * @param branch       目标分支名（新建或已存在）
     * @param createBranch 是否新建该分支（{@code git worktree add -b}）
     */
    public record WorktreeIntent(String branch, boolean createBranch) {
    }

    /**
     * 随本次消息引用的全部媒体与文档标识集合。
     *
     * @param draftImageIds 本会话草稿目录里的图片标识
     * @param imageUrl      Data URL / http 图片地址（粘贴与重发场景）
     * @param attachmentIds 本会话附件目录里的文档/文本附件标识
     */
    public record Attachments(List<String> draftImageIds, List<String> imageUrl, List<String> attachmentIds) {

        public Attachments {
            draftImageIds = normalize(draftImageIds);
            imageUrl = normalize(imageUrl);
            attachmentIds = normalize(attachmentIds);
        }

        public static Attachments empty() {
            return new Attachments(List.of(), List.of(), List.of());
        }

        public static Attachments of(List<String> draftImageIds, List<String> imageUrl, List<String> attachmentIds) {
            return new Attachments(draftImageIds, imageUrl, attachmentIds);
        }

        private static List<String> normalize(List<String> values) {
            if (values == null || values.isEmpty()) {
                return List.of();
            }
            return values.stream()
                    .filter(value -> value != null && !value.isBlank())
                    .toList();
        }
    }

    public ChatCommand {
        target = target == null ? Target.empty() : target;
        attachments = attachments == null ? Attachments.empty() : attachments;
        inputSchemas = inputSchemas == null ? List.of() : List.copyOf(inputSchemas);
    }

    /** 兼容既有图片入参的构造：沿用调用方显式幂等键，文档附件置空。 */
    public ChatCommand(String input, Long sessionId, Long modelId, String cwd, Long messageId,
                       boolean plan, List<String> draftImageIds, List<String> imageUrl,
                       String commandId) {
        this(input, new Target(sessionId, modelId, cwd, messageId), plan,
                Attachments.of(draftImageIds, imageUrl, List.of()), List.of(), commandId);
    }

    /**
     * 不带幂等键的构造：老调用点（测试、内部流程）沿用它，语义等价于「本次不参与判重」。
     */
    public ChatCommand(String input, Long sessionId, Long modelId, String cwd, Long messageId,
                       boolean plan, List<String> draftImageIds, List<String> imageUrl) {
        this(input, new Target(sessionId, modelId, cwd, messageId), plan,
                Attachments.of(draftImageIds, imageUrl, List.of()), List.of(), null);
    }

    public Long sessionId() {
        return target.sessionId();
    }

    public Long modelId() {
        return target.modelId();
    }

    public String cwd() {
        return target.cwd();
    }

    public Long messageId() {
        return target.messageId();
    }

    /** 首条命令的新工作树意图；{@code null} 表示本轮不在新工作树中启动。 */
    public WorktreeIntent worktreeIntent() {
        return target.worktreeIntent();
    }

    /** 草稿图片标识列表（非 null）。 */
    public List<String> draftImageIds() {
        return attachments.draftImageIds();
    }

    /** 图片地址列表（非 null）。 */
    public List<String> imageUrl() {
        return attachments.imageUrl();
    }

    /** 会话文档/文本附件标识列表（非 null）。 */
    public List<String> attachmentIds() {
        return attachments.attachmentIds();
    }

    /** 是否携带至少一个文档/文本附件。 */
    public boolean hasDocumentAttachments() {
        return !attachments.attachmentIds().isEmpty();
    }
}
