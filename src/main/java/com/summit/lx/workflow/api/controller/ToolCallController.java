package com.summit.lx.workflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.shared.vo.ToolCallVO;
import com.summit.lx.toolcall.api.dto.ChoiceAnswersCommand;
import com.summit.lx.toolcall.api.dto.ChoiceAnswersReceipt;
import com.summit.lx.toolcall.application.service.ToolCallService;
import com.summit.lx.workflow.application.decision.ChoiceAnswersService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 工具调用查询与批量选择题提交接口（单卡审批与作答统一由 {@code POST /sessions/{id}/interactions/{interactionId}} 承接）。
 */
@RestController
@RequestMapping("/tool-call")
@RequiredArgsConstructor
@Tag(name = "tool-call接口", description = "工具调用查询与批量选择题提交")
public class ToolCallController {

    private final ToolCallService toolCallService;
    private final ChoiceAnswersService choiceAnswersService;

    @Operation(summary = "一次提交同组全部选择答案")
    @PostMapping("/choice-answers")
    public Result<ChoiceAnswersReceipt> answerChoices(@RequestBody ChoiceAnswersCommand request) {
        return Result.success(choiceAnswersService.submit(request));
    }

    /** 按 {@code toolCallId} 查询聚合视图（前端收到 {@code CARD_PENDING} 后拉取卡片载荷）。 */
    @Operation(summary = "按 id 查询工具调用")
    @GetMapping("/{toolCallId}")
    public Result<ToolCallVO> findById(@PathVariable String toolCallId) {
        return Result.success(toolCallService.findById(toolCallId).orElse(null));
    }

    /** 按会话查询工具调用列表（按创建顺序升序）。 */
    @Operation(summary = "按会话查询工具调用列表")
    @GetMapping("/query")
    public Result<List<ToolCallVO>> listByConversation(@RequestParam Long conversationId) {
        return Result.success(toolCallService.listByConversationId(conversationId));
    }
}
