package com.summit.lx.git.application.vo;

import java.util.List;

/**
 * cwd 指向某个工作树的会话清单（移除工作树前问用户是否一并删除）。
 *
 * @param items 受影响会话，按会话 id 升序；没有会话绑在该目录上时为空
 */
public record GitWorktreeSessionsVO(List<SessionRef> items) {

    /**
     * 受影响会话摘要。
     *
     * @param id    会话 id；雪花 id 超出双精度整数精度，按字符串传递
     * @param title 会话名，用于在确认弹窗里指名道姓
     */
    public record SessionRef(String id, String title) {
    }
}
