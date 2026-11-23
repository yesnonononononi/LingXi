package com.summit.dp.workflow.application.chat;

import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.function.Function;

/**
 * 受理脚本：普通发送与重发共用的「冻结 → 事务落库 → 异步启动」三步。
 *
 * <p><b>为什么单独成类</b>：这两条链原先各抄一份，顺序稍有差异就埋一个坑 ——
 * 冻结晚于事务会读到未提交的配置；落库失败不释放运行资格会把会话永久锁死在「执行中」；
 * 启动失败若外抛又会让前端把已提交的受理当成失败重发。</p>
 *
 * <p><b>为什么不用模板方法</b>：两条链的差异只有「事务体是谁」与「回执怎么拼」，
 * 后者留在调用方，前者用函数传进来即可。为一个用例建类层次是负债。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatAcceptanceScript {

    private final RequestPreparer requestPreparer;
    private final PreparedChatExecutor chatExecutor;
    private final SessionExecutionRegistry sessionExecutionRegistry;

    /**
     * 停止意图判定：解析窗口里用户点过停止，这一轮就不该落库。
     *
     * <p><b>为什么在这一层判</b>：普通发送与重发都要判，而它和「释放运行资格」是同一件事的两半 ——
     * 命中就没有执行会来收尾，占位必须当场还回去。放在调用方各写一遍，早晚漏一处。</p>
     *
     * @param context 已取得运行资格的上下文
     * @return true 表示本轮已被停止，占位已释放，调用方不得再落库
     */
    public boolean stopRequestedByUser(RuntimeContext context) {
        Long rootSessionId = context.executionContext().rootSessionId();
        String executionId = context.executionContext().executionId();
        if (!sessionExecutionRegistry.isAdmissionStopped(rootSessionId, executionId)) {
            return false;
        }
        sessionExecutionRegistry.finishRoot(rootSessionId, executionId);
        return true;
    }

    /**
     * 在当前线程的事务边界内执行受理动作。
     *
     * <p>事务注解必须挂在被调用的 bean 上（{@code PreparedChatExecutor#admit} /
     * {@code ConversationRollbackService#rollbackAndAdmit}），本方法只是失败补偿的统一出口。</p>
     *
     * @param context     已取得运行资格的上下文
     * @param transaction 事务体：返回已带 turnId 与执行对象的上下文，或重发回执
     * @return 事务体结果
     */
    public <T> T admit(RuntimeContext context, Function<RuntimeContext, T> transaction) {
        try {
            // 运行配置先独立冻结，受理事务再引用该版本，避免恢复引用未提交的配置。
            requestPreparer.freezeRuntimeConfigurations(context);
            return transaction.apply(context);
        } catch (RuntimeException | LinkageError failure) {
            // 事务体没跑完，运行资格没人释放：不在这里补一次，会话会被单飞永久锁死。
            sessionExecutionRegistry.finishRoot(context.executionContext().rootSessionId(),
                    context.executionContext().executionId());
            throw failure;
        }
    }

    /**
     * 异步启动已受理的执行。
     *
     * <p><b>失败只记日志，绝不外抛</b>：走到这里说明受理事务已提交，轮次、用户消息与执行行
     * 都是库里的既成事实。此时报「受理失败」只会诱导前端重发同一条内容，而那条消息已经在历史里。
     * 启动失败已由启动网关收成执行终态并经事件通道抵达前端。</p>
     *
     * @param committed 已提交的上下文
     */
    public void launch(RuntimeContext committed) {
        try {
            chatExecutor.submitAsync(committed);
        } catch (RuntimeException startFailure) {
            log.error("执行启动失败，已按受理成功处理: executionId={}",
                    committed.executionContext().executionId(), startFailure);
        }
    }
}
