package com.summit.lx.shared.vo.block;

import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;

import java.util.List;

/**
 * 模型响应的工具请求取值口径。
 *
 * <p>「这次响应还有没有工具请求」是正文归属、最终答复、记忆沉淀计数与审查提炼的共同判据，
 * 全部经本类取值，不各写一份空判断。</p>
 */
public final class ToolRequests {

    private ToolRequests() {
    }

    /**
     * 该响应请求的工具调用；响应缺失或没有工具调用时为空列表。
     *
     * <p>返回值即「这次响应是否还有工具请求」的唯一来源：空列表表示没有请求任何工作。</p>
     *
     * @param ai 模型响应，允许为 {@code null}
     */
    public static List<ToolCallRequest> of(AiMessageEntity ai) {
        if (ai == null || ai.getToolCalls() == null) {
            return List.of();
        }
        return ai.getToolCalls();
    }
}
