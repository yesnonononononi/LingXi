package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.conversation.event.ExecutionCompleteEvent;
import com.summit.core.runtime.RuntimeListener;
import com.summit.dp.execution.ExecutionEventMetadata;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 监听主会话执行正常收口事件，异步触发旁路记忆沉淀，不阻塞 SSE 与终态通知。
 */
@Slf4j
@Component
public class MemoryDistillationListener implements RuntimeListener {

    private final MemoryDistillationService distillationService;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "memory-distill-worker");
        thread.setDaemon(true);
        return thread;
    });

    public MemoryDistillationListener(MemoryDistillationService distillationService) {
        this.distillationService = distillationService;
    }

    @Override
    public int order() {
        return Ordered.LOWEST_PRECEDENCE - 100;
    }

    @Override
    public void onExecutionCompleted(ExecutionCompleteEvent event) {
        if (event == null || event.executionId() == null) {
            return;
        }
        Long sessionId = ExecutionEventMetadata.sessionId(event.eventMetaData());
        Long rootSessionId = ExecutionEventMetadata.parseRootSessionId(event.eventMetaData());
        // 只对根会话正常收口触发旁路沉淀，跳过子 Agent 委派执行。
        if (sessionId == null || (rootSessionId != null && !Objects.equals(sessionId, rootSessionId))) {
            log.debug("记忆沉淀跳过：非根会话收口 executionId={}, sessionId={}, rootSessionId={}",
                    event.executionId(), sessionId, rootSessionId);
            return;
        }
        String executionId = event.executionId();
        log.debug("记忆沉淀入队 executionId={}, sessionId={}", executionId, sessionId);
        executor.execute(() -> distillationService.distill(executionId, sessionId));
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
