package com.summit.lx.git.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.git.application.service.GitRuntimeService;
import com.summit.lx.git.application.vo.GitRuntimeVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Git 运行时套件的查询与装卸接口。
 *
 * <p>套件按需下载到数据目录 {@code git-runtime/}，不随安装包分发。</p>
 */
@RestController
@RequestMapping("/git/runtime")
@RequiredArgsConstructor
public class GitRuntimeController {

    private final GitRuntimeService service;

    /** 读取当前平台套件的状态。 */
    @GetMapping
    public Result<GitRuntimeVO> overview() {
        return Result.success(service.overview());
    }

    /** 下载当前平台的 Git 运行时套件。 */
    @PostMapping("/download")
    public Result<GitRuntimeVO> download() {
        return Result.success(service.startDownload());
    }

    /** 取消进行中的下载。 */
    @DeleteMapping("/download")
    public Result<GitRuntimeVO> cancelDownload() {
        return Result.success(service.cancelDownload());
    }

    /** 卸载运行时套件。 */
    @DeleteMapping
    public Result<GitRuntimeVO> uninstall() {
        return Result.success(service.uninstall());
    }
}
