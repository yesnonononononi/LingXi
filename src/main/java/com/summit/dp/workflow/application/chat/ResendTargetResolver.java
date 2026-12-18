package com.summit.dp.workflow.application.chat;

import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.Execution;
import com.summit.core.agent.Image;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.dp.session.application.service.SessionMessageQueryService;
import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.MessageAttachment;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionMessageVO;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.ChatTurn;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 重发目标的定位与校验：定出那条被改写的用户提问所属的轮次，并截出它之前的上下文。
 *
 * <p>目标一律由 {@code messageId}（checkpoint）定位 —— 重发的语义是「编辑当时那条提问再发一次」，
 * 不是「重跑最新一轮」。</p>
 */
@Component
@RequiredArgsConstructor
public class ResendTargetResolver {

    private final SessionMessageQueryService sessionMessageQueryService;
    private final ChatTurnService chatTurnService;
    /** 框架运行期仓储：按库内文件标识流式恢复正文，业务查询接口不再返回整段 JSON。 */
    private final ExecutionRepository executionRepository;

    /**
     * 定位重发目标。
     *
     * <p>归属按「消息 → 轮次 → 会话」逐级校验，不信请求自带的会话标识 ——
     * 否则可以拿 A 会话的消息标识去砍 B 会话的历史。</p>
     */
    public ResendTarget resolve(ChatCommand command) {
        throwIf(command.messageId() == null, "消息标识不能为空");
        throwIf(command.sessionId() == null, "会话标识不能为空");
        // 图片与文档附件一律复用原提问：请求体再带新附件，说明调用方还按旧契约发，
        // 静默忽略会让「换了附件的重发」变成一个没人报的假成功。
        throwIf(hasRequestAttachments(command), "重发沿用原提问的图片与文档，不支持重新上传或指定图片地址");
        throwIf(hasRequestSchemas(command), "重发沿用原提问的结构化评论，不支持重新提交评论");

        SessionMessageQueryService.UserMessageRead read =
                sessionMessageQueryService.findUserMessage(command.messageId()).getData();
        throwIf(read == null, "消息不存在");
        SessionMessageVO message = read.message();
        throwIf(!SessionMessageType.USER.name().equals(message.getType()), "只有用户提问可以重发");
        throwIf(message.getTurnId() == null, "该消息没有归属轮次，无法重发");

        List<Image> images = read.images() == null ? List.of() : read.images();
        List<MessageAttachment> attachments = read.attachments() == null ? List.of() : read.attachments();
        List<ChatInputSchema> inputSchemas = read.inputSchemas() == null ? List.of() : read.inputSchemas();
        boolean hasText = command.input() != null && !command.input().isBlank();
        throwIf(!hasText && images.isEmpty() && attachments.isEmpty() && inputSchemas.isEmpty(), "用户输入不能为空");

        ChatTurn turn = chatTurnService.findByIds(List.of(message.getTurnId())).get(message.getTurnId());
        throwIf(turn == null, "消息所属轮次不存在");
        throwIf(!command.sessionId().equals(turn.getSessionId()), "消息不属于该会话");
        // 子代理轮次的提问是委派方合成的，用户没有「改写它」这个动作。
        throwIf(turn.getParentTurnId() != null, "子代理轮次不支持重发");
        throwIf(turn.getExecutionId() == null, "该轮次没有关联执行，无法重发");

        return resolveTarget(turn, images, attachments, inputSchemas);
    }

    private static boolean hasRequestAttachments(ChatCommand command) {
        return !command.draftImageIds().isEmpty()
                || !command.imageUrl().isEmpty()
                || !command.attachmentIds().isEmpty();
    }

    /** 重发的评论一律来自原提问：请求自带 Schema 说明调用方还按旧契约发，静默忽略就是假成功。 */
    private static boolean hasRequestSchemas(ChatCommand command) {
        return !command.inputSchemas().isEmpty();
    }

    /**
     * 取目标轮次的执行快照，截出「这条提问之前」的上下文，并带上当时的上下文规格。
     *
     * <p>截断点是快照里的最后一条用户消息：执行创建时的消息就是「当时的历史 + 本轮提问」，
     * 且同一执行内不会再追加用户消息，所以它必然是目标轮次自己的提问。</p>
     *
     * <p><b>历史基线来自目标轮次自己的检查点</b>：每个 execution 都保留自己的正文文件，
     * 这里按目标轮次的 executionId 走仓储流式恢复，绝不回退到「会话最新一轮」。
     * 拿到的 {@code Execution} 是独立可变副本，改它不会影响已提交内容。</p>
     *
     * <p>同一份快照里的系统提示词与记忆段一并取出：重发若不照搬这两段，就会按「现在」
     * 重建记忆段，旧历史里的动态上下文块被判定为已改写，前缀缓存整段作废。</p>
     */
    private ResendTarget resolveTarget(ChatTurn turn, List<Image> images, List<MessageAttachment> attachments,
                                       List<ChatInputSchema> inputSchemas) {
        Execution execution = executionRepository.findById(String.valueOf(turn.getExecutionId())).orElse(null);
        throwIf(execution == null, "执行快照不存在，无法重发");
        ContextSpec spec = execution.getAgentRequest() == null
                ? null
                : execution.getAgentRequest().getContextSpec();
        throwIf(spec == null, "执行快照缺少上下文规格，无法重发");
        return new ResendTarget(turn.getId(), baselineBeforeQuestion(spec.getContext()),
                new ResendSnapshot(spec.getSystemPrompt(), spec.getMemory()),
                images == null ? List.of() : images,
                attachments == null ? List.of() : attachments,
                inputSchemas == null ? List.of() : inputSchemas);
    }

    /** 截到目标轮次自己的提问之前；切片必须复制，否则会一直持有整段快照。 */
    private List<Message> baselineBeforeQuestion(List<Message> messages) {
        throwIf(messages == null || messages.isEmpty(), "执行快照缺少历史上下文，无法重发");
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof UserMessageEntity) {
                return new ArrayList<>(messages.subList(0, i));
            }
        }
        throw new ClientException("执行快照缺少用户提问，无法重发");
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    /**
     * 重发目标：要作废并重跑的那一轮、它之前的上下文、当时的上下文规格，以及原提问的图片。
     *
     * @param turnId         目标轮次
     * @param baseline       目标轮次提问之前的消息，新提问接在它之后
     * @param resendSnapshot 目标轮次当时的系统提示词与记忆段
     * @param images         原提问随消息保存的图片；空列表表示这条提问本来就没有图
     * @param inputSchemas   原提问落库的结构化输入 Schema（图片引用已带会话附件标识，重发直接复用）
     */
    public record ResendTarget(Long turnId, List<Message> baseline, ResendSnapshot resendSnapshot,
                               List<Image> images, List<MessageAttachment> attachments,
                               List<ChatInputSchema> inputSchemas) {

        public ResendTarget(Long turnId, List<Message> baseline, ResendSnapshot resendSnapshot, List<Image> images) {
            this(turnId, baseline, resendSnapshot, images, List.of(), List.of());
        }

        public ResendTarget {
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
            inputSchemas = inputSchemas == null ? List.of() : List.copyOf(inputSchemas);
        }
    }
}
