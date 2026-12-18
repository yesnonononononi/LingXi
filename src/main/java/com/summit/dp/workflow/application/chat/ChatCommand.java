package com.summit.dp.workflow.application.chat;

import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.turn.domain.model.SubmitMode;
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
        /* 本次发送意图；null 按普通提问处理。 */
        SubmitMode mode,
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
     * 本次对话的定位与路由目标（会话、模型、工作区、重发消息、Agent）。
     *
     * <p>{@code modelId} 只由服务端记录声明（定时任务在任务配置里显式保存的模型）；
     * 聊天请求不携带它，{@code ChatController#command} 一律传 {@code null}。</p>
     */
    public record Target(Long sessionId, Long modelId, Long workspaceId, Long messageId, Long agentId) {

        public static Target empty() {
            return new Target(null, null, null, null, null);
        }

        public static Target ofSession(Long sessionId) {
            return new Target(sessionId, null, null, null, null);
        }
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
    public ChatCommand(String input, Long sessionId, Long modelId, Long workspaceId, Long messageId,
                       Long agentId, SubmitMode mode, List<String> draftImageIds, List<String> imageUrl,
                       String commandId) {
        this(input, new Target(sessionId, modelId, workspaceId, messageId, agentId), mode,
                Attachments.of(draftImageIds, imageUrl, List.of()), List.of(), commandId);
    }

    /**
     * 不带幂等键的构造：老调用点（测试、内部流程）沿用它，语义等价于「本次不参与判重」。
     *
     * <p>生产入口一律显式传 {@code commandId}，别在这里省事 —— 省了就等于放弃重试判重。</p>
     */
    public ChatCommand(String input, Long sessionId, Long modelId, Long workspaceId, Long messageId,
                       Long agentId, SubmitMode mode, List<String> draftImageIds, List<String> imageUrl) {
        this(input, new Target(sessionId, modelId, workspaceId, messageId, agentId), mode,
                Attachments.of(draftImageIds, imageUrl, List.of()), List.of(), null);
    }

    public Long sessionId() {
        return target.sessionId();
    }

    public Long modelId() {
        return target.modelId();
    }

    public Long workspaceId() {
        return target.workspaceId();
    }

    public Long messageId() {
        return target.messageId();
    }

    public Long agentId() {
        return target.agentId();
    }

    /** 本次发送意图，永不为 {@code null}。 */
    public SubmitMode submitMode() {
        return mode == null ? SubmitMode.AUTO : mode;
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
