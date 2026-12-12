package com.summit.dp.speech.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.speech.api.dto.SpeechSynthesizeRequest;
import com.summit.dp.speech.application.service.SpeechService;
import com.summit.dp.speech.application.vo.SpeechAudioVO;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 语音能力：朗读一条回复、把一段录音转成文本。 */
@RestController
@RequestMapping("/speech")
@RequiredArgsConstructor
public class SpeechController {

    private final SpeechService service;

    @PostMapping("/synthesize")
    public Result<SpeechAudioVO> synthesize(@RequestBody SpeechSynthesizeRequest request) {
        return Result.success(service.synthesize(request == null ? null : request.text()));
    }

    @PostMapping(value = "/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<String> transcribe(@RequestParam("file") MultipartFile file) {
        return Result.success(service.transcribe(file));
    }
}
