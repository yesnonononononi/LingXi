package com.summit.lx.toolcall.application.service.impl;

import com.summit.lx.execution.application.service.ExecutionLocator;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.toolcall.application.command.ToolCallRegisterCommand;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.application.service.ToolCallRegistrar;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallOutcome;
import com.summit.lx.toolcall.domain.model.ToolCallStatus;
import com.summit.lx.toolcall.domain.model.ToolCallType;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import com.summit.lx.tools.application.port.ToolCatalog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 登记时只建立准备槽位；重复登记不得覆盖已开放或已处理的互动。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolCallRegistrarImpl implements ToolCallRegistrar {

    /**
     * 执行体内自行登记 PROMISE 的互动工具：它们在 START 时不得先落一行 EXECUTE 占位，
     * 否则会在「已占位」与「待决卡片」之间出现形态切换。
     */
    private static final Set<String> PROMISE_TOOLS =
            Set.of(ToolCatalog.CREATE_PLAN, ToolCatalog.REQUIRE_CHOICE);

    private final ToolCallRepository toolCallRepository;
    private final ToolCallConverter converter;
    private final ExecutionLocator executionLocator;

    @Override
    @Transactional
    public String registerPromise(ToolCallRegisterCommand cmd) {
        throwIf(cmd == null || cmd.toolCallId() == null || cmd.toolCallId().isBlank(), "工具调用标识不能为空");
        String title = ToolCall.buildTitleSummary(cmd.title());
        ToolCall existing = toolCallRepository.findById(cmd.toolCallId()).orElse(null);
        if (existing == null) {
            ToolCall created = ToolCall.builder()
                    .id(cmd.toolCallId())
                    .conversationId(cmd.conversationId())
                    .executionId(cmd.executionId())
                    .toolName(cmd.toolName())
                    .type(ToolCallType.PROMISE)
                    .status(ToolCallStatus.PREPARING)
                    .title(title)
                    .content(cmd.content())
                    .rawInput(cmd.rawInput())
                    .metaData(converter.executionMeta(cmd.executionId(), cmd.toolName()))
                    .createdAt(Instant.now())
                    .updatedAt(Instant.now())
                    .build();
            toolCallRepository.save(created);
        } else {
            throwIf(!Objects.equals(existing.getConversationId(), cmd.conversationId())
                    || !Objects.equals(existing.getExecutionId(), cmd.executionId())
                    || !Objects.equals(existing.getToolName(), cmd.toolName()), "工具调用归属不一致，不能重复登记");
            if (existing.getType() == ToolCallType.PROMISE) {
                throwIf(!Objects.equals(existing.getContent(), cmd.content())
                        || !Objects.equals(existing.getRawInput(), cmd.rawInput()), "工具调用已登记，不能覆盖原互动内容");
                return cmd.toolCallId();
            }
            if (existing.isCompleted()) return cmd.toolCallId();
            // 到这里只可能是已有 PROMISE 行（上方分支已返回），或异常的同 id EXECUTE 行：
            // 互动工具在 START 时不落占位、审批策略又在 START 之前就返回 promise，
            // 因此普通执行行与互动登记不再共享同一 call id；真撞上就直接失败，不做隐式重分类。
            throw new IllegalStateException("工具调用已登记为普通执行，不能登记为互动: " + cmd.toolCallId());
        }
        return cmd.toolCallId();
    }

    @Override
    @Transactional
    public void markExecuteStarted(String toolCallId, long executionId, String toolName, String argsJson) {
        markExecuteStarted(toolCallId, executionId, toolName, argsJson, null);
    }

    @Override
    @Transactional
    public void markExecuteStarted(String toolCallId, long executionId, String toolName, String argsJson,
                                   Map<String, Object> toolMetaData) {
        if (toolCallId == null || toolCallId.isBlank()) {
            return;
        }
        if (PROMISE_TOOLS.contains(toolName)) {
            return;   // 互动工具自己登记 PROMISE 行，START 事件不先落 EXECUTE 占位
        }
        if (toolCallRepository.existsById(toolCallId)) {
            return;   // 已存在（含 PROMISE 升级行）→ no-op
        }
        Long conversationId = resolveConversationId(executionId);
        if (conversationId == null) {
            log.warn("登记执行开始失败，无法定位会话，跳过: toolCallId={}, executionId={}",
                    toolCallId, executionId);
            return;
        }
        ToolCall started = ToolCall.builder()
                .id(toolCallId)
                .conversationId(conversationId)
                .executionId(executionId)
                .toolName(toolName)
                .type(ToolCallType.EXECUTE)
                .status(ToolCallStatus.IN_PROGRESS)
                .rawInput(converter.rawInput(argsJson))
                .metaData(converter.executionMeta(executionId, toolName, toolMetaData))
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        toolCallRepository.save(started);
    }

    @Override
    @Transactional
    public void completeExecute(String toolCallId, long executionId, String toolName, String argsJson,
                                String output, ToolCallOutcome outcome, Map<String, Object> toolMetaData) {
        if (toolCallId == null || toolCallId.isBlank()) {
            return;
        }
        String rawOutput = converter.executeOutcome(outcome, output);
        String metaData = converter.executionMeta(executionId, toolName, toolMetaData);
        ToolCall existing = toolCallRepository.findById(toolCallId).orElse(null);
        if (existing == null) {
            // 兜底：无占位行（如框架 REJECTED/超时且未发 START）时补一条 completed。
            Long conversationId = resolveConversationId(executionId);
            if (conversationId == null) {
                log.warn("登记执行结束失败，无法定位会话，跳过: toolCallId={}, executionId={}",
                        toolCallId, executionId);
                return;
            }
            ToolCall fallback = ToolCall.builder()
                    .id(toolCallId)
                    .conversationId(conversationId)
                    .executionId(executionId)
                    .toolName(toolName)
                    .type(ToolCallType.EXECUTE)
                    .status(ToolCallStatus.COMPLETED)
                    .rawInput(converter.rawInput(argsJson))
                    .rawOutput(rawOutput)
                    .metaData(metaData)
                    .createdAt(Instant.now())
                    .updatedAt(Instant.now())
                    .build();
            toolCallRepository.save(fallback);
            return;
        }
        if (existing.getType() == ToolCallType.PROMISE) {
            return;   // PROMISE 的结论交给 decide 端点收尾
        }
        if (existing.isCompleted()) {
            return;   // 终态幂等
        }
        existing.complete(rawOutput, metaData);
        toolCallRepository.updateById(existing);
    }

    /** 纯仓储回查会话 id；解析失败返回 {@code null}（降级，不抛异常）。 */
    private Long resolveConversationId(long executionId) {
        try {
            return executionLocator.sessionId(String.valueOf(executionId));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
