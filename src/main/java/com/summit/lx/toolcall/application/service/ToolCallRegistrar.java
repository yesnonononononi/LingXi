package com.summit.lx.toolcall.application.service;

import com.summit.lx.toolcall.application.command.ToolCallRegisterCommand;
import com.summit.lx.toolcall.domain.model.ToolCallOutcome;

import java.util.Map;

/**
 * 唯一写入登记器：{@code tool_call} 表**只由它写入**。
 *
 * <p><b>职责边界：</b>本接口被工具 executor（{@code CreatePlanTool}）与命令策略依赖，
 * 因此**不得**注入 {@code ExecutionControl} / {@code IChatAgent}（否则构造期闭环）；
 * 只有 {@link ToolCallService} 才持有那些重量级依赖。</p>
 *
 * <p><b>幂等 / 最后写入者胜出：</b>同一 call id 只对应一行；PROMISE 登记会覆盖升级
 * EXECUTE 占位行（见 {@link #registerPromise}）。</p>
 */
public interface ToolCallRegistrar {

    /**
     * PROMISE 登记：命中已有行则**升级**为 {@code PROMISE/pending}（覆盖 EXECUTE 占位），否则插入。
     *
     * @return 工具调用 id
     */
    String registerPromise(ToolCallRegisterCommand cmd);

    /**
     * EXECUTE 开始：不存在则插入 {@code EXECUTE/in_progress}；已存在（含 PROMISE）则 no-op。
     */
    void markExecuteStarted(String toolCallId, long executionId, String toolName, String argsJson);

    /**
     * EXECUTE 开始（携带可落库的白名单元数据）：默认委托给 4 参方法，保持现有调用与测试实现兼容。
     *
     * @param toolMetaData 白名单元数据（键集合见 {@code ToolCallKeys#TOOL_META_KEYS}），可为 {@code null}
     */
    default void markExecuteStarted(String toolCallId, long executionId, String toolName, String argsJson,
                                    Map<String, Object> toolMetaData) {
        markExecuteStarted(toolCallId, executionId, toolName, argsJson);
    }

    /**
     * EXECUTE 结束：命中且为 EXECUTE 则 complete + 写 {@code raw_output}；
     * 命中 PROMISE 则 no-op（交给 {@link ToolCallService#decide} 收尾）；缺失则兜底插入 completed。
     *
     * @param toolMetaData 工具自报的结构化摘要（{@code fileEdit} / {@code commandOutput} 等，
     *                     键集合见 {@code ToolCallKeys#TOOL_META_KEYS}），非自报类工具传 {@code null}。
     *                     只在这一刻可得 —— 工具执行完才知道自己改了哪几行、退出码是多少，
     *                     所以随收尾一起落库，否则历史消息重建工具块时这些值永远是空的。
     */
    void completeExecute(String toolCallId, long executionId, String toolName, String argsJson,
                         String output, ToolCallOutcome outcome, Map<String, Object> toolMetaData);
}
