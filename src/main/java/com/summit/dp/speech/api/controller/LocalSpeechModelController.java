package com.summit.dp.speech.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.speech.application.service.LocalSpeechModelService;
import com.summit.dp.speech.application.vo.LocalSpeechOverviewVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 本地语音识别模型与推理运行时管理接口。 */
@RestController
@RequestMapping("/speech/local-models")
@RequiredArgsConstructor
public class LocalSpeechModelController {

    private final LocalSpeechModelService service;

    @GetMapping
    public Result<LocalSpeechOverviewVO> list() {
        return Result.success(service.overview());
    }

    @PostMapping("/{id}/download")
    public Result<LocalSpeechOverviewVO> startDownload(@PathVariable("id") String id) {
        return Result.success(service.startDownload(id));
    }

    @DeleteMapping("/{id}/download")
    public Result<LocalSpeechOverviewVO> cancelDownload(@PathVariable("id") String id) {
        return Result.success(service.cancelDownload(id));
    }

    @DeleteMapping("/{id}")
    public Result<LocalSpeechOverviewVO> deleteModel(@PathVariable("id") String id) {
        return Result.success(service.deleteModel(id));
    }
}
