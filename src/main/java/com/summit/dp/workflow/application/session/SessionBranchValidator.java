package com.summit.dp.workflow.application.session;

import com.summit.dp.execution.application.service.ExecutionLocator;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** 会话分叉的前置校验：目标会话可复制，且此刻没有执行在跑。 */
@Component
@RequiredArgsConstructor
public class SessionBranchValidator {

    private final SessionAggregateService sessionAggregateService;
    private final ExecutionLocator executionLocator;

    /**
     * 校验并返回待分叉的源会话。
     *
     * <p><b>为什么必须等执行结束</b>：分叉要整组复制轮次、消息与工具卡片，而运行中的执行
     * 会持续往这些表追加行；边跑边复制得到的是半轮历史，新会话会停在一个永远补不上的状态。</p>
     *
     * @throws ClientException 会话不存在、是子会话，或仍有未结束的执行
     */
    public Session validate(Long sessionId, Long turnId) {
        throwIf(sessionId == null, "会话ID不能为空");
        throwIf(turnId == null, "分叉轮次不能为空");
        Session session = sessionAggregateService.requireOwned(sessionId);
        // 子会话是子 Agent 的派生工作区，它的历史由主理人的委派关系解释；单独分叉出来没有意义。
        throwIf(session.isSubSession(), "子会话不支持分叉");
        List<String> unfinished = executionLocator.activeExecutionIds(sessionId);
        throwIf(!unfinished.isEmpty(), "会话仍有未结束的执行，请先停止或恢复后再分叉");
        return session;
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
