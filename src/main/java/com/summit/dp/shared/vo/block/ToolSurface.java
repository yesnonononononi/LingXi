package com.summit.dp.shared.vo.block;

import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.tool.ExecutionFinishTool;

import java.util.List;

/**
 * 工具呈现面判据 —— 哪些工具调用算「模型请求了一次工作」，哪些只是循环控制信号。
 *
 * <p>框架的 {@code execution_finish} 是模型收尾用的控制信号：它只表达「本轮到此结束」，
 * 不构成一次工具调用，因此不进入呈现面。展示投影（块视图、实时三帧、块增量）与
 * 「还有没有真实工具请求」的判据（最终答复、记忆沉淀计数）全部经本类，不各写一份判断。</p>
 *
 * <p><b>为什么判据留在业务侧</b>：呈现面是宿主决定的事，框架只声明执行契约
 * （工具名与 {@code EXCLUSIVE} 批量规则），不消费本类；将来出现第二个循环控制信号时，
 * 这里改一处即可。</p>
 */
public final class ToolSurface {

    /** 循环控制信号工具名，转发框架 {@link ExecutionFinishTool} 的常量（改名编译期即红）。 */
    public static final String EXECUTION_FINISH = ExecutionFinishTool.NAME;

    private ToolSurface() {
    }

    /**
     * 该工具名是否进入呈现面。
     *
     * @param toolName 工具机器名，允许为空（空名不是控制信号，按可呈现处理）
     */
    public static boolean isRenderable(String toolName) {
        return !EXECUTION_FINISH.equals(toolName);
    }

    /**
     * 归一化工具请求：滤掉循环控制信号，只留模型真正请求工作的那部分。
     *
     * <p>返回值即「这次响应是否还有真实工具请求」的唯一来源：空列表表示没有请求任何工作。</p>
     *
     * @param requests 模型响应的工具请求；{@code null} 视为无请求
     */
    public static List<ToolCallRequest> renderable(List<ToolCallRequest> requests) {
        if (requests == null) {
            return List.of();
        }
        return requests.stream()
                .filter(request -> request != null && isRenderable(request.name()))
                .toList();
    }
}
