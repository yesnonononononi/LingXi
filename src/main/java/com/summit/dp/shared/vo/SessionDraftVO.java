package com.summit.dp.shared.vo;

import java.util.List;

/**
 * 会话草稿视图：{@code GET /session/{id}/draft} 的返回体。
 *
 * <p>没有草稿时返回空 {@code text} + 空 {@code images}，**不返回 404**：「这个会话还没有草稿」
 * 是常态（每个新会话都是这样），把它做成错误会让前端每次切会话都要处理一次异常分支。</p>
 *
 * @param text   草稿正文，非 null
 * @param images 挂载的图片引用，非 null
 */
public record SessionDraftVO(String text, List<SessionDraftImageVO> images) {

    /** 空草稿：无草稿时的统一出参。 */
    public static SessionDraftVO empty() {
        return new SessionDraftVO("", List.of());
    }
}
