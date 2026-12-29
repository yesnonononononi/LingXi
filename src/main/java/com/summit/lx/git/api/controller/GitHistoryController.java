package com.summit.lx.git.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.git.application.service.GitLogService;
import com.summit.lx.git.application.vo.GitLogPageVO;
import com.summit.lx.git.domain.model.GitCommitDetail;
import com.summit.lx.git.domain.model.GitDiff;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提交历史接口：分页历史、单次提交详情与文件差异。
 */
@RestController
@RequestMapping("/git")
@Tag(name = "Git 提交历史", description = "提交历史与详情")
@RequiredArgsConstructor
public class GitHistoryController {

    private final GitLogService service;

    /** 读取提交历史。 */
    @Operation(summary = "提交历史")
    @GetMapping("/log")
    public Result<GitLogPageVO> log(@RequestParam("cwd") String cwd,
                                    @RequestParam(value = "limit", required = false) Integer limit,
                                    @RequestParam(value = "skip", required = false) Integer skip,
                                    @RequestParam(value = "filePath", required = false) String filePath,
                                    @RequestParam(value = "ref", required = false) String ref) {
        return Result.success(service.log(cwd, limit, skip, filePath, ref));
    }

    /** 读取单次提交详情。 */
    @Operation(summary = "提交详情")
    @GetMapping("/commits/{sha}")
    public Result<GitCommitDetail> detail(@PathVariable("sha") String sha, @RequestParam("cwd") String cwd) {
        return Result.success(service.detail(cwd, sha));
    }

    /** 读取某次提交中单个文件的补丁。 */
    @Operation(summary = "提交内文件差异")
    @GetMapping("/commits/{sha}/diff")
    public Result<GitDiff> commitDiff(@PathVariable("sha") String sha,
                                      @RequestParam("cwd") String cwd,
                                      @RequestParam("filePath") String filePath) {
        return Result.success(service.commitDiff(cwd, sha, filePath));
    }
}
