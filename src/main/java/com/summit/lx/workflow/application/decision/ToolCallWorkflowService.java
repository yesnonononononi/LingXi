package com.summit.lx.workflow.application.decision;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallAction;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * v1 决策入口：只做输入/输出转换与流管理，业务一律交给统一引擎。
 *
 * <p><b>两阶段形态为什么必须单独一条</b>：v1 要求「先建流、再提交、恢复落定才关流」。
 * 受理闸门、幂等三态、执行态与形态判定全部由 {@link InteractionDecisionEngine} 承担 ——
 * 这里只保留形态分流、建流、提交与异常收尾，绝不再自建第二套校验。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolCallWorkflowService {

    private final ToolCallRepository toolCallRepository;
    private final ToolCallConverter converter;
    private final InteractionDecisionEngine engine;
    private final ToolCallDecisionService decisionService;
    private final ReactiveDecisionContract contract;
    private final DecisionStreamTemplate streamTemplate;
    private final DecisionCommandFactory commands;

    /**
     * 受理一次 v1 决策。
     *
     * @param conversationId 会话 id，可空（不校验归属）
     * @param toolCallId     目标卡片
     * @param approved       是否批准；缺省按拒绝
     * @param text           用户答复原文，可空
     */
    public SseEmitter decide(Long conversationId, String toolCallId, boolean approved, String text) {
        throwIf(toolCallId == null || toolCallId.isBlank(), "工具调用标识不能为空");
        ToolCall located = toolCallRepository.findById(toolCallId).orElseThrow(ClientException::new);
        ToolCallKind kind = converter.resolveKind(located.getContent());
        // 形态必须先判：它决定走哪条链路，也决定「不可识别 / 无需审批」这两条旧文案。
        throwIf(kind == null, "互动内容不可识别，请刷新后重试");
        // 哪些形态要两阶段审批由处理器注册表回答，入口不再维护第二份清单。
        boolean twoPhase = commands.twoPhase(located);
        throwIf(kind != ToolCallKind.PLAN && kind != ToolCallKind.CHOICE
                        && kind != ToolCallKind.BROWSER_WAIT_USER && !twoPhase,
                "该工具调用无需人工审批，子代理结果会自动回填");
        return twoPhase ? decideApproval(located, approved) : decisionService.decide(located, approved, text);
    }

    /** 两阶段审批：建流 → 交给统一引擎（T1/T2 与恢复全在引擎与策略里）→ 落定回调关流。 */
    private SseEmitter decideApproval(ToolCall located, boolean approved) {
        long conversationId = located.getConversationId();
        return streamTemplate.submit(conversationId, settled -> engine.decide(
                commands.assemble(new DecisionSubmission(conversationId, located, null, null,
                        located.getVersion(), approved ? ToolCallAction.APPROVE : ToolCallAction.REJECT,
                        null, Map.of(), settled)),
                contract));
    }

    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }
}
