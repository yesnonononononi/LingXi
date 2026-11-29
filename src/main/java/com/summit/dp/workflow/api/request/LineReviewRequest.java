package com.summit.dp.workflow.api.request;

import java.util.List;

/**
 * 行评论送审入参：一个文件上的若干行评论，交给 agent 处理。
 *
 * <p><b>不带处理意图</b>：评论本身就是要求（「这里该判空」是要评审，「这行为什么这么写」是要解释），
 * 服务端不替用户分类，也不为三种意图各开一个端点。</p>
 *
 * <p><b>不带行内容</b>：{@code path + line} 是唯一锚点，代码由服务端读盘取真值。
 * 界面快照既可能过期（文件刚被改过）也可伪造，写进 prompt 只会让模型读到不存在的代码。</p>
 *
 * @param sessionId 目标会话：评审结果落在该会话里，不另建会话
 * @param path      文件路径：本机绝对路径，或相对会话工作目录的路径
 * @param comments  行评论列表，同一行的多条以后写的为准
 */
public record LineReviewRequest(Long sessionId, String path, List<LineComment> comments) {

    /** 单条行评论：{@code line} 从 1 起，{@code comment} 是用户输入原文。 */
    public record LineComment(Integer line, String comment) {
    }
}
