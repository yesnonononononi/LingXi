package com.summit.lx.workflow.infrastructure.listener.toolcall;

import com.summit.core.conversation.event.ToolCallEndEvent;
import com.summit.core.conversation.event.ToolCallStartEvent;
import com.summit.core.runtime.RuntimeListener;
import com.summit.core.tool.ToolCallStatus;
import com.summit.lx.toolcall.application.service.ToolCallRegistrar;
import com.summit.lx.toolcall.domain.model.ToolCallKeys;
import com.summit.lx.toolcall.domain.model.ToolCallOutcome;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 框架 {@code RuntimeListener} 的可观测挂载点：把**所有普通工具**（{@code EXECUTE}）的
 * 开始 / 结束 / 结果 / 状态落到 {@code tool_call} 表。
 *
 * <p><b>为什么挂在这里：</b>{@code DefaultToolExecutionManager} 在 {@code invokeTool} 之前回调
 * {@link #onToolCall}、在 {@code publishEndEvent} 回调 {@link #onToolCallOutput}，后者携带
 * {@code requestId}（call id）/ {@code executionId} / {@code toolName} / {@code args} / {@code output} /
 * {@code resultStatus}。业务侧的 {@code LoopInterceptor} 只有前置钩子、拿不到结果，
 * 因此这是唯一能在业务侧观测工具**结果**的框架挂载路径。</p>
 *
 * <p><b>PROMISE 工具不在此收尾：</b>{@code create_plan} / {@code require_choice} / 命令审批
 * 的 {@code resultStatus} 为 {@code PROMISED}（或根本无 {@code STARTED}），其状态一律由
 * {@code ToolCallService.decide} 收尾；本监听器对 {@code PROMISED} 显式忽略。</p>
 */
@Component
@RequiredArgsConstructor
public class ToolCallExecutionListener implements RuntimeListener {

    private final ToolCallRegistrar registrar;

    @Override
    public int order() {
        return 0;
    }

    @Override
    public void onToolCall(ToolCallStartEvent event) {
        registrar.markExecuteStarted(event.getRequestId(), numericId(event.getExecutionId()),
                event.getToolName(), event.getArgs(), resolveToolMeta(event.getMetaData()));
    }

    @Override
    public void onToolCallOutput(ToolCallEndEvent event) {
        if (event.resultStatus() == ToolCallStatus.PROMISED) {
            return;   // PROMISE 的结论交给 decide 端点收尾
        }
        ToolCallOutcome outcome = ToolCallOutcome.fromFrameworkStatus(event.resultStatus());
        registrar.completeExecute(event.getRequestId(), numericId(event.getExecutionId()),
                event.getToolName(), event.getArgs(), event.getOutput(), outcome,
                resolveToolMeta(event.getMetaData()));
    }

    /**
     * 从工具结束事件元数据里挑出「工具自报的结构化摘要」：{@link ToolCallKeys#TOOL_META_KEYS}
     * 中值为 {@code Map} 的键（目前是 {@code fileEdit} 与 {@code commandOutput}）。
     *
     * <p><b>不能整体落库</b>：同一份元数据里还夹着 {@code sessionId} / {@code turnId} /
     * {@code historyRevision} 等执行归属键，整体写进 {@code meta_data} 等于把归属信息塞进展示载荷。</p>
     *
     * @param metaData 工具结束事件元数据；可为 {@code null}
     * @return 工具自报摘要子集；没有任何一项时返回 {@code null}（登记器据此沿用原元数据）
     */
    private static Map<String, Object> resolveToolMeta(Map<String, Object> metaData) {
        if (metaData == null || metaData.isEmpty()) {
            return null;
        }
        Map<String, Object> toolMeta = new LinkedHashMap<>();
        for (String key : ToolCallKeys.TOOL_META_KEYS) {
            Object value = metaData.get(key);
            if (value instanceof Map<?, ?>) {
                toolMeta.put(key, value);
            }
        }
        return toolMeta.isEmpty() ? null : toolMeta;
    }

    /** 执行 id 解析失败返回 {@code -1}（登记器据此降级跳过，不抛异常拖垮主流程）。 */
    private static long numericId(String executionId) {
        try {
            return Long.parseLong(executionId);
        } catch (NumberFormatException e) {
            return -1L;
        }
    }
}
