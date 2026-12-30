package com.summit.lx.git.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.git.application.command.GitBranchDeleteCommand;
import com.summit.lx.git.application.command.GitBranchSwitchCommand;
import com.summit.lx.git.application.service.GitBranchService;
import com.summit.lx.git.application.vo.GitBranchListVO;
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
 * 分支接口：列表、切换/新建、安全删除。
 */
@RestController
@RequestMapping("/git/branches")
@Tag(name = "Git 分支", description = "分支列表与切换")
@RequiredArgsConstructor
public class GitBranchController {

    private final GitBranchService service;

    /** 列出分支。 */
    @Operation(summary = "分支列表")
    @GetMapping
    public Result<GitBranchListVO> list(@RequestParam("cwd") String cwd,
                                        @RequestParam(value = "includeRemote", defaultValue = "true")
                                        boolean includeRemote) {
        return Result.success(service.list(cwd, includeRemote));
    }

    /** 切换或新建分支，返回更新后的工作区状态。 */
    @Operation(summary = "切换或新建分支")
    @PostMapping("/switch")
    public Result<GitStatus> switchTo(@RequestBody GitBranchSwitchCommand command) {
        return Result.success(service.switchTo(command));
    }

    /** 删除本地分支（支持安全删与确认后的强制删）。 */
    @Operation(summary = "删除分支")
    @PostMapping("/delete")
    public Result<GitBranchListVO> delete(@RequestBody GitBranchDeleteCommand command) {
        return Result.success(service.delete(command));
    }
}
