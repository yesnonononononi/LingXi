package com.summit.lx.session.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.session.application.service.SessionSearchService;
import com.summit.lx.shared.vo.SessionSearchHitVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 侧栏会话搜索入口：按「会话标题 > 纯用户消息并集」返回命中会话及消息定位 ID。
 */
@RestController
@RequestMapping("/session")
@RequiredArgsConstructor
public class SessionSearchController {

    private final SessionSearchService sessionSearchService;

    @GetMapping("/search")
    public Result<List<SessionSearchHitVO>> search(@RequestParam(value = "q", required = false) String query,
                                                   @RequestParam(value = "limit", required = false) Integer limit) {
        return sessionSearchService.search(query, limit);
    }
}
