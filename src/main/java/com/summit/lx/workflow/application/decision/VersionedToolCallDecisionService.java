package com.summit.lx.workflow.application.decision;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.toolcall.api.dto.ToolCallDecisionCommand;
import com.summit.lx.toolcall.api.dto.ToolCallDecisionReceipt;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallAction;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * v2 决策入口：<b>薄适配器</b>，只做入参校验与回执装配。
 *
 * <p>判定顺序、幂等三态、冲突语义、单事务写入全部在
 * {@link InteractionDecisionEngine}；形态分流与摘要、命令成型在
 * {@link DecisionCommandFactory}；本类刻意不留任何落库编排，
 * 避免再出现「v1 一套、v2 一套」的双轨实现。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VersionedToolCallDecisionService {

    private final ToolCallRepository toolCallRepository;
    private final DecisionCommandFactory commands;
    private final InteractionDecisionEngine engine;
    private final VersionedDecisionContract contract;

    /**
     * 受理一次 v2 决策。
     *
     * @param command 决策命令（动作判别 + 期望版本 + 命令身份）
     * @return 决策回执
     */
    public ToolCallDecisionReceipt decide(ToolCallDecisionCommand command) {
        requireArguments(command);
        ToolCall located = toolCallRepository.findById(command.toolCallId()).orElseThrow(ClientException::new);
        DecisionReceipt receipt = engine.decide(commands.assemble(new DecisionSubmission(
                command.conversationId(), located, command.commandId(), command.expectedVersion(),
                command.expectedVersion(), command.action(), command.text(), command.decisionAnswers(), null)),
                contract);
        return new ToolCallDecisionReceipt(receipt.commandId(), receipt.decisionApplied(), receipt.decision(),
                receipt.singleView(), receipt.resumeDisposition());
    }

    /** 入口参数校验：缺字段属于客户端错误，不查库也不落库。 */
    private void requireArguments(ToolCallDecisionCommand command) {
        throwIf(command == null, "决策请求不能为空");
        throwIf(command.toolCallId() == null || command.toolCallId().isBlank(), "工具调用标识不能为空");
        throwIf(command.commandId() == null || command.commandId().isBlank(), "命令标识不能为空");
        throwIf(command.action() == null, "决策动作不能为空");
        throwIf(command.action() == ToolCallAction.ANSWER
                && (command.text() == null || command.text().isBlank()), "回答动作必须带答复内容");
    }

    private void throwIf(boolean condition, String message) {
        if (condition) {
            throw new ClientException(message);
        }
    }
}
