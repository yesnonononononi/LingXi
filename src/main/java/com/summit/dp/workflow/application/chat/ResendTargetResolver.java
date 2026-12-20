package com.summit.dp.workflow.application.chat;

import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.Execution;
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
import com.summit.dp.workflow.domain.pending.model.PendingTask;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 重发目标的定位与校验：定出那条被改写的用户提问所属的轮次，算出编辑后的附件集合，并截出它之前的上下文。
 *
 * <p>目标一律由 {@code messageId}（checkpoint）定位 —— 重发的语义是「编辑当时那条提问再发一次」，
 * 不是「重跑最新一轮」。</p>
 *
 * <p><b>附件只认会话附件标识</b>：图片、Office 文档与纯文本同在一层，保留哪些、丢弃哪些都按 id 判定。
 * 消息内容里内嵌 base64 或外链地址的旧格式图片没有标识，无从「保留/删除」，一律明确拒绝 ——
 * 静默沿用是换了图，静默丢弃是丢了上下文，两者都比说清楚更糟。</p>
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
    public ResendTarget resolve(ResendCommand command) {
        throwIf(command == null, "重发请求不能为空");
        throwIf(command.messageId() == null, "消息标识不能为空");
        throwIf(command.sessionId() == null, "会话标识不能为空");

        SessionMessageQueryService.UserMessageRead read =
                sessionMessageQueryService.findUserMessage(command.messageId()).getData();
        throwIf(read == null, "消息不存在");
        SessionMessageVO message = read.message();
        throwIf(!SessionMessageType.USER.name().equals(message.getType()), "只有用户提问可以重发");
        throwIf(message.getTurnId() == null, "该消息没有归属轮次，无法重发");
        // 旧格式（正文里内嵌 base64 或外链地址）的图片没有附件标识，编辑无从下手。
        throwIf(read.images() != null && !read.images().isEmpty(),
                "该提问的图片为旧格式，不支持编辑并重发，请重新提问");

        List<MessageAttachment> original = read.attachments() == null ? List.of() : read.attachments();
        List<ChatInputSchema> inputSchemas = read.inputSchemas() == null ? List.of() : read.inputSchemas();
        List<MessageAttachment> kept = retain(original, command.keepAttachmentIds());

        // 判据落在编辑后的集合上：删光附件又清空正文的请求在这里被拦住，而不是按原附件放行。
        PendingTask.requireContentPresent(command.input(), kept, inputSchemas);

        ChatTurn turn = chatTurnService.findByIds(List.of(message.getTurnId())).get(message.getTurnId());
        throwIf(turn == null, "消息所属轮次不存在");
        throwIf(!command.sessionId().equals(turn.getSessionId()), "消息不属于该会话");
        // 子代理轮次的提问是委派方合成的，用户没有「改写它」这个动作。
        throwIf(turn.getParentTurnId() != null, "子代理轮次不支持重发");
        throwIf(turn.getExecutionId() == null, "该轮次没有关联执行，无法重发");

        return resolveTarget(turn, kept, droppedIds(original, kept), inputSchemas);
    }

    /**
     * 保留哪些原附件：缺省（{@code null}）全留，显式给出就只留列出的那些。
     *
     * <p>返回原附件里的原序子集，不采信请求给的顺序 —— 图片顺序对模型是语义（「第一张图」），
     * 客户端重排等于改写提问。id 必须都属于原提问：伪造的 id 既不能静默忽略，也不能偷偷加进去。</p>
     */
    private static List<MessageAttachment> retain(List<MessageAttachment> original, List<String> keepIds) {
        if (keepIds == null) {
            return original;
        }
        Set<String> known = idsOf(original);
        throwIf(keepIds.stream().anyMatch(id -> !known.contains(id)), "保留的附件不属于该提问");
        Set<String> wanted = Set.copyOf(keepIds);
        return original.stream().filter(attachment -> wanted.contains(attachment.id())).toList();
    }

    /** 被丢弃的原附件标识：提交后要连字节一起删掉，否则它们在活着的会话里永远没有读者。 */
    private static List<String> droppedIds(List<MessageAttachment> original, List<MessageAttachment> kept) {
        Set<String> keptIds = idsOf(kept);
        return original.stream().map(MessageAttachment::id)
                .filter(id -> !keptIds.contains(id))
                .toList();
    }

    private static Set<String> idsOf(List<MessageAttachment> attachments) {
        return attachments.stream().map(MessageAttachment::id).collect(Collectors.toSet());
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
    private ResendTarget resolveTarget(ChatTurn turn, List<MessageAttachment> kept, List<String> droppedIds,
                                       List<ChatInputSchema> inputSchemas) {
        Execution execution = executionRepository.findById(String.valueOf(turn.getExecutionId())).orElse(null);
        throwIf(execution == null, "执行快照不存在，无法重发");
        ContextSpec spec = execution.getAgentRequest() == null
                ? null
                : execution.getAgentRequest().getContextSpec();
        throwIf(spec == null, "执行快照缺少上下文规格，无法重发");
        return new ResendTarget(turn.getId(), baselineBeforeQuestion(spec.getContext()),
                new ResendSnapshot(spec.getSystemPrompt(), spec.getMemory()),
                kept, droppedIds, inputSchemas);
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

    private static void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    /**
     * 重发目标：要作废并重跑的那一轮、它之前的上下文、当时的上下文规格，以及编辑后的附件集合。
     *
     * @param turnId               目标轮次
     * @param baseline             目标轮次提问之前的消息，新提问接在它之后
     * @param resendSnapshot       目标轮次当时的系统提示词与记忆段
     * @param keptAttachments      编辑后保留的原附件（原序）；空列表表示原附件全部丢弃
     * @param droppedAttachmentIds 被丢弃的原附件标识，受理提交后连字节一起删除
     * @param inputSchemas         原提问落库的结构化输入 Schema（图片引用已带会话附件标识，重发直接复用）
     */
    public record ResendTarget(Long turnId, List<Message> baseline, ResendSnapshot resendSnapshot,
                               List<MessageAttachment> keptAttachments, List<String> droppedAttachmentIds,
                               List<ChatInputSchema> inputSchemas) {

        public ResendTarget {
            keptAttachments = keptAttachments == null ? List.of() : List.copyOf(keptAttachments);
            droppedAttachmentIds = droppedAttachmentIds == null ? List.of() : List.copyOf(droppedAttachmentIds);
            inputSchemas = inputSchemas == null ? List.of() : List.copyOf(inputSchemas);
        }

        /** 保留的原附件标识（原序）：新增附件接在它们之后拼成完整附件序列。 */
        public List<String> keptAttachmentIds() {
            return keptAttachments.stream().map(MessageAttachment::id).toList();
        }
    }
}
