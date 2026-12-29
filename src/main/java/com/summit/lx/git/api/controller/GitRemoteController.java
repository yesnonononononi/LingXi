package com.summit.lx.git.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.git.application.command.GitFetchCommand;
import com.summit.lx.git.application.command.GitPullCommand;
import com.summit.lx.git.application.command.GitPushCommand;
import com.summit.lx.git.application.service.GitRemoteService;
import com.summit.lx.git.domain.model.GitRemote;
import com.summit.lx.git.domain.model.GitSyncResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 远端同步接口：远端列表、fetch、快进式 pull、push。
 */
@RestController
@RequestMapping("/git")
@Tag(name = "Git 远端同步", description = "远端列表与拉取推送")
@RequiredArgsConstructor
public class GitRemoteController {

    private final GitRemoteService service;

    /** 列出远端。 */
    @Operation(summary = "远端列表")
    @GetMapping("/remotes")
    public Result<List<GitRemote>> remotes(@RequestParam("cwd") String cwd) {
        return Result.success(service.remotes(cwd));
    }

    /** 拉取远端引用。 */
    @Operation(summary = "拉取远端引用")
    @PostMapping("/fetch")
    public Result<GitSyncResult> fetch(@RequestBody GitFetchCommand command) {
        return Result.success(service.fetch(command));
    }

    /** 拉取并快进当前分支。 */
    @Operation(summary = "拉取并快进")
    @PostMapping("/pull")
    public Result<GitSyncResult> pull(@RequestBody GitPullCommand command) {
        return Result.success(service.pull(command));
    }

    /** 推送当前分支。 */
    @Operation(summary = "推送")
    @PostMapping("/push")
    public Result<GitSyncResult> push(@RequestBody GitPushCommand command) {
        return Result.success(service.push(command));
    }
}
