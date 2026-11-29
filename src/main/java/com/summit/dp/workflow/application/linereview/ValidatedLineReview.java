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
 * @param comments     按行号升序、已去重的行评论
 */
public record ValidatedLineReview(long sessionId, String absolutePath, List<ResolvedComment> comments) {

    /** 一条已落定的行评论：{@code line} 从 1 起，{@code code} 是服务端读到的那一行。 */
    public record ResolvedComment(int line, String code, String comment) {
    }
}
