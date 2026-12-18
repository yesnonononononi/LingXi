package com.summit.dp.session.domain.model;

import com.summit.dp.shared.exception.ClientException;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;

/**
 * 代码行评论 Schema：一个文件 + 若干条按行区间落定的评论。
 *
 * <p>与行评论校验产物（{@code ValidatedLineReview}）对齐：区间两端均含、起始行 1 起，行内容
 * 是磁盘上的当前原文。约束在构造点统一校验，任何入口（请求体解析、行评论送审、库内回读）
 * 都过同一道关。</p>
 *
 * @param absolutePath 文件的真实绝对路径
 * @param items        按起始行升序的评论
 */
public record CodeReviewSchema(String absolutePath, List<Item> items) implements ChatInputSchema {

    public CodeReviewSchema {
        absolutePath = absolutePath == null ? "" : absolutePath.trim();
        if (absolutePath.isEmpty()) {
            throw new ClientException("代码评论缺少文件路径");
        }
        requireResolvablePath(absolutePath);
        items = items == null ? List.of() : List.copyOf(items);
        if (items.isEmpty()) {
            throw new ClientException("代码评论至少要有一条评论");
        }
    }

    /**
     * 路径必须是 {@link Path} 能解析的串。
     *
     * <p>下发时要用它取文件名（{@code CodeReviewSchemaVO#fileName}），历史读取与队列快照都在那条路上：
     * 解不动的串（如含 Windows 非法字符）一旦进库，一条消息就会让整页历史读不出来。此处单点拦截，
     * 坏路径进不了库，读取侧不必再写一份兜底。</p>
     */
    private static void requireResolvablePath(String absolutePath) {
        try {
            Path.of(absolutePath);
        } catch (InvalidPathException malformed) {
            throw new ClientException("代码评论的文件路径不合法，请重新选择文件: " + absolutePath);
        }
    }

    @Override
    public String type() {
        return "code_review";
    }

    /**
     * 一条行评论。
     *
     * @param start   起始行（1 起，含）
     * @param end     结束行（1 起，含）
     * @param code    该区间的各行原文，行数恒等于 {@code end - start + 1}
     * @param comment 评论正文（去两端空白）
     */
    public record Item(int start, int end, List<String> code, String comment) {

        public Item {
            code = code == null ? List.of() : List.copyOf(code);
            comment = comment == null ? "" : comment.trim();
            if (comment.isEmpty()) {
                throw new ClientException("评论内容不能为空");
            }
        }
    }
}
