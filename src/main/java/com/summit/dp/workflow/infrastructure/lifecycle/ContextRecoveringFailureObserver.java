package com.summit.dp.workflow.infrastructure.lifecycle;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionFailureObserver;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** 执行失败后保留已受理输入，下一轮上下文不能丢失用户请求。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContextRecoveringFailureObserver implements ExecutionFailureObserver {

    /** 统一的中断恢复提示文案：既用于运行异常兜底，也用于进程崩溃重启合入。 */
    public static final String INTERRUPTION_NOTE =
            "[System Notice] The previous execution was interrupted before completion; "
                    + "all progress and tool work above are preserved.";

    /**
     * 构造带 {@code pendingCompaction} 标记的中断提示用户消息，避免中途插入 {@code system}
     * 角色导致 Anthropic 重排/缓存失效、或 OpenAI 兼容网关拒收。
     */
    public static UserMessageEntity interruptionNotice() {
        return UserMessageEntity.from(INTERRUPTION_NOTE).markPendingCompaction();
    }

    private final ModelContextService modelContextService;

    @Override
    public void onFailure(Execution execution, Exception cause) {
        try {
            long sessionId = ExecutionIdentity.sessionId(execution);
            List<Message> messages = execution.getMessages();

            if (messages == null || messages.isEmpty()) {
                log.warn("【chat】execution failed before any message was produced, nothing to recover, "
                        + "sessionId={}, executionId={}", sessionId, execution.getId());
                return;
            }
            List<Message> recovered = new ArrayList<>(messages);
            recovered.add(interruptionNotice());
            modelContextService.replace(sessionId, recovered);

            log.warn("【chat】execution failed, recovered {} message(s) into model context, "
                            + "sessionId={}, executionId={}, cause={}",

                    recovered.size(), sessionId, execution.getId(), cause.toString());
        } catch (Exception recoveryError) {
            log.warn("【chat】failed to recover model context after execution failure, executionId={}, cause={}",
                    execution.getId(), recoveryError.toString());
        }
    }
}
