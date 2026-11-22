package com.summit.dp.session.domain.model;

import java.time.Instant;
import java.util.List;

/**
 * 一段会话草稿：正文 + 已挂上的图片引用。
 *
 * <p>只存在于磁盘文件里，不入库也不建表：草稿是高频整笔重写的小文本，
 * 放进 H2 的 CLOB 会让 MVStore 每写一次追加死块（{@code session_context} 就是这么把库撑到 6.8GB 的）。</p>
 *
 * @param text      草稿正文（可能为空字符串，表示只有图片）
 * @param images    挂载的图片（只记标识与文件名，字节仍按图片缓存那套走）
 * @param updatedAt 最后一次写入时间；读不到时为 {@link Instant#EPOCH}
 */
public record SessionDraft(String text, List<SessionDraftImage> images, Instant updatedAt) {

    /** 空草稿：读不到文件时用它，避免调用方各自判空。 */
    public static SessionDraft empty() {
        return new SessionDraft("", List.of(), Instant.EPOCH);
    }

    /** 归一化：JSON 里缺字段或写成 null 时不留下 null 集合。 */
    public SessionDraft normalized() {
        return new SessionDraft(text == null ? "" : text,
                images == null ? List.of() : List.copyOf(images),
                updatedAt == null ? Instant.EPOCH : updatedAt);
    }
}
