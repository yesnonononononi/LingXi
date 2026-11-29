package com.summit.dp.workflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.workflow.api.request.LineReviewRequest;
import com.summit.dp.workflow.application.chat.ChatAcceptanceVO;
import com.summit.dp.workflow.application.linereview.LineReviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 行评论送审接口：把文件预览里写的若干行评论交给指定会话的 agent。
 *
 * <p>与 {@code /a/completion/commands} 同形态：同步受理、异步执行、不建流 —— 结果通过
 * 会话级事件流与历史接口呈现，前端切到目标会话即可看到。</p>
 */
@RestController
@RequestMapping("/a/line-review")
@Tag(name = "行评论评审", description = "把文件行评论交给 agent 处理")
public class LineReviewController {

    private final LineReviewService reviews;

    public LineReviewController(LineReviewService reviews) {
        this.reviews = reviews;
    }

    @Operation(summary = "提交行评论（同步受理、异步执行）")
    @PostMapping
    public Result<ChatAcceptanceVO> review(@RequestBody LineReviewRequest request) {
        return reviews.review(request);
    }
}
