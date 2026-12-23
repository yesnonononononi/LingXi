package com.summit.lx.workflow.application.decision;

import com.summit.lx.shared.utils.CommandDigest;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.domain.model.ToolCall;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 决议命令装配的唯一入口：入口只交出「这次提交了什么」，形态分流、摘要与命令成型都在本类。
 *
 * <p>两阶段的规则只有一条 —— 有外部副作用的形态走两阶段，由处理器注册表回答；由此派生出两条
 * 命令差异：两阶段形态不带答复文本（副作用还没派发，答复无处可落），立即形态带。
 * 这条规则写两遍，v1 与 v2 迟早一边漏改。</p>
 */
@Component
@RequiredArgsConstructor
public class DecisionCommandFactory {

    private final ToolCallConverter converter;
    private final ApprovalKindHandlers approvalHandlers;

    /** 该卡片是否走两阶段审批。 */
    public boolean twoPhase(ToolCall card) {
        return approvalHandlers.supports(converter.resolveKind(card.getContent()));
    }

    /**
     * 装配与形态匹配的决议命令。
     *
     * @param submission 入口提交物
     * @return 两阶段或立即决议
     */
    public SlotDecisionCommand assemble(DecisionSubmission submission) {
        ToolCall card = submission.card();
        if (twoPhase(card)) {
            String digest = CommandDigest.build(card.getId(), submission.conversationId(),
                    submission.digestVersion(), submission.action().wireValue(), submission.text());
            return new TwoPhaseDecision(submission.conversationId(), card.getId(), submission.commandId(),
                    submission.expectedVersion(), submission.action(), digest,
                    ResumeIntent.COORDINATOR, submission.settledCallback());
        }
        String digest = submission.decisionAnswers().isEmpty()
                ? CommandDigest.build(card.getId(), submission.conversationId(),
                        submission.digestVersion(), submission.action().wireValue(), submission.text())
                : CommandDigest.build(card.getId(), submission.conversationId(),
                        submission.digestVersion(), submission.action().wireValue(), submission.text(),
                        CommandDigest.formatEntries(submission.decisionAnswers()));
        return new ImmediateDecision(submission.conversationId(), card.getId(), submission.commandId(),
                submission.expectedVersion(), submission.action(), submission.text(),
                submission.decisionAnswers(), digest, ResumeIntent.COORDINATOR, submission.settledCallback());
    }
}
