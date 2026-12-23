package com.summit.dp.workflow.infrastructure.tools.sub_agent.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 受理回执不代表子任务完成，主理人须按产物和验证记录验收。
 * 返回普通成功结果，避免协作式委派变成阻塞等待。
 *
 * <p>回执是模型消费的结构化 JSON，按项目约定用 record + Jackson 构建（禁手工 {@code Map.put} 拼装），
 * 使键名与类型在同一处声明、可被编译器校验。</p>
 */
@Component
@RequiredArgsConstructor
public class AsyncDelegationResultRenderer {

    /** 受理回执里的运行模式键值。前端 {@code frontend/src/utils/asyncDelegation.ts} 依赖该键识别委派，保留。 */
    private static final String RUNTIME_MODE_ASYNC = "ASYNC";

    private static final String NOTE = "Delegation accepted; the sub-task is not yet finished. Continue independent work and verify actual artifacts and verification records in the workspace; "
            + "delivery notes and emails are not acceptance proof—verify even without email, and re-delegate if usable deliverables are missing.";

    private final ObjectMapper objectMapper;

    /**
     * 构建本地子代理协作式结构化结果。
     *
     * @param subSessionId 目标子会话 id（字符串下发，避免雪花 id 精度丢失）
     * @param agentId      目标 Agent id（数值）
     * @param agentName    目标 Agent 名称
     */
    public ToolExecuteResult render(String subSessionId, Long agentId, String agentName) {
        return serialize(new AcceptanceReceipt(
                RUNTIME_MODE_ASYNC, true, subSessionId, agentId, null, agentName, NOTE));
    }

    /**
     * 构建外部 ACP 子代理协作式结构化结果：与本地共用同一份受理回执契约，
     * 只把目标标识从 {@code agentId} 换为 {@code peerKey}。
     */
    public ToolExecuteResult renderExternal(String subSessionId, String peerKey, String peerName) {
        return serialize(new AcceptanceReceipt(
                RUNTIME_MODE_ASYNC, true, subSessionId, null, peerKey, peerName, NOTE));
    }

    private ToolExecuteResult serialize(AcceptanceReceipt receipt) {
        try {
            return ToolExecuteResult.success(objectMapper.writeValueAsString(receipt));
        } catch (JsonProcessingException e) {
            return ToolExecuteResult.err("Failed to serialize async delegation result: " + e.getMessage());
        }
    }

    /** 受理回执载荷：字段声明即键名与顺序，写读同源。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record AcceptanceReceipt(String runtimeMode, boolean delegated, String subSessionId,
                                     Long agentId, String peerKey, String agentName, String note) {
    }
}
