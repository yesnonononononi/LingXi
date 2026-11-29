package com.summit.dp.session.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.application.service.SideChatService;
import com.summit.dp.shared.vo.SessionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 侧栏聊天入口。
 *
 * <p>与 {@link SessionController} 共用 {@code /session} 前缀：侧栏会话本来就是正式会话，
 * 后续轮次、历史、导出全部走既有会话接口，这里只补「怎么建出来」这一个动作。</p>
 */
@RestController
@RequestMapping("/session")
@RequiredArgsConstructor
public class SideChatController {

    private final SideChatService sideChatService;

    /**
     * 以来源会话（根或子）的已提交上下文为基架，开一个侧栏聊天会话。
     *
     * @param sourceSessionId 来源会话 id
     */
    @PostMapping("/side")
    public Result<SessionVO> create(Long sourceSessionId) {
        return sideChatService.create(sourceSessionId);
    }
}
