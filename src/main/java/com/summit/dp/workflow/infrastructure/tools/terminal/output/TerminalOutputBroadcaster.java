package com.summit.dp.workflow.infrastructure.tools.terminal.output;

import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.workflow.infrastructure.stream.AgentEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 前台终端命令的运行中输出增量广播。
 *
 * <p>与 {@code BackgroundTaskBroadcaster} 的区别只在身份与生命周期：后台任务以 {@code Task} 主键为
 * 身份、有独立数据表托底；前台命令是某次工具调用的一部分，身份就是模型下发的 {@code toolCallId}，
 * 终态后没有任何快照可回查。因此这里用独立事件名，不把工具调用 id 塞进后台任务的语义里。</p>
 *
 * <p>尽力而为：没有订阅者、或页面已切走时静默丢弃，推送失败只记 debug —— 界面推不出去绝不能
 * 改变命令的执行结果。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TerminalOutputBroadcaster {

    /** 运行中终端命令的输出增量事件：界面按它流式渲染前台命令。 */
    public static final String EVENT_NAME = "TERMINAL_OUTPUT";

    private final AgentEventPublisher publisher;

    /**
     * 推送一段前台命令的输出增量。
     *
     * <p>调用方必须已完成合并与预算控制（见 {@link MergedOutputSink}），这里只管投递。</p>
     *
     * @param attributes 本次工具调用携带的不透明属性，用于解析路由用的根会话
     * @param toolCallId 模型下发的工具调用标识，界面据此归并到对应的工具行
     * @param offset     本段首字符在整条输出中的下标
     * @param chunk      已合并的输出增量，非空
     */
    public void publishOutput(Map<String, Object> attributes, String toolCallId, long offset, String chunk) {
        if (chunk == null || chunk.isEmpty() || toolCallId == null || toolCallId.isBlank()) return;
        try {
            Long rootSessionId = ExecutionAttributes.mailboxSessionId(attributes);
            if (rootSessionId == null || rootSessionId <= 0) return;
            publisher.publishBusiness(rootSessionId, EVENT_NAME,
                    new TerminalOutput(Long.toString(rootSessionId), toolCallId, offset, chunk));
        } catch (RuntimeException failure) {
            log.debug("推送终端命令输出失败: toolCallId={}, reason={}", toolCallId, failure.toString());
        }
    }

    /**
     * 一段前台命令输出增量。
     *
     * @param rootSessionId 路由用的根会话
     * @param toolCallId    工具调用标识
     * @param offset        {@code chunk} 首字符在整条输出中的下标
     * @param chunk         输出增量，不含行边界保证
     */
    public record TerminalOutput(String rootSessionId, String toolCallId, long offset, String chunk) { }
}
