package com.summit.lx.acp.contract;

import java.util.List;

/**
 * 一页 ACP 会话历史（{@code session/load} 回放用）。
 *
 * <p><b>为什么按轮次而不是消息行</b>：与桌面历史同口径 —— 分页单位是完整的一轮，一轮不会跨页，
 * 客户端不需要把半轮拼起来再重放。每轮的 {@code events} 是**正序**的 {@link AcpEvent}，
 * 与实时 SSE 走同一份契约、同一条桥内投影，只有传输方向不同。</p>
 *
 * <p><b>翻页顺序</b>：{@code nextCursor} 指向更早的一页（与 {@code /session/{id}/messages} 同语义），
 * 调用方需倒序取全再正序回放。</p>
 *
 * @param sessionId  会话标识（雪花走字符串）
 * @param turns      本页轮次，按 turnId 正序
 * @param nextCursor 更早一页的游标；为空表示已到最早一页
 * @param hasMore    是否还有更早的页
 */
public record AcpHistoryPage(String sessionId, List<Turn> turns, String nextCursor, boolean hasMore) {

    /** 单轮回放内容。 */
    public record Turn(String turnId, List<AcpEvent> events) {
    }

    public AcpHistoryPage {
        turns = turns == null ? List.of() : List.copyOf(turns);
    }
}
