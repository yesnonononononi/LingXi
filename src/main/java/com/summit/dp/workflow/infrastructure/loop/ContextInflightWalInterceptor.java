package com.summit.dp.workflow.infrastructure.loop;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.core.runtime.loop.RoundContextDelta;
import com.summit.dp.session.application.port.SessionContextInflightStore;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 每轮结束根据框架提供的 {@link RoundContextDelta} 增量落盘运行中上下文 WAL：
 * <ul>
 *   <li>常规轮次仅追写本轮新增切片，不做 {@code fsync}、不碰数据库事务；</li>
 *   <li>发生压缩/剪枝/图片窗口裁剪或首次落盘时重写基线；</li>
 *   <li>磁盘文件保留至权威 {@code session_context} 提交后由 {@code ModelContextService} 统一清除，
 *       避免 {@code onRunEnd} 到落库之间的崩溃窗口丢上下文。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContextInflightWalInterceptor implements LoopInterceptor {

    /** 排在 {@code ActiveLoopContextPublisher}（100）与 {@code TurnUsageCheckpointInterceptor}（200）之后。 */
    private static final int ORDER = 250;

    private final SessionContextInflightStore inflightStore;

    /** 按 executionId 记录已落盘的代数与消息游标。 */
    private final Map<String, FlushedCursor> cursors = new ConcurrentHashMap<>();

    private record FlushedCursor(long messagesGeneration, int messageCount) { }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public InterceptorResult onLoopEnd(LoopContext context) {
        Execution execution = context.getLoopMessages().getExecution();
        RoundContextDelta delta = context.getRoundContextDelta();
        if (execution == null || execution.getId() == null || delta == null) {
            return InterceptorResult.NONE;
        }
        List<Message> messages = execution.getMessages();
        if (messages == null || messages.isEmpty()) {
            return InterceptorResult.NONE;
        }
        String executionId = execution.getId();
        try {
            long sessionId = ExecutionIdentity.sessionId(execution);
            FlushedCursor prior = cursors.get(executionId);
            if (prior == null) {
                inflightStore.rewrite(sessionId, executionId, messages);
                cursors.put(executionId, new FlushedCursor(delta.messagesGeneration(), messages.size()));
                return InterceptorResult.NONE;
            }
            if (delta.kind() == RoundContextDelta.Kind.NONE) {
                return InterceptorResult.NONE;
            }
            if (canAppend(delta, prior, messages.size())) {
                List<Message> added = messages.subList(delta.fromIndex(), delta.messageCount());
                boolean appended = inflightStore.append(sessionId, executionId, added);
                if (appended) {
                    cursors.put(executionId, new FlushedCursor(delta.messagesGeneration(), delta.messageCount()));
                    return InterceptorResult.NONE;
                }
            }
            inflightStore.rewrite(sessionId, executionId, messages);
            cursors.put(executionId, new FlushedCursor(delta.messagesGeneration(), messages.size()));
        } catch (RuntimeException failure) {
            // 清除游标让下一轮自动走 rewrite 自愈，绝不让旁路 WAL 异常中断主执行。
            cursors.remove(executionId);
            log.warn("轮末写入运行中上下文 WAL 失败（不影响执行）: executionId={}, error={}",
                    executionId, failure.toString());
        }
        return InterceptorResult.NONE;
    }

    @Override
    public InterceptorResult onRunEnd(Execution execution) {
        if (execution != null && execution.getId() != null) {
            cursors.remove(execution.getId());
        }
        return InterceptorResult.NONE;
    }

    private static boolean canAppend(RoundContextDelta delta, FlushedCursor prior, int currentSize) {
        return delta.kind() == RoundContextDelta.Kind.APPENDED
                && delta.messagesGeneration() == prior.messagesGeneration()
                && delta.fromIndex() == prior.messageCount()
                && delta.fromIndex() < delta.messageCount()
                && delta.messageCount() <= currentSize;
    }
}
