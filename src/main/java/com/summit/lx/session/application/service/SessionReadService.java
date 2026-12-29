package com.summit.lx.session.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.execution.application.service.SessionExecutionStateChanged;
import com.summit.lx.session.domain.exception.SessionNoFoundException;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.SessionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** 已读与状态迁移共用行锁，广播版本跟随会话递增。 */
@Service
@RequiredArgsConstructor
public class SessionReadService {
    private final SessionRepository repository;
    private final SessionService sessionService;
    private final ApplicationEventPublisher events;

    @Transactional
    public Result<SessionVO> read(Long sessionId, Long expectedVersion) {
        throwIf(sessionId == null, "会话ID不能为空");

        // 通过条件更新维护已读状态，避免旧读取覆盖并发到达的新消息。
        if (repository.markReadIfUnread(sessionId, expectedVersion)) {
            events.publishEvent(new SessionReadUpdated(sessionId));
        }

        return sessionService.findById(sessionId);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onExecutionStateChanged(SessionExecutionStateChanged event) {
        // 会话可在执行途中删除，渲染投影不能阻止剩余检查点收尾。
        repository.lockById(event.sessionId()).ifPresent(session -> {
            session.changeRead(false);
            repository.updateRead(session);
            // 只登记已读状态：视图装配要读 JSON 配置并推送 SSE，放到提交后执行，不拖长状态迁移事务。
            events.publishEvent(new SessionReadUpdated(session.getId()));
        });
    }

    /** 事务提交后装配会话视图并广播；提交后的装配失败不得影响已落库的状态迁移。 */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSessionReadUpdated(SessionReadUpdated event) {
        try {
            events.publishEvent(new SessionStateChanged(sessionService.findById(event.sessionId()).getData()));
        } catch (SessionNoFoundException ignored) {
            // 会话在提交与广播间隙被删除时，无需再推送状态帧。
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    /** 已读状态已落库的内部信号，用于把视图装配推迟到提交之后。 */
    public record SessionReadUpdated(long sessionId) {
    }
}
