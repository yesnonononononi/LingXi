package com.summit.dp.workflow.application.lifecycle;

import com.summit.core.conversation.message.Message;
import com.summit.dp.execution.domain.model.Execution;
import com.summit.dp.session.application.port.SessionContextInflightStore;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.ToolCallPairing;
import com.summit.dp.workflow.infrastructure.lifecycle.ContextRecoveringFailureObserver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 进程崩溃重启后的运行中上下文合入服务：把本次被收尸的孤儿执行遗留的
 * {@code inflight-<executionId>.jsonl} 修剪并合入权威 {@code session_context}。
 *
 * <p><b>为什么只合入本次孤儿执行</b>：磁盘上可能遗留未清理的旧文件，
 * 若不以数据库内仍处于 {@code CREATED/RUNNING} 的孤儿为权威，可能把更早之前的旧上下文
 * 倒灌覆盖掉已提交的新上下文。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InflightContextRecoveryService {

    private final SessionContextInflightStore inflightStore;
    private final ModelContextService modelContextService;

    /**
     * 对本次启动发现的孤儿执行逐会话合入运行中 WAL。
     *
     * @param orphans {@code markOrphanRunsFailed()} 之前采集的 CREATED / RUNNING 执行摘要
     * @return 实际成功合入 {@code session_context} 的会话数
     */
    public int recover(List<Execution> orphans) {
        if (orphans == null || orphans.isEmpty()) {
            return 0;
        }
        Map<Long, Long> latestOrphanBySession = new LinkedHashMap<>();
        for (Execution orphan : orphans) {
            if (orphan == null || orphan.getId() == null || orphan.getSessionId() == null) {
                continue;
            }
            latestOrphanBySession.merge(orphan.getSessionId(), orphan.getId(), Math::max);
        }
        int recoveredSessions = 0;
        for (Map.Entry<Long, Long> entry : latestOrphanBySession.entrySet()) {
            long sessionId = entry.getKey();
            String executionId = Long.toString(entry.getValue());
            try {
                if (recoverOne(sessionId, executionId)) {
                    recoveredSessions++;
                }
            } catch (RuntimeException failure) {
                log.error("崩溃运行上下文合入失败，跳过本会话继续启动: sessionId={}, executionId={}, error={}",
                        sessionId, executionId, failure.toString(), failure);
            }
        }
        return recoveredSessions;
    }

    private boolean recoverOne(long sessionId, String executionId) {
        Optional<List<Message>> raw = inflightStore.readTolerant(sessionId, executionId);
        if (raw.isEmpty()) {
            inflightStore.delete(sessionId, executionId);
            return false;
        }
        List<Message> usable = ToolCallPairing.trimmedToPairing(raw.get());
        if (usable.isEmpty()) {
            inflightStore.delete(sessionId, executionId);
            return false;
        }
        List<Message> recovered = new ArrayList<>(usable);
        Message tail = recovered.get(recovered.size() - 1);
        if (!ContextRecoveringFailureObserver.INTERRUPTION_NOTE.equals(tail.text())) {
            recovered.add(ContextRecoveringFailureObserver.interruptionNotice());
        }
        modelContextService.replace(sessionId, recovered);
        // 即使单测里传入的 ModelContextService 未装配 inflightStore，也确保本条 WAL 不留残余。
        inflightStore.delete(sessionId, executionId);
        log.info("崩溃运行上下文已合入模型上下文: sessionId={}, executionId={}, messageCount={}",
                sessionId, executionId, recovered.size());
        return true;
    }
}
