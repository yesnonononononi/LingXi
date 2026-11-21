package com.summit.dp.workflow.infrastructure.goal;

import com.summit.core.agent.Execution;
import com.summit.core.compact.ContextAttachmentProvider;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.dp.goal.application.GoalService;
import com.summit.dp.goal.application.GoalText;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.Serializable;
import java.util.Optional;

/**
 * 压缩保命通道：目标不进消息历史，压缩后靠这里原样复制回来。
 *
 * <p>与每轮注入的分工：注入保证普通轮次看得见，这里保证压缩/重建之后仍然看得见。
 * 少了这条，第一次压缩就会把目标整段抹掉（重建只保留第一条 system 消息）。</p>
 */
@Component
@RequiredArgsConstructor
public class GoalContextAttachmentProvider implements ContextAttachmentProvider {

    private final ExecutionRepository executions;
    private final GoalService goals;

    /** 早于计划（-800）与清单（-700）：约束由外到内，目标最先让模型看见。 */
    @Override
    public int order() {
        return -810;
    }

    /** 执行不存在等同于「没有目标」：附件只做补充，不能因为一次读不到而拖垮主链路。 */
    @Override
    public Optional<String> attachment(Serializable executionId) {
        if (executionId == null) {
            return Optional.empty();
        }
        Execution execution = executions.findById(executionId.toString()).orElse(null);
        if (execution == null) {
            return Optional.empty();
        }
        return goals.findActive(ExecutionIdentity.sessionId(execution)).map(GoalText::render);
    }
}
