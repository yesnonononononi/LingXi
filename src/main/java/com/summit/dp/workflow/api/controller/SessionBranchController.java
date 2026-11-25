package com.summit.dp.workflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.workflow.application.session.SessionBranchService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 会话分叉接口。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/session/branch")
public class SessionBranchController {

    private final SessionBranchService sessionBranchService;

    /**
     * 以某一轮为界分叉会话：该轮及之前的历史复制成一个新的独立会话。
     *
     * @param sessionId 需要被分叉的会话
     * @param turnId    分叉点轮次
     * @return 新建的分叉会话
     */
    @PostMapping
    public Result<SessionVO> branch(@RequestParam Long sessionId, @RequestParam Long turnId) {
        return sessionBranchService.branch(sessionId, turnId);
    }
}
