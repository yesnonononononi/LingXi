package com.summit.lx.workflow.application.decision;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.toolcall.api.dto.ChoiceAnswersCommand;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.application.vo.DecisionErrorCode;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallAction;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.toolcall.domain.model.ToolCallOutcome;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 立即形态：普通同意 / 拒绝 / 作答、计划确认、多选问答批量。
 *
 * <p>本类只算「写什么」，不落库：全部校验通过之前不产生任何写入，
 * 部分失败因此不可能留下半成品（多选批量的全成全败由此保证）。</p>
 */
@Component
@RequiredArgsConstructor
public final class ImmediateSlotResolutionStrategy implements SlotResolutionStrategy {

    private static final String READ_ONLY_AFTER_APPROVAL_REMINDER =
            "注意：当前执行体权限档位仍为「只读访问」，无法修改文件或执行命令；请明确提醒用户调整权限档位后再继续。";

    private final ToolCallConverter converter;
    private final ChoiceAnswersValidator validator;
    private final ToolCallRepository toolCalls;
    private final PlanApprovalPermissionReloader planPermissionReloader;

    @Override
    public List<SlotResolutionItem> prepareSlotResolutions(Execution execution, List<ToolCall> cards,
                                                           SlotDecisionCommand command,
                                                           DecisionEntryContract contract) {
        return switch (command) {
            case ChoiceBatchDecision batch -> prepareBatch(execution, cards, batch, contract);
            case ImmediateDecision single -> List.of(prepareSingle(execution, cards.getFirst(), single, contract));
            case TwoPhaseDecision ignored -> List.of();
        };
    }

    /** 单卡：动作 → 结论 → 槽位文本，并核对版本与形态。 */
    private SlotResolutionItem prepareSingle(Execution execution, ToolCall card, ImmediateDecision command,
                                             DecisionEntryContract contract) {
        ToolCallKind kind = converter.resolveKind(card.getContent());
        if (kind == null) {
            throw contract.conflict(DecisionErrorCode.INTERACTION_NOT_READY, "互动内容不可识别，请刷新后重试",
                    converter.toVO(card));
        }
        ToolCallOutcome outcome = resolveOutcome(kind, command.action());
        boolean affirmative = outcome == ToolCallOutcome.APPROVED || outcome == ToolCallOutcome.ANSWERED;
        requireSlot(execution, card, card.getToolName(), "找不到原工具结果，不能恢复执行");
        if (kind == ToolCallKind.PLAN) {
            return preparePlan(execution, card, command, outcome, affirmative);
        }
        if (kind == ToolCallKind.BROWSER_WAIT_USER) {
            return prepareBrowserWaitUser(card, command, outcome, affirmative);
        }
        return new SlotResolutionItem(card,
                affirmative ? affirmativeText(command.text()) : "用户已拒绝该互动",
                converter.decisionOutcome(ToolCallConverter.DecisionOutcomePayload.of(
                        outcome, command.text(), affirmative)), outcome);
    }

    /**
     * 浏览器人工介入等待卡：立即回填完成结论、可选备注与目标标签页，不重放工具。
     *
     * <p>页面上下文（当前页面标题/地址、tabId）由前端拼进 {@code text} 回带，这里只在它没带时
     * 用发起时锁定的 tabId 补齐：前端取不到活动标签页时，恢复文本就只剩一句“已完成”，
     * 多标签页下模型只能猜。已经带了就不再追加，同一事实不写两遍。</p>
     */
    private SlotResolutionItem prepareBrowserWaitUser(ToolCall card, ImmediateDecision command,
                                                      ToolCallOutcome outcome, boolean affirmative) {
        String note = command.text() == null ? "" : command.text().trim();
        String slotText = affirmative
                ? (note.isEmpty() ? "用户已完成浏览器页面操作，请继续执行。" : note)
                : (note.isEmpty() ? "用户暂不继续当前浏览器步骤。" : "用户取消了浏览器人工步骤：" + note);
        String tabId = converter.browserWaitUserTabId(card.getContent());
        if (!tabId.isEmpty() && !slotText.contains("当前标签页：") && !slotText.contains(tabId)) {
            slotText = slotText + "（用户操作的标签页 tabId=" + tabId + "）";
        }
        return new SlotResolutionItem(card, slotText,
                converter.decisionOutcome(ToolCallConverter.DecisionOutcomePayload.of(
                        outcome, note.isEmpty() ? null : note, true)), outcome);
    }

    /** 计划卡：校验待拍板项完整性与未知 id，还原题干回填槽位并按批准后档位提示只读限制。 */
    private SlotResolutionItem preparePlan(Execution execution, ToolCall card, ImmediateDecision command,
                                           ToolCallOutcome outcome, boolean affirmative) {
        List<ToolCallConverter.PlanDecision> decisions = converter.readPlanDecisions(card.getContent());
        Map<String, String> submitted = command.decisionAnswers();
        Set<String> validIds = decisions.stream()
                .map(ToolCallConverter.PlanDecision::id)
                .collect(Collectors.toSet());
        for (String id : submitted.keySet()) {
            if (!validIds.contains(id)) {
                throw new ClientException("包含未知的待拍板项标识: " + id);
            }
        }
        if (affirmative && !decisions.isEmpty()) {
            long missingCount = decisions.stream()
                    .filter(item -> !submitted.containsKey(item.id()))
                    .count();
            if (missingCount > 0) {
                throw new ClientException("请先完成全部待拍板项的选择，尚缺 " + missingCount + " 项");
            }
        }
        List<String> decisionLines = new ArrayList<>(submitted.size());
        for (ToolCallConverter.PlanDecision item : decisions) {
            String answer = submitted.get(item.id());
            if (answer != null) {
                decisionLines.add("- " + item.question() + " → " + answer);
            }
        }
        String note = command.text() == null ? "" : command.text().trim();
        String outputText = formatPlanOutput(execution, card, affirmative, decisionLines, note);
        String rawOutput = converter.decisionOutcome(new ToolCallConverter.DecisionOutcomePayload(
                outcome, command.text(), submitted, affirmative));
        return new SlotResolutionItem(card, outputText, rawOutput, outcome);
    }

    private String formatPlanOutput(Execution execution, ToolCall card, boolean affirmative,
                                    List<String> decisionLines, String note) {
        if (affirmative) {
            StringBuilder out = new StringBuilder();
            if (decisionLines.isEmpty()) {
                out.append(affirmativeText(note));
            } else {
                out.append("用户已批准该计划，拍板结果如下：\n").append(String.join("\n", decisionLines));
                if (!note.isEmpty()) {
                    out.append("\n\n补充说明：\n").append(note);
                }
            }
            if (planPermissionReloader.resolveEffectiveModeAfterApproval(execution, card.getConversationId())
                    == AgentPermissionMode.READ_ONLY_REVIEW) {
                out.append("\n\n").append(READ_ONLY_AFTER_APPROVAL_REMINDER);
            }
            return out.toString();
        }
        StringBuilder out = new StringBuilder("用户已拒绝该互动");
        if (!decisionLines.isEmpty()) {
            out.append("\n\n已勾选的拍板参考：\n").append(String.join("\n", decisionLines));
        }
        if (!note.isEmpty()) {
            out.append("\n\n修改意见：\n").append(note);
        }
        return out.toString();
    }

    /** 整组：成员、版本、形态、槽位与完整性全部通过才产出决议项。 */
    private List<SlotResolutionItem> prepareBatch(Execution execution, List<ToolCall> cards,
                                                  ChoiceBatchDecision command, DecisionEntryContract contract) {
        validator.validateOwnership(new ChoiceAnswersCommand(command.conversationId(), command.responseId(),
                command.commandId(), command.answers()), cards);
        Map<String, String> texts = command.answers().stream()
                .collect(Collectors.toMap(ChoiceAnswersCommand.Answer::toolCallId,
                        ChoiceAnswersCommand.Answer::text, (first, second) -> first));
        requireCompleteGroup(command, execution, cards);
        List<SlotResolutionItem> items = new ArrayList<>(cards.size());
        for (ToolCall card : cards) {
            if (converter.resolveKind(card.getContent()) != ToolCallKind.CHOICE) {
                throw new ClientException("该卡片不是选择问题");
            }
            // 同名工具可能有多条结果：批量必须按调用身份精确命中，不得退化到按名字匹配。
            requireSlot(execution, card, null, "找不到原问题的工具结果，不能恢复执行");
            String text = texts.get(card.getId());
            items.add(new SlotResolutionItem(card, text,
                    converter.decisionOutcome(ToolCallConverter.DecisionOutcomePayload.of(
                            ToolCallOutcome.ANSWERED, text, true)), ToolCallOutcome.ANSWERED));
        }
        return items;
    }

    /** 本次提交必须恰好覆盖原问题组的全部待答卡片，删题或漏题一律拒绝。 */
    private void requireCompleteGroup(ChoiceBatchDecision command, Execution execution, List<ToolCall> cards) {
        Set<String> groupIds = validator.groupCallIds(new ChoiceAnswersCommand(command.conversationId(),
                command.responseId(), command.commandId(), command.answers()), execution);
        List<ToolCall> group = toolCalls.listByIds(groupIds);
        if (group.size() != groupIds.size()) {
            throw new ClientException("问题组尚未准备完整，请刷新后重试");
        }
        Set<String> pendingIds = group.stream().filter(ToolCall::isUnresolved).map(ToolCall::getId)
                .collect(Collectors.toSet());
        Set<String> submittedIds = cards.stream().map(ToolCall::getId).collect(Collectors.toSet());
        if (!pendingIds.equals(submittedIds)) {
            throw new ClientException("请一起提交该组全部待答问题");
        }
    }

    /** 槽位必须在执行消息里存在，否则恢复后模型拿不到这条结论。 */
    private void requireSlot(Execution execution, ToolCall card, String toolNameFallback, String message) {
        ToolMessageEntity slot = ExecutionToolSlot.locate(execution, card.getId(), toolNameFallback);
        if (slot == null || !Objects.equals(slot.getName(), card.getToolName())) {
            throw new ClientException(message);
        }
    }

    private static String affirmativeText(String text) {
        return text == null || text.isBlank() ? "用户已批准该互动" : text;
    }

    /**
     * 动作 → 结论。
     *
     * <p>{@code CHOICE} 的 {@code APPROVE} 映射成 {@code ANSWERED}：v1 只有一个布尔，
     * 选择与批准在库里必须区分开，否则回放与审计失去依据。</p>
     */
    private static ToolCallOutcome resolveOutcome(ToolCallKind kind, ToolCallAction action) {
        return switch (action) {
            case REJECT -> ToolCallOutcome.REJECTED;
            case ANSWER -> ToolCallOutcome.ANSWERED;
            case APPROVE -> kind == ToolCallKind.CHOICE ? ToolCallOutcome.ANSWERED : ToolCallOutcome.APPROVED;
        };
    }
}
