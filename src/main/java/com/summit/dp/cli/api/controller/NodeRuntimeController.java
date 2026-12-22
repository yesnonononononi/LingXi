package com.summit.dp.cli.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.cli.application.service.NodeRuntimeService;
import com.summit.dp.cli.application.vo.NodeRuntimeVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * lx CLI 前置 Node 依赖的查询与装卸接口。
 *
 * <p>依赖按需下载到数据目录 {@code node-runtime/}，不随安装包分发；宿主已有达标 node 时
 * 即可认为已满足，这里的下载入口仍然可用。</p>
 */
@RestController
@RequestMapping("/cli/node-runtime")
@RequiredArgsConstructor
public class NodeRuntimeController {

    private final NodeRuntimeService service;

    /** 读取宿主 node 探测结果与运行时状态。 */
    @GetMapping
    public Result<NodeRuntimeVO> overview() {
        return Result.success(service.overview());
    }

    /** 下载当前平台的 Node 运行时。 */
    @PostMapping("/download")
    public Result<NodeRuntimeVO> download() {
        return Result.success(service.startDownload());
    }

    /** 取消进行中的运行时下载。 */
    @DeleteMapping("/download")
    public Result<NodeRuntimeVO> cancelDownload() {
        return Result.success(service.cancelDownload());
    }

    /** 卸载运行时（宿主 node 不受影响）。 */
    @DeleteMapping
    public Result<NodeRuntimeVO> uninstall() {
        return Result.success(service.uninstall());
    }
}
