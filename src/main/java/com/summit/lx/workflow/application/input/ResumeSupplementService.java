package com.summit.lx.workflow.application.input;

import cn.hutool.core.util.IdUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.execution.application.port.ExecutionActivity;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.session.domain.repo.MessageRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.turn.domain.model.ChatTurn;
import com.summit.lx.workflow.application.lifecycle.ResumeAcceptancePort;
import com.summit.lx.workflow.application.lifecycle.ResumeTriggerType;
import com.summit.lx.workflow.application.lifecycle.UnresolvedToolSuspensionGate;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** 补充先与恢复请求一起提交；模型调用不占用受理锁。 */
@Service
@RequiredArgsConstructor
public class ResumeSupplementService {
    private final ChatTurnService turns;
    private final MessageRepository messages;
    private final ObjectProvider<ExecutionRepository> executions;
    private final ObjectProvider<ExecutionActivity> activity;
    private final UnresolvedToolSuspensionGate unresolvedToolGate;
    private final ResumeAcceptancePort resumeAcceptance;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    /** 检查点之外的脏版本事实：让拦截器能证明「没有新补充」从而零查库。 */
    private final ResumeSupplementVersionRegistry supplementVersions;

    public String accept(Long sessionId, ResumeSupplementCommand command) {
        throwIf(sessionId == null || sessionId <= 0, "会话标识不合法");
        throwIf(command == null || command.turnId() == null || command.turnId() <= 0, "请先同步当前轮次后再补充要求");
        throwIf(command.requestId() == null || !command.requestId().matches("[a-zA-Z0-9-]{16,64}"), "补充请求标识不合法");
        throwIf(command.input() == null || command.input().isBlank(), "补充要求不能为空");
        String input = command.input().trim();
        throwIf(input.length() > SessionMessage.MAX_SUPPLEMENT_LENGTH, "补充要求不能超过 20000 字");
        ChatTurn turn = turns.findByIds(List.of(command.turnId())).get(command.turnId());
        throwIf(turn == null || !sessionId.equals(turn.getSessionId()) || turn.getExecutionId() == null,
                "补充要求对应的轮次不存在或不属于当前会话");
        String executionId = String.valueOf(turn.getExecutionId());

        // 与框架登记共用门闩，事务提交后才允许自动恢复取得控制槽位。
        synchronized (ExecutionCoordination.monitor(executionId)) {
            return transactions.execute(status -> {
                messages.lockSessionForAppend(sessionId);
                SessionMessage existing = messages.findByResumeRequestId(sessionId, command.requestId()).orElse(null);
                String content;
                try {
                    content = json.writeValueAsString(UserMessageEntity.from(input));
                } catch (JsonProcessingException error) {
                    throw new ClientException("保存补充要求失败，请重试");
                }
                if (existing != null) {
                    throwIf(!Objects.equals(existing.getTurnId(), command.turnId()) || !content.equals(existing.getText()),
                            "同一补充请求不能修改内容或轮次，请重新提交");
                    return String.valueOf(existing.getId());
                }

                Execution execution = executions.getObject().findById(executionId).orElseThrow(ClientException::new);
                throwIf(ExecutionIdentity.sessionId(execution) != sessionId, "执行不属于当前会话");
                throwIf(activity.getObject().isActive(executionId) || execution.getExecutionState() != ExecutionState.SUSPENDED,
                        "主会话已恢复或结束，补充要求尚未提交，输入内容已保留");
                throwIf(unresolvedToolGate.hasUnresolvedSlot(turn.getExecutionId()), "请先处理待审批或待回答的卡片");
                SessionMessage message = SessionMessage.builder().id(IdUtil.getSnowflakeNextId())
                        .sessionId(sessionId).turnId(command.turnId()).type(SessionMessageType.USER)
                        .resumeRequestId(command.requestId()).text(content).createTime(Instant.now()).build();
                messages.appendAll(sessionId, sessionId, List.of(message));
                // 提交成功即意味着「该执行至少多了这一条补充」：把脏版本记到检查点之外，
                // 拦截器据此判断「需不需要查库」。事务还没提交就记早一点只会多查一次库，
                // 绝不会少查，所以这里放在提交前也安全；但按纪律仍在提交后记。
                noteAppendedAfterCommit(turn.getExecutionId(), message.getId());
                // 补充要求是「人要求继续」，按人工来源唤醒：自动轮次上限不得吞掉人的补充；
                // 它同时就是人来撤销暂停 —— 界面上「发送」这个动作的语义就是「附带内容接着跑」，
                // 补了内容却让执行纹丝不动，用户只会看到输入被清空而不知道为什么。
                resumeAcceptance.accept(turn.getExecutionId(), ResumeTriggerType.USER_SUPPLEMENT);
                return String.valueOf(message.getId());
            });
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    /**
     * 补充提交成功后把脏版本记到进程内：拦截器据此判断「需不需要查库」。
     *
     * <p>挂到 {@code afterCommit} 而不是提交前：提交前记会让回滚后的执行也显示「有新补充」，
     * 虽然只是多查一次库，但账要与库内事实一致。</p>
     */
    private void noteAppendedAfterCommit(long executionId, long supplementMessageId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    supplementVersions.noteAppended(executionId, supplementMessageId);
                }
            });
            return;
        }
        supplementVersions.noteAppended(executionId, supplementMessageId);
    }
}
