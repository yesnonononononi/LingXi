package com.summit.lx.acp.application;

import com.summit.lx.acp.contract.AcpEvent;
import com.summit.lx.acp.contract.AcpHistoryPage;
import com.summit.lx.shared.vo.block.Block;
import com.summit.lx.shared.vo.block.BlockStatus;
import com.summit.lx.shared.vo.block.TextBlock;
import com.summit.lx.shared.vo.block.ThinkingBlock;
import com.summit.lx.shared.vo.block.ToolBlock;
import com.summit.lx.shared.vo.block.TurnViewVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 轮次块视图 → ACP 历史回放事件序列（{@code session/load} 用）。
 *
 * <p><b>为什么复用 {@link TurnViewVO}</b>：它是历史查询与实时共用的唯一契约形状，
 * 块里已经带着 {@code toolCallId}、{@code toolName}、{@code arguments}、{@code output} 与状态；
 * 再建一套 ACP 专用的历史查询只会多出第二份同一数据的投影。</p>
 *
 * <p><b>与实时链路同形状</b>：产出的仍是 {@link AcpEvent}，由桥与实时 SSE 走同一条投影；
 * 工具状态用 LingXi 口径（{@code preparing/running/completed/failed}）而不是 ACP 的
 * {@code pending/in_progress/...}，映射只在桥里有一处。</p>
 */
@Component
@RequiredArgsConstructor
public class AcpHistoryMapper {

    private final AcpToolCallProjection toolCalls;

    /**
     * 把一页历史的轮次块视图投影成正序回放内容。
     *
     * <p>排序按 {@code turnId}（雪花主键单调递增，见会话历史的轮次游标口径），
     * 不依赖入参 Map 的遍历顺序。</p>
     *
     * @param turnViews 以 turnId 为键的轮次视图；为空表示本页没有可回放的轮次
     * @return 按 turnId 正序排列的回放轮次
     */
    public List<AcpHistoryPage.Turn> turns(Map<String, TurnViewVO> turnViews) {
        if (turnViews == null || turnViews.isEmpty()) {
            return List.of();
        }
        List<TurnViewVO> ordered = new ArrayList<>(turnViews.values());
        ordered.sort(Comparator.comparing(TurnViewVO::turnId, Comparator.nullsLast(Comparator.naturalOrder())));
        List<AcpHistoryPage.Turn> turns = new ArrayList<>(ordered.size());
        for (TurnViewVO view : ordered) {
            turns.add(new AcpHistoryPage.Turn(
                    view.turnId() == null ? null : Long.toString(view.turnId()), events(view)));
        }
        return turns;
    }

    /**
     * 单轮回放事件：先用户提问，再按块序展开思考 / 正文 / 工具。
     *
     * <p>正文与思考的 {@code messageId} 用 {@code responseId}，与实时分片同一个标识，
     * 客户端按同一逻辑归并；空正文（纯图片块）没有可发的文本，跳过。</p>
     */
    private List<AcpEvent> events(TurnViewVO view) {
        List<AcpEvent> events = new ArrayList<>();
        if (view.userMessage() != null && !view.userMessage().isBlank()) {
            String messageId = view.userMessageId() == null ? null : Long.toString(view.userMessageId());
            events.add(new AcpEvent.UserMessageChunk(messageId, view.userMessage()));
        }
        for (Block block : view.blocks()) {
            switch (block) {
                case TextBlock text when text.text() != null && !text.text().isBlank() ->
                        events.add(new AcpEvent.AgentMessageChunk(text.responseId(), text.text()));
                case ThinkingBlock thinking when thinking.text() != null && !thinking.text().isBlank() ->
                        events.add(new AcpEvent.AgentThoughtChunk(thinking.responseId(), thinking.text()));
                case ToolBlock tool -> appendTool(events, tool);
                default -> {
                }
            }
        }
        return events;
    }

    /**
     * 工具块 → {@code tool_call}（+ 终态时的 {@code tool_call_update}）。
     *
     * <p>工具调用先建身份再补结论：状态与 {@code locations}/{@code content} 随第一次出现就带上，
     * 输出只在有内容时用 update 补发，避免为一条空输出多发一帧。</p>
     */
    private void appendTool(List<AcpEvent> events, ToolBlock tool) {
        String status = statusOf(tool.status());
        AcpToolCallProjection.Projection projection = toolCalls.project(tool.toolName(), tool.arguments());
        events.add(new AcpEvent.ToolCallEvent(tool.toolCallId(), tool.toolName(), projection.kind(), status,
                tool.arguments(), projection.locations(), projection.content()));
        if (terminal(status) && tool.output() != null && !tool.output().isBlank()) {
            events.add(new AcpEvent.ToolCallUpdateEvent(tool.toolCallId(), status, tool.output()));
        }
    }

    /** 工具块状态 → LingXi 口径的调用状态（{@code preparing/running/completed/failed}）。 */
    private static String statusOf(String blockStatus) {
        if (blockStatus == null) {
            return "running";
        }
        return switch (blockStatus) {
            case BlockStatus.TOOL_STARTED -> "running";
            case BlockStatus.TOOL_PROMISED -> "preparing";
            case BlockStatus.TOOL_COMPLETED -> "completed";
            case BlockStatus.TOOL_REJECTED, BlockStatus.TOOL_FAILED,
                 BlockStatus.TOOL_TIMED_OUT, BlockStatus.TOOL_CANCELLED -> "failed";
            default -> "running";
        };
    }

    private static boolean terminal(String status) {
        return "completed".equals(status) || "failed".equals(status);
    }
}
