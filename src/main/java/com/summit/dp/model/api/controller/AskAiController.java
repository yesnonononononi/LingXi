package com.summit.dp.model.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.model.api.dto.AskAiRequest;
import com.summit.dp.model.application.service.AskAiService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 选中文本问 AI：一次问答不建会话，也不写入任何聊天记录。 */
@RestController
@RequestMapping("/model")
@RequiredArgsConstructor
public class AskAiController {

    private final AskAiService service;

    @PostMapping("/ask-ai")
    public Result<String> ask(@RequestBody AskAiRequest request) {
        return Result.success(service.interpret(request.toQuery()));
    }
}
