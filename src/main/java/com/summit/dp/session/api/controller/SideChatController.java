package com.summit.dp.session.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.application.service.SideChatService;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.shared.vo.SideChatVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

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
    private final SessionService sessionService;

    /**
     * 以来源会话（根或子）的已提交上下文为基架，开一个侧栏聊天会话。
     *
     * @param sourceSessionId 来源会话 id
     */
    @PostMapping("/side")
    public Result<SideChatVO> create(Long sourceSessionId) {
        return sideChatService.create(sourceSessionId);
    }

    /**
     * 列出某个会话名下挂着的侧栏聊天会话（最新在前）。
     *
     * <p>侧栏不进主列表，这里是它唯一的找回入口 —— 重启后靠这个接口把历史侧栏列出来。</p>
     *
     * @param sourceSessionId 来源会话 id
     */
    @GetMapping("/side")
    public Result<List<SessionVO>> list(Long sourceSessionId) {
        return sessionService.listSideChats(sourceSessionId);
    }
}
