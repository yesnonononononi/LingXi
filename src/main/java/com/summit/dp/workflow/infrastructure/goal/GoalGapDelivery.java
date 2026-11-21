package com.summit.dp.workflow.infrastructure.goal;

import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.dp.goal.application.GoalText;
import com.summit.dp.goal.application.GoalVerdict;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 判定失败后续轮：先把缺口追加进上下文，再由拦截器返回续轮。
 *
 * <p>顺序不能反：追加失败必须抛出，绝不能消费掉一轮预算却静默完成。
 * 这里不保存执行——缺口正文的权威事实在目标表里，崩溃后由下一轮重新注入。</p>
 */
@Component
public class GoalGapDelivery {

    public void append(LoopContext context, GoalVerdict verdict) {
        String text = GoalText.renderGap(verdict);
        // 用户消息而非系统消息：重建只保留第一条 system，其余压缩后全部丢失。
        context.appendMessage(List.of(UserMessageEntity.from(text).markPendingCompaction()));
    }
}
