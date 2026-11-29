package com.summit.dp.workflow.infrastructure.loop;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.dp.session.application.service.ActiveLoopContextRegistry;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 把每个已提交轮次的模型上下文发布到内存，供「复制上下文起跑」的功能（侧栏聊天）读到运行中的最新视图。
 *
 * <p><b>只发布，不落盘</b>：这是纯内存动作（一次列表结构拷贝），不进主循环的 IO 路径。检查点的落点策略
 * 与本类无关，别把两者混在一起。</p>
 *
 * <p><b>轮末是唯一正确时刻</b>：工具结果已经回填，{@code tool_call} 配对才可能齐全。消费方仍按
 * {@code ToolCallPairing} 修剪，判据只有一份。</p>
 *
 * <p><b>失败语义取默认值（{@code catchErr() = true}）</b>：旁路功能取不到快照只会回落到已提交上下文，
 * 绝不能因为发布失败把一次执行判为失败。</p>
 */
@Component
@RequiredArgsConstructor
public class ActiveLoopContextPublisher implements LoopInterceptor {

    private final ActiveLoopContextRegistry contexts;

    /**
     * 取正值：{@code onLoopEnd} 阶段的业务拦截器都在负值区间（-750 ~ -100），
     * 排到它们之后发布，拿到的是这一轮最终形态的上下文。
     */
    @Override
    public int order() {
        return 100;
    }

    @Override
    public InterceptorResult onLoopEnd(LoopContext context) {
        Execution execution = context.getLoopMessages().getExecution();
        if (execution == null) {
            return InterceptorResult.NONE;
        }
        List<Message> messages = execution.getMessages();
        contexts.publish(ExecutionIdentity.sessionId(execution), execution.getId(),
                context.loopCount(), messages);
        return InterceptorResult.NONE;
    }

    /**
     * 执行收尾（完成/取消/失败）即撤销发布：此后 {@code session_context} 是唯一真源。
     *
     * <p>挂起不走这里（框架只在终态回调），由注册表按「执行已不活跃」惰性清理。</p>
     */
    @Override
    public InterceptorResult onRunEnd(Execution execution) {
        contexts.evict(ExecutionIdentity.sessionId(execution), execution.getId());
        return InterceptorResult.NONE;
    }
}
