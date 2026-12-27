package com.summit.lx.session.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.session.application.service.SessionUserHistoryService;
import com.summit.lx.shared.vo.SessionUserMessagePageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 会话内完整用户消息历史游标分页入口。
 */
@RestController
@RequestMapping("/session")
@RequiredArgsConstructor
public class SessionUserHistoryController {

    private final SessionUserHistoryService userHistoryService;

    /**
     * 分页获取指定会话的用户消息历史（按最新在前倒序返回）。
     *
     * @param id     会话 ID（根会话、侧栏会话、子会话均支持）
     * @param cursor 上一页最老一条用户消息的 messageId；为空表示从最新一条开始
     * @param size   单页条数（默认 30，最大 100）
     */
    @GetMapping("/{id}/user-messages")
    public Result<SessionUserMessagePageVO> userMessages(@PathVariable Long id,
                                                         @RequestParam(required = false) String cursor,
                                                         @RequestParam(required = false) Integer size) {
        return userHistoryService.page(id, cursor, size);
    }
}
