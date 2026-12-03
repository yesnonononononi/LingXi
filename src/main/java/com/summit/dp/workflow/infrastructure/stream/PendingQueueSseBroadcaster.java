package com.summit.dp.workflow.infrastructure.stream;

import com.summit.dp.workflow.application.pending.PendingQueueChanged;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 待发送队列变化的 SSE 桥：应用事件 → 命名业务事件 {@value #EVENT_NAME}。
 *
 * <p><b>为什么业务侧只发应用事件</b>：{@code PendingTaskService} 不该知道传输层。
 * 进程内的 {@link PendingQueueChanged} 由本类转成 SSE 帧，事件语义与投递通道解耦。</p>
 *
 * <p><b>为什么投递必须换线程</b>：队列的写方法都在 {@code synchronized} 里发事件，
 * 同步写 socket 等于把网络 IO 带进临界区 —— 一条卡住的流会拖住整个会话的入队与派发。
 * 因此监听器立刻返回，真正的推送交给虚拟线程。</p>
 *
 * <p><b>为什么是 AFTER_COMMIT + fallbackExecution</b>：提交前通知，前端回查会读到旧快照，
 * 事件就白发了；而队列方法没有统一的外层事务，只写 AFTER_COMMIT 会让事件在无事务时静默丢失。</p>
 *
 * <p>与 {@code BackgroundTaskBroadcaster} 同口径：事件只通知界面回查，推送失败不改变业务结果。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PendingQueueSseBroadcaster {

    /** 前端按这个事件名拦下并触发队列回查（见 {@code sessionEventStream}）。 */
    public static final String EVENT_NAME = "PENDING_QUEUE_CHANGED";

    private final AgentEventPublisher publisher;
    private final ExecutorService sender = Executors.newVirtualThreadPerTaskExecutor();

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onChanged(PendingQueueChanged event) {
        sender.execute(() -> publish(event));
    }

    private void publish(PendingQueueChanged event) {
        try {
            publisher.publishBusiness(event.sessionId(), EVENT_NAME, new QueueChanged(Long.toString(event.sessionId())));
        } catch (RuntimeException failure) {
            log.warn("推送待发送队列变化失败: sessionId={}, reason={}", event.sessionId(), failure.toString());
        }
    }

    @PreDestroy
    void close() {
        sender.shutdownNow();
    }

    /**
     * 事件载荷：会话 id 以字符串下发。
     *
     * <p>会话 id 是雪花 ID，JS 数字精度装不下，前端一切 id 校验都按字符串正则做；
     * 下发数字会让「事件被忽略」变成几乎查不出来的静默失败。</p>
     */
    public record QueueChanged(String sessionId) {
    }
}
