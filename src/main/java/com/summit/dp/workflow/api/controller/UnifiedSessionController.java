package com.summit.dp.workflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.toolcall.api.dto.ToolCallDecisionReceipt;
import com.summit.dp.workflow.application.session.UnifiedSessionFacade;
import com.summit.dp.workflow.application.session.contract.SessionApiRequests;
import com.summit.dp.workflow.application.session.contract.SessionSnapshot;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 统一会话接口入口：桌面端与 CLI 共用同一套 REST + 会话级 SSE 契约。
 */
@RestController
@RequestMapping("/sessions")
@RequiredArgsConstructor
@Tag(name = "统一 sessions 接口", description = "多端复用的统一会话与流式事件入口")
public class UnifiedSessionController {

    private final UnifiedSessionFacade facade;

    @Operation(summary = "创建或幂等取回会话")
    @PostMapping
    public Result<SessionSnapshot> create(@RequestBody(required = false) SessionApiRequests.CreateSessionRequest request) {
        return Result.success(facade.create(request));
    }

    @Operation(summary = "列出会话（支持 ?cwd= 过滤）")
    @GetMapping
    public Result<List<SessionSnapshot>> list(@RequestParam(required = false) String cwd,
                                              @RequestParam(required = false) Integer page,
                                              @RequestParam(required = false) Integer pageSize) {
        return Result.success(facade.list(cwd, page, pageSize));
    }

    @Operation(summary = "加载会话快照")
    @GetMapping("/{id}")
    public Result<SessionSnapshot> load(@PathVariable long id) {
        return Result.success(facade.load(id));
    }

    @Operation(summary = "从指定轮次分叉会话")
    @PostMapping("/{id}/fork")
    public Result<SessionSnapshot> fork(@PathVariable long id,
                                        @RequestBody SessionApiRequests.ForkSessionRequest request) {
        return Result.success(facade.fork(id, request));
    }

    @Operation(summary = "删除会话")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id) {
        facade.delete(id);
        return Result.success();
    }

    @Operation(summary = "更新会话级配置（mode / modelId / permissionMode）")
    @PatchMapping("/{id}/config")
    public Result<SessionSnapshot> patchConfig(@PathVariable long id,
                                               @RequestBody(required = false) SessionApiRequests.ConfigPatchRequest request) {
        return Result.success(facade.patchConfig(id, request));
    }

    @Operation(summary = "受理对话轮次（同步返回 turnId，流式事件走 /events）")
    @PostMapping("/{id}/prompt")
    public Result<SessionApiRequests.PromptAcceptedResponse> prompt(@PathVariable long id,
                                                                    @RequestBody SessionApiRequests.PromptRequest request) {
        return Result.success(facade.prompt(id, request));
    }

    @Operation(summary = "订阅会话级统一 SSE 事件流")
    @GetMapping(value = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable long id) {
        return facade.events(id);
    }

    @Operation(summary = "中断当前正在执行的轮次")
    @PostMapping("/{id}/cancel")
    public Result<Void> cancel(@PathVariable long id) {
        facade.cancel(id);
        return Result.success();
    }

    @Operation(summary = "响应权限审批或结构化提问")
    @PostMapping("/{id}/interactions/{interactionId}")
    public Result<ToolCallDecisionReceipt> respondInteraction(
            @PathVariable long id,
            @PathVariable String interactionId,
            @RequestBody SessionApiRequests.InteractionResponseRequest request) {
        return Result.success(facade.respondInteraction(id, interactionId, request));
    }
}
