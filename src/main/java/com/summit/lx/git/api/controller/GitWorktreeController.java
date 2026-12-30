package com.summit.lx.git.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.git.application.command.GitCwdCommand;
import com.summit.lx.git.application.command.GitWorktreeAddCommand;
import com.summit.lx.git.application.command.GitWorktreeRemoveCommand;
import com.summit.lx.git.application.command.GitWorktreeSessionsQuery;
import com.summit.lx.git.application.service.GitWorktreeService;
import com.summit.lx.git.application.vo.GitWorktreeListVO;
import com.summit.lx.git.application.vo.GitWorktreeSessionsVO;
import com.summit.lx.git.domain.model.GitWorktree;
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
 * 工作树管理接口：列表、创建、移除与清理失效记录。
 */
@RestController
@RequestMapping("/git/worktrees")
@Tag(name = "Git 工作树", description = "多工作树列表与增删")
@RequiredArgsConstructor
public class GitWorktreeController {

    private final GitWorktreeService service;

    /** 列出工作树。 */
    @Operation(summary = "工作树列表")
    @GetMapping
    public Result<GitWorktreeListVO> list(@RequestParam("cwd") String cwd) {
        return Result.success(service.list(cwd));
    }

    /** 创建工作树。 */
    @Operation(summary = "创建工作树")
    @PostMapping
    public Result<GitWorktree> add(@RequestBody GitWorktreeAddCommand command) {
        return Result.success(service.add(command));
    }

    /** 扫出 cwd 指向该工作树的会话（移除前问用户是否一并删除）。 */
    @Operation(summary = "工作树关联会话")
    @PostMapping("/sessions")
    public Result<GitWorktreeSessionsVO> sessions(@RequestBody GitWorktreeSessionsQuery query) {
        return Result.success(service.affectedSessions(query));
    }

    /** 移除工作树。 */
    @Operation(summary = "移除工作树")
    @PostMapping("/remove")
    public Result<GitWorktreeListVO> remove(@RequestBody GitWorktreeRemoveCommand command) {
        return Result.success(service.remove(command));
    }

    /** 清理已失效的工作树记录。 */
    @Operation(summary = "清理失效工作树记录")
    @PostMapping("/prune")
    public Result<GitWorktreeListVO> prune(@RequestBody GitCwdCommand command) {
        return Result.success(service.prune(command));
    }
}
