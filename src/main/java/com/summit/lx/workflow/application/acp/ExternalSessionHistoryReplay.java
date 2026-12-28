package com.summit.lx.workflow.application.acp;

import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.session.domain.repo.MessageRepository;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import com.summit.lx.turn.domain.model.ChatTurn;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.user_configs.domain.model.BypassFeature;
import com.summit.lx.workflow.infrastructure.memory.CompactModelClient;
import com.summit.runtime.compact.CompactSummaryResolver;
import com.summit.runtime.compact.ContextCompactionPrompt;
import com.summit.runtime.compact.ContextSummary;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * 外部 ACP 远端会话重建时的历史回放：读本侧转录 → 旁路模型摘要 → 一段可注入首轮的前缀。
 *
 * <p><b>为什么读转录而不是框架执行快照</b>：外部 ACP 执行不写检查点正文，框架里根本没有它的
 * 消息集合；这段对话的权威记录就在本会话的转录里。</p>
 *
 * <p><b>为什么走旁路模型而不是框架的 {@code DefaultModelCompacter}</b>：后者的输入是一份框架
 * {@code Execution} 的消息集合，并会改写该执行上下文、发压缩用量事件。这里要的只是「读一段历史、
 * 产一段前缀」，用的是同一份提示词与同一份解析契约（{@link ContextCompactionPrompt}、
 * {@link CompactSummaryResolver}），所以摘要口径与线上自动压缩一致，而不会去动别人的上下文。</p>
 *
 * <p><b>拿不到摘要就把话说出来</b>：旁路开关关闭、模型调用失败或摘要不可用时，本轮仍继续，
 * 但在轮次上留一条面向用户的提示 —— 让用户对着一个不记得前文的代理继续对话才是真正的缺陷。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExternalSessionHistoryReplay implements LostSessionHistoryReplay {

    /** 摘要输入的最近消息条数上限：更早的轮次对「续接」价值有限，先按条数收口。 */
    static final int TRANSCRIPT_MESSAGE_LIMIT = 200;

    /** 摘要输入的字符上限：超限时从最旧的轮次开始丢，保证输入有界。 */
    static final int MAX_TRANSCRIPT_CHARS = 40_000;

    /** 历史未能续接的轮次提示；标记与前端的分段渲染约定一致。 */
    static final String LOST_NOTICE = "外部代理会话已重建：之前的对话历史未能续接。";

    private final MessageRepository messages;
    private final ChatTurnRepository turns;
    private final CompactModelClient compactModel;

    @Override
    public ReplayResult replay(ReplayRequest request) {
        String transcript = renderTranscript(messages.findLatest(
                request.ownerSessionId(), null, TRANSCRIPT_MESSAGE_LIMIT));
        if (transcript.isBlank()) {
            return ReplayResult.lost();
        }
        String raw = compactModel.chat(BypassFeature.COMPACTION, ContextCompactionPrompt.BASE_COMPACTION_PROMPT,
                ContextCompactionPrompt.INPUT_HEADER + transcript + ContextCompactionPrompt.INPUT_FOOTER,
                ModelHeaderTemplates.HeaderContext.of(String.valueOf(request.ownerSessionId()),
                        String.valueOf(request.rootSessionId()),
                        request.executionId() == null ? null : String.valueOf(request.executionId()))).orElse(null);
        ContextSummary summary = CompactSummaryResolver.resolve(raw);
        if (summary == null) {
            log.info("[外部会话重建] 历史摘要不可用，按未能续接处理: rootSessionId={}, peerKey={}, executionId={}",
                    request.rootSessionId(), request.peerKey(), request.executionId());
            reportLost(request);
            return ReplayResult.lost();
        }
        return ReplayResult.of(renderSummary(summary));
    }

    /** 转录渲染成摘要模型的输入：只取用户与助手正文，工具行内容以工具实体为准，不进摘要。 */
    private static String renderTranscript(List<SessionMessage> recent) {
        List<SessionMessage> ordered = new ArrayList<>(recent);
        Collections.reverse(ordered);
        StringBuilder transcript = new StringBuilder();
        int budget = MAX_TRANSCRIPT_CHARS;
        for (SessionMessage message : ordered) {
            String label = message.getType() == SessionMessageType.USER ? "[User]"
                    : message.getType() == SessionMessageType.AI ? "[Assistant]" : null;
            if (label == null || message.getText() == null || message.getText().isBlank()) {
                continue;
            }
            String line = label + ": " + message.getText() + "\n";
            if (line.length() > budget) {
                break;
            }
            transcript.append(line);
            budget -= line.length();
        }
        return transcript.toString();
    }

    /** 摘要渲染成注入文本：保留结构化字段，去掉会诱导模型「接着干活」的祈使语气。 */
    private static String renderSummary(ContextSummary summary) {
        StringBuilder text = new StringBuilder();
        appendField(text, "目标", summary.getGoal());
        appendField(text, "摘要", summary.getSummary());
        appendList(text, "已确认完成", summary.getCompleted());
        appendList(text, "尚未完成", summary.getPending());
        appendList(text, "待确认或阻塞", summary.getUnresolved());
        appendList(text, "已被推翻的判断", summary.getOverturned());
        return text.toString().strip();
    }

    private static void appendField(StringBuilder text, String label, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        text.append(label).append("：").append(value).append("\n");
    }

    private static void appendList(StringBuilder text, String label, List<String> values) {
        if (values == null || values.isEmpty()) {
            text.append(label).append("：无\n");
            return;
        }
        text.append(label).append("：");
        for (String value : values) {
            text.append("\n- ").append(value);
        }
        text.append("\n");
    }

    /** 在触发重建的这一轮上留下提示：用户必须看到历史没有续上。 */
    private void reportLost(ReplayRequest request) {
        if (request.executionId() == null) {
            return;
        }
        Optional<ChatTurn> turn = turns.findByExecutionId(request.executionId());
        if (turn.isEmpty()) {
            return;
        }
        ChatTurn row = turn.get();
        row.recordNotice(LOST_NOTICE);
        turns.updateById(row, request.rootSessionId());
    }
}
