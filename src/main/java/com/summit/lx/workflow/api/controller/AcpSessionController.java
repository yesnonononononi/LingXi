package com.summit.lx.workflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.workflow.application.acp.AcpSessionFacade;
import com.summit.lx.acp.contract.AcpHistoryPage;
import com.summit.lx.acp.contract.AcpRequests;
import com.summit.lx.acp.contract.SessionSnapshot;
import com.summit.lx.toolcall.api.dto.ToolCallDecisionReceipt;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * ACP 同构统一接口入口：桌面端与 {@code lx acp} 桥接器共用同一套 REST + 会话级 SSE 契约。
 */
@RestController
@RequestMapping("/sessions")
@RequiredArgsConstructor
@Tag(name = "ACP sessions 接口", description = "ACP v1 语义同构的统一会话与流式事件入口")
public class AcpSessionController {

    private final AcpSessionFacade facade;

    @Operation(summary = "创建或幂等取回会话")
    @PostMapping
    public Result<SessionSnapshot> create(@RequestBody(required = false) AcpRequests.CreateSessionRequest request) {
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
                                        @RequestBody AcpRequests.ForkSessionRequest request) {
        return Result.success(facade.fork(id, request));
    }

    @Operation(summary = "删除会话")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id) {
        facade.delete(id);
        return Result.success();
    }

    @Operation(summary = "设置会话标题")
    @PatchMapping("/{id}/title")
    public Result<SessionSnapshot> setTitle(@PathVariable long id,
                                            @RequestBody(required = false) AcpRequests.SetTitleRequest request) {
        return Result.success(facade.rename(id, request == null ? null : request.title()));
    }

    @Operation(summary = "更新会话级配置（modelId / permissionMode）")
    @PatchMapping("/{id}/config")
    public Result<SessionSnapshot> patchConfig(@PathVariable long id,
                                               @RequestBody(required = false) AcpRequests.ConfigPatchRequest request) {
        return Result.success(facade.patchConfig(id, request));
    }

    @Operation(summary = "受理对话轮次（同步返回 turnId，流式事件走 /events）")
    @PostMapping("/{id}/prompt")
    public Result<AcpRequests.PromptAcceptedResponse> prompt(@PathVariable long id,
                                                             @RequestBody AcpRequests.PromptRequest request) {
        return Result.success(facade.prompt(id, request));
    }

    @Operation(summary = "一页会话历史（session/load 回放内容）")
    @GetMapping("/{id}/history")
    public Result<AcpHistoryPage> history(@PathVariable long id,
                                          @RequestParam(required = false) String cursor,
                                          @RequestParam(required = false) Integer size) {
        return Result.success(facade.history(id, cursor, size));
    }

    @Operation(summary = "订阅会话级 ACP SSE 事件流")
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
            @RequestBody AcpRequests.InteractionResponseRequest request) {
        return Result.success(facade.respondInteraction(id, interactionId, request));
    }
}
