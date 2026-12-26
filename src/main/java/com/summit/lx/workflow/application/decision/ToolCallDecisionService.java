package com.summit.lx.workflow.application.decision;

import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallAction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * v1 互动决策的<b>流式适配器</b>（立即形态）：判定与落库全在 {@link InteractionDecisionEngine}，
 * 请求级流的时序在 {@link DecisionStreamTemplate}，决议命令的成型在
 * {@link DecisionCommandFactory}，本类只把 v1 的布尔语义翻成提交物。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ToolCallDecisionService {

    private final DecisionStreamTemplate streamTemplate;
    private final DecisionCommandFactory commands;
    private final InteractionDecisionEngine engine;
    private final ReactiveDecisionContract contract;

    /**
     * 提交一次普通互动决策（同意 / 拒绝 / 作答）。
     *
     * @param toolCall 目标卡片（锁外定位结果）
     * @param approved v1 布尔语义：CHOICE 的「批准」等价于「已作答」
     * @param text     用户答复原文，可空
     * @return 请求级 SSE 流
     */
    public SseEmitter decide(ToolCall toolCall, boolean approved, String text) {
        long conversationId = toolCall.getConversationId();
        return streamTemplate.submit(conversationId, settled -> engine.decide(
                commands.assemble(new DecisionSubmission(conversationId, toolCall, null, null,
                        toolCall.getVersion(), approved ? ToolCallAction.APPROVE : ToolCallAction.REJECT,
                        text, Map.of(), settled)),
                contract));
    }
}
