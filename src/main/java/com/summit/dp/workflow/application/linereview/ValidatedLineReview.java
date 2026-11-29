package com.summit.dp.workflow.application.linereview;

import java.util.List;

/**
 * 校验通过的行评论：只剩服务端读盘得到的事实。
 *
 * <p>客户端的相对路径已被解析成绝对路径、客户端送来的行内容已丢弃 ——
 * 模型看到的必须是磁盘上当前的代码。</p>
 *
 * @param sessionId    目标会话
 * @param absolutePath 文件的真实绝对路径
 * @param comments     按起始行升序、已去重的行评论
 */
public record ValidatedLineReview(long sessionId, String absolutePath, List<ResolvedComment> comments) {

    /**
     * 一条已落定的行评论。
     *
     * <p>{@code code} 是磁盘上 {@code [start, end]} 这段的原文，逐行对齐、行数恒等于
     * {@code end - start + 1}。范围在这里已经过校验，prompt 渲染时不必再判一次。</p>
     *
     * @param start   起始行（1 起，含）
     * @param end     结束行（1 起，含）
     * @param code    该区间的各行原文
     * @param comment 用户评论原文（已去两端空白）
     */
    public record ResolvedComment(int start, int end, List<String> code, String comment) {
    }
}
