package com.summit.dp.workflow.infrastructure.tools.checklist;

import com.summit.core.agent.Execution;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 每轮模型调用前把清单变更通知补进上下文，让模型始终看得到当前进度。
 *
 * <p>只做上下文维护，不参与收尾判定：注入是「让模型知道」，催续轮是「逼模型表态」，
 * 两件事的生命周期与失败后果都不同，混在一个拦截器里会导致关掉提醒时连上下文一起丢。</p>
 *
 * <p>order {@code -600} 与目标注料（{@code GoalAnchorInterceptor}，-610）相邻：
 * 模型读到的顺序是「目标 → 清单 → 其他输入」。{@code catchErr() = false}：
 * 注入失败必须上抛，吞掉等于让模型照着一份过期进度干活。</p>
 */
@Component
@RequiredArgsConstructor
public class ChecklistContextInterceptor implements LoopInterceptor {

    private final ChecklistContextInjector contextInjector;

    @Override
    public int order() {
        return -600;
    }

    @Override
    public boolean catchErr() {
        return false;
    }

    @Override
    public InterceptorResult onBeforeModelInvoke(LoopContext context) {
        Execution execution = context.getLoopMessages().getExecution();
        if (execution == null || !ChecklistToolSupport.canMaintain(execution)) {
            return InterceptorResult.NONE;
        }
        contextInjector.injectIfNeeded(context, execution);
        return InterceptorResult.NONE;
    }
}
