package com.summit.dp.workflow.api.request;

import java.util.List;

/**
 * 行评论送审入参：一个文件上的若干行评论，交给 agent 处理。
 *
 * <p><b>不带处理意图</b>：评论本身就是要求（「这里该判空」是要评审，「这行为什么这么写」是要解释），
 * 服务端不替用户分类，也不为三种意图各开一个端点。</p>
 *
 * <p><b>不带行内容</b>：{@code path + start/end} 是唯一锚点，代码由服务端读盘取真值。
 * 界面快照既可能过期（文件刚被改过）也可伪造，写进 prompt 只会让模型读到不存在的代码。</p>
 *
 * @param sessionId 目标会话：评审结果落在该会话里，不另建会话
 * @param path      文件路径：本机绝对路径，或相对会话工作目录的路径
 * @param comments  行评论列表，同一段的多条以后写的为准
 */
public record LineReviewRequest(Long sessionId, String path, List<LineComment> comments) {

    /**
     * 单条行评论：评论对象是 {@code [start, end]} 这段行，两端都从 1 起、都含在内。
     *
     * <p><b>为什么是区间而不是单行</b>：「这块删掉」「这几行抽成方法」这类要求天然以块为单位。
     * 只给一个行号时，模型只能看到一行，于是把「删掉这一块」理解成「删掉这一行」——
     * 参数形状直接决定了它能想到什么。单行评论就是 {@code start == end}。</p>
     */
    public record LineComment(Integer start, Integer end, String comment) {
    }
}
