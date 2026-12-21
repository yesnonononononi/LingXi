package com.summit.dp.speech.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.speech.application.service.LocalSpeechModelService;
import com.summit.dp.speech.application.vo.LocalSpeechOverviewVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 本地语音推理运行时的装卸接口。
 *
 * <p>运行时与模型是两条独立生命周期：它可以先于模型装好、也可以只卸它不碰模型，
 * 所以单开一个前缀，不与 {@code /speech/local-models/{id}} 抢路径。</p>
 */
@RestController
@RequestMapping("/speech/local-runtime")
@RequiredArgsConstructor
public class LocalSpeechRuntimeController {

    private final LocalSpeechModelService service;

    /** 安装当前平台的推理运行时。 */
    @PostMapping("/download")
    public Result<LocalSpeechOverviewVO> install() {
        return Result.success(service.installRuntime());
    }

    /** 取消进行中的运行时下载。 */
    @DeleteMapping("/download")
    public Result<LocalSpeechOverviewVO> cancelDownload() {
        return Result.success(service.cancelRuntimeDownload());
    }

    /** 卸载推理运行时（已安装的模型保留）。 */
    @DeleteMapping
    public Result<LocalSpeechOverviewVO> uninstall() {
        return Result.success(service.uninstallRuntime());
    }
}
