package com.summit.dp.session.api.dto;

import com.summit.dp.shared.vo.SessionDraftImageVO;

import java.util.List;

/**
 * 草稿保存入参（{@code PUT /session/{id}/draft}）。
 *
 * <p>{@code text} 为空且 {@code images} 为空时等价于清空草稿 —— 前端不必再区分「清空」与「保存」两条路径。</p>
 *
 * @param text   草稿正文
 * @param images 挂载的图片引用
 */
public record SessionDraftRequest(String text, List<SessionDraftImageVO> images) {
}
