package com.summit.lx.workflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.workflow.application.memory.UserMemoryQueryService;
import com.summit.lx.workflow.application.memory.UserMemoryVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 记忆只读查询入口：设置 → 个性设置 → 记忆 分栏据此展示用户级长期记忆正文与 token 用量。
 */
@RestController
@RequestMapping("/memory")
@RequiredArgsConstructor
public class MemoryController {

    private final UserMemoryQueryService service;

    /** 用户级长期记忆当前正文（磁盘原文，超限也不截断）。 */
    @GetMapping("/user")
    public Result<UserMemoryVO> user() {
        return Result.success(service.current());
    }
}
