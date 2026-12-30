package com.summit.lx.git.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.git.application.command.GitCommitCommand;
import com.summit.lx.git.application.command.GitDiscardCommand;
import com.summit.lx.git.application.command.GitPathsCommand;
import com.summit.lx.git.application.service.GitRepositoryService;
import com.summit.lx.git.domain.model.GitCommit;
import com.summit.lx.git.domain.model.GitDiff;
import com.summit.lx.git.domain.model.GitStatus;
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
 * 工作区与提交接口：状态、文件差异、暂存、丢弃改动、创建提交。
 */
@RestController
@RequestMapping("/git")
@Tag(name = "Git 工作区", description = "仓库状态、差异、暂存与提交")
@RequiredArgsConstructor
public class GitRepositoryController {

    private final GitRepositoryService service;

    /** 读取工作区状态；目录不是 Git 仓库时返回 {@code isRepo=false}。可选 {@code baseRef} 用于对比上游等基线引用。 */
    @Operation(summary = "工作区状态")
    @GetMapping("/status")
    public Result<GitStatus> status(@RequestParam("cwd") String cwd,
                                    @RequestParam(value = "baseRef", required = false) String baseRef) {
        return Result.success(service.status(cwd, baseRef));
    }

    /** 读取单个文件的差异；传入 {@code baseRef} 时对比工作区与该基线引用。 */
    @Operation(summary = "文件差异")
    @GetMapping("/diff")
    public Result<GitDiff> diff(@RequestParam("cwd") String cwd,
                               @RequestParam("filePath") String filePath,
                               @RequestParam(value = "scope", required = false) String scope,
                               @RequestParam(value = "contextLines", required = false) Integer contextLines,
                               @RequestParam(value = "baseRef", required = false) String baseRef) {
        return Result.success(service.diff(cwd, filePath, scope, contextLines, baseRef));
    }

    /** 暂存指定路径或全部改动，返回更新后的状态。 */
    @Operation(summary = "暂存文件")
    @PostMapping("/stage")
    public Result<GitStatus> stage(@RequestBody GitPathsCommand command) {
        return Result.success(service.stage(command));
    }

    /** 取消暂存指定路径或全部改动，返回更新后的状态。 */
    @Operation(summary = "取消暂存")
    @PostMapping("/unstage")
    public Result<GitStatus> unstage(@RequestBody GitPathsCommand command) {
        return Result.success(service.unstage(command));
    }

    /** 丢弃工作区改动，返回更新后的状态。 */
    @Operation(summary = "丢弃工作区改动")
    @PostMapping("/discard")
    public Result<GitStatus> discard(@RequestBody GitDiscardCommand command) {
        return Result.success(service.discard(command));
    }

    /** 创建提交。 */
    @Operation(summary = "创建提交")
    @PostMapping("/commit")
    public Result<GitCommit> commit(@RequestBody GitCommitCommand command) {
        return Result.success(service.commit(command));
    }
}
