package com.summit.dp.workflow.infrastructure.goal;

import com.summit.core.agent.Execution;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 每轮把目标补回模型上下文。
 *
 * <p>选在业务注料最前段（-610，紧随清单提醒 -600）：模型读到的顺序是「目标 → 清单 → 其他输入」。
 * 注入失败必须整轮失败——吞掉等于让目标静默消失，模型照着旧目标跑完这一轮。</p>
 */
@Component
@RequiredArgsConstructor
public class GoalAnchorInterceptor implements LoopInterceptor {

    private final GoalAnchorInjector injector;

    @Override
    public int order() {
        return -610;
    }

    @Override
    public boolean catchErr() {
        return false;
    }

    @Override
    public InterceptorResult onBeforeModelInvoke(LoopContext context) {
        Execution execution = context.getLoopMessages().getExecution();
        if (execution == null) {
            return InterceptorResult.NONE;
        }
        injector.injectIfNeeded(context, execution);
        return InterceptorResult.NONE;
    }
}
