package com.summit.lx.workflow.application.lifecycle;

import com.summit.core.conversation.message.Message;
import com.summit.lx.execution.domain.model.Execution;
import com.summit.lx.session.application.port.SessionContextInflightStore;
import com.summit.lx.session.application.service.InterruptionNotice;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.application.service.ToolCallPairing;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 进程崩溃重启后的运行中上下文合入服务：把本次被收尸的孤儿执行遗留的
 * {@code inflight-<executionId>.jsonl} 修剪并合入权威 {@code session_context}。
 *
 * <p><b>为什么只合入本次孤儿执行</b>：磁盘上可能遗留未清理的旧文件，
 * 若不以数据库内仍处于 {@code CREATED/RUNNING} 的孤儿为权威，可能把更早之前的旧上下文
 * 倒灌覆盖掉已提交的新上下文。同一会话多个孤儿时取 id 最大的那条（执行 id 单调递增，最大即最后一次）。</p>
 *
 * <p><b>WAL 的清理责任只有两处</b>：合入成功交给 {@link ModelContextService}（权威上下文提交后
 * 清掉该会话全部运行中 WAL）；没有可用内容则在启动期就地弃掉 —— 此刻该会话没有活着的执行，
 * 盘上所有 WAL 都已是死数据。</p>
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
        List<Message> usable = inflightStore.readTolerant(sessionId, executionId)
                .map(ToolCallPairing::trimmedToPairing)
                .orElse(List.of());
        if (usable.isEmpty()) {
            inflightStore.deleteAllForSession(sessionId);
            return false;
        }
        List<Message> recovered = new ArrayList<>(usable);
        Message tail = recovered.get(recovered.size() - 1);
        if (!InterruptionNotice.TEXT.equals(tail.text())) {
            recovered.add(InterruptionNotice.notice());
        }
        modelContextService.replace(sessionId, recovered);
        log.info("崩溃运行上下文已合入模型上下文: sessionId={}, executionId={}, messageCount={}",
                sessionId, executionId, recovered.size());
        return true;
    }
}
