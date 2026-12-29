package com.summit.lx.git.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.git.application.command.GitStashApplyCommand;
import com.summit.lx.git.application.command.GitStashDropCommand;
import com.summit.lx.git.application.command.GitStashPushCommand;
import com.summit.lx.git.application.service.GitStashService;
import com.summit.lx.git.application.vo.GitStashListVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * stash 接口：列表、保存、应用、删除。
 */
@RestController
@RequestMapping("/git/stashes")
@Tag(name = "Git Stash", description = "现场暂存与恢复")
@RequiredArgsConstructor
public class GitStashController {

    private final GitStashService service;

    /** 列出 stash。 */
    @Operation(summary = "stash 列表")
    @GetMapping
    public Result<GitStashListVO> list(@RequestParam("cwd") String cwd) {
        return Result.success(service.list(cwd));
    }

    /** 保存当前改动为 stash。 */
    @Operation(summary = "保存 stash")
    @PostMapping
    public Result<GitStashListVO> push(@RequestBody GitStashPushCommand command) {
        return Result.success(service.push(command));
    }

    /** 应用 stash。 */
    @Operation(summary = "应用 stash")
    @PostMapping("/apply")
    public Result<GitStashListVO> apply(@RequestBody GitStashApplyCommand command) {
        return Result.success(service.apply(command));
    }

    /** 删除 stash。 */
    @Operation(summary = "删除 stash")
    @PostMapping("/drop")
    public Result<GitStashListVO> drop(@RequestBody GitStashDropCommand command) {
        return Result.success(service.drop(command));
    }
}
