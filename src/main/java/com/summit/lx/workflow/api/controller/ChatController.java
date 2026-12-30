package com.summit.lx.workflow.api.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.session.domain.model.ChatInputSchema;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.ContextCompactionVO;
import com.summit.lx.workflow.api.request.ChatRequest;
import com.summit.lx.workflow.api.request.PendingOrderRequest;
import com.summit.lx.workflow.application.chat.*;
import com.summit.lx.workflow.application.compact.ContextCompactionService;
import com.summit.lx.workflow.application.input.ResumeSupplementCommand;
import com.summit.lx.workflow.application.input.ResumeSupplementService;
import com.summit.lx.workflow.application.pending.PendingAttachmentContent;
import com.summit.lx.workflow.application.pending.PendingTaskSnapshot;
import com.summit.lx.workflow.application.pending.PendingTaskUpdate;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequestMapping("/a")
@Tag(name = "chat接口", description = "会话聊天入口")
public class ChatController {
    private final ChatService chatService;
    private final ResumeSupplementService resumeSupplementService;
    private final ContextCompactionService contextCompactionService;
    /** 界面 maxlength 与后端校验同源，只能下发它算出的上限。 */
    private final ChatInputRules chatInputRules;
    /** 结构化输入 Schema 的多态反序列化：唯一读 JSON 字符串的位置。 */
    private final ObjectMapper objectMapper;

    public ChatController(ChatService chatService, ResumeSupplementService resumeSupplementService,
                          ContextCompactionService contextCompactionService, ChatInputRules chatInputRules,
                          ObjectMapper objectMapper) {
        this.chatService = chatService;
        this.resumeSupplementService = resumeSupplementService;
        this.contextCompactionService = contextCompactionService;
        this.chatInputRules = chatInputRules;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/completion/limits")
    public Result<ChatLimitsVO> limits() {
        return Result.success(new ChatLimitsVO(SessionMessage.MAX_IMAGE_COUNT, chatInputRules.maxChars()));
    }

    @Operation(summary = "受理聊天请求或加入待发送队列")
    @PostMapping(value = "/completion/commands", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ChatAcceptanceVO> acceptCommand(@ModelAttribute ChatRequest chatRequest,
                                                  HttpServletRequest request) {
        return chatService.acceptCommand(command(chatRequest, imageAddresses(request)));
    }

    @GetMapping("/completion/{sessionId}/pending")
    public Result<PendingTaskSnapshot> pendingCommands(@PathVariable long sessionId) {
        return Result.success(chatService.pendingCommands(sessionId));
    }

    @DeleteMapping("/completion/{sessionId}/pending/{pendingId}")
    public Result<Void> cancelPendingCommand(@PathVariable long sessionId, @PathVariable String pendingId) {
        chatService.cancelPendingCommand(sessionId, pendingId);
        return Result.success();
    }
    @PostMapping("/completion/{sessionId}/pending/dispatch")
    public Result<Void> dispatchPendingCommandNow(@PathVariable long sessionId) {
        chatService.dispatchPendingCommandNow(sessionId);
        return Result.success();
    }

    @PostMapping("/completion/{sessionId}/pending/resume")
    public Result<Void> resumePendingCommands(@PathVariable long sessionId) {
        chatService.resumePendingCommands(sessionId);
        return Result.success();
    }

    /**
     * 重排队列：请求体是这条会话队列的全量 id 顺序。
     *
     * <p>客户端列表过期（期间有人撤销或被派发）会得到业务错误提示，
     * 前端随即回查真实顺序，用户再拖一次即可 —— 拒绝必须留有重试路径。</p>
     */
    @Operation(summary = "调整待发送队列顺序")
    @PutMapping("/completion/{sessionId}/pending/order")
    public Result<Void> reorderPendingCommands(@PathVariable long sessionId,
                                               @RequestBody PendingOrderRequest request) {
        chatService.reorderPendingCommands(sessionId, request.ids());
        return Result.success();
    }

    /** 单条「继续」：只放行这一条，不把队列里别的失败任务一起带上。 */
    @Operation(summary = "让某一条待发送消息继续发送")
    @PostMapping("/completion/{sessionId}/pending/{pendingId}/confirm")
    public Result<Void> confirmPendingCommand(@PathVariable long sessionId, @PathVariable String pendingId) {
        chatService.confirmPendingCommand(sessionId, pendingId);
        return Result.success();
    }

    /**
     * 原地修改一条待发送消息：文本、保留哪些已上传图片、再补哪些新图，以及执行体 / {@code /plan} 开关。
     *
     * <p>{@code keepAttachmentIds} 缺省 = 附件不动；显式给出 = 只保留列出的那些（空表示全丢）。
     * 用「缺省」而不是「空列表」表达「不动」，是因为表单里漏传字段与传空值在
     * 客户端几乎无法可靠区分，而误判成「全丢」会直接删掉用户刚传的图。</p>
     *
     * <p>{@code attachmentIds} 是这次编辑新 @ 的会话文档附件：服务端提取正文后追加到正文末尾，
     * 与入队同一条路径，编辑态不会出现「文件传上去了、正文里没有」的空转。</p>
     *
     * <p>{@code agentId} / {@code plan} 反过来是**必填的整笔覆盖**：
     * 编辑面板总能算出当前界面的选择，把它们做成可选只会让「没传」与「清空」混为一谈，
     * 于是界面上显示的配置与真正派发的配置悄悄不一致。空串表示不指定（用 Agent 预设或会话默认）。
     * 模型不在其中：本轮模型只由服务端记录解析，排队时不存模型快照。</p>
     */
    @Operation(summary = "原地修改待发送消息")
    @PutMapping(value = "/completion/{sessionId}/pending/{pendingId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<Void> updatePendingCommand(@PathVariable long sessionId, @PathVariable String pendingId,
                                             @RequestParam(required = false) String input,
                                             @RequestParam(required = false) List<String> keepAttachmentIds,
                                             @RequestParam(required = false) List<String> attachmentIds,
                                             @RequestParam(name = "image", required = false) List<MultipartFile> images,
                                             @RequestParam String agentId,
                                             @RequestParam(defaultValue = "false") boolean plan) {
        chatService.updatePendingCommand(sessionId, pendingId, new PendingTaskUpdate(
                input, keepAttachmentIds, images, attachmentIds,
                plan, parseOptionalId(agentId, "执行体标识不合法")));
        return Result.success();
    }

    /** 表单里的空串表示「不指定」，不能当成 0 或解析失败。 */
    private static Long parseOptionalId(String raw, String err) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException invalid) {
            throw new ClientException(err + ": " + raw);
        }
    }

    /**
     * 读取一条排队附件的原字节：面板缩略图与「回填编辑」共用。
     *
     * <p>走独立接口而不是塞进快照：快照每秒轮询，图片字节必须按需懒加载。</p>
     */
    @Operation(summary = "读取待发送图片")
    @GetMapping("/completion/{sessionId}/pending/{pendingId}/attachments/{attachmentId}")
    public ResponseEntity<byte[]> pendingAttachment(@PathVariable long sessionId, @PathVariable String pendingId,
                                                    @PathVariable String attachmentId) {
        PendingAttachmentContent content = chatService.readPendingAttachment(sessionId, pendingId, attachmentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.mime()))
                .body(content.data());
    }

    /**
     * 重发：按 checkpoint 编辑当时那条提问的正文与附件再发一次。
     *
     * <p>{@code messageId} 指明改哪条历史提问，{@code input} 是新正文，{@code keepAttachmentIds}
     * 决定原提问的附件保留哪些（缺省 = 全部保留；显式空 = 全部丢弃），{@code attachment} 是新增的图片或文档文件
     * （类别由服务端按白名单判定，请求不声明）；该轮及其之后的历史会被作废。
     * 与 {@link #acceptCommand} 同形态：同步受理、异步执行、不建流。</p>
     *
     * <p>附件标识没有逗号，{@code @RequestParam} 的列表绑定不会把它切碎 —— 与 {@code imageUrl}
     * （Data URL 内含逗号，必须按原始参数值读）是两回事。</p>
     */
    @Operation(summary = "编辑历史提问后重发（同步受理）")
    @PostMapping(value = "/completion/resend", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ChatAcceptanceVO> resend(@RequestParam(required = false) String input,
                                           @RequestParam(required = false) Long sessionId,
                                           @RequestParam(required = false) Long messageId,
                                           @RequestParam(required = false) List<String> keepAttachmentIds,
                                           @RequestParam(name = "attachment", required = false)
                                           List<MultipartFile> attachments) {
        return chatService.resend(new ResendCommand(messageId, sessionId, input, keepAttachmentIds, attachments));
    }

    /**
     * 订阅会话事件流：前端切回某个会话时用它重新挂载。
     *
     * <p>只投递挂上之后的事件。切走期间的缺口由前端回查会话历史对齐 ——
     * 服务端不做回放，实时通道与历史接口各管一段，不重复承担一致性。</p>
     */
    @Operation(summary = "订阅会话事件流（切回会话时重新挂载）")
    @GetMapping(value = "/completion/{sessionId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribe(@PathVariable Long sessionId) {
        return chatService.subscribeSession(sessionId);
    }

    @Operation(summary = "暂停当前会话")
    @PostMapping("/completion/{sessionId}/suspend")
    public Result<Void> suspend(@PathVariable Long sessionId) {
        return chatService.suspend(sessionId);
    }

    /**
     * 手工压缩会话上下文（输入栏 {@code /compact}）：压完回执最新用量与新审计结果。
     *
     * <p>{@code body} 只是为了把「用户带着正文发了这条命令」判成拒绝：命令本身没有参数，
     * 带上正文说明他期待的是「按这段要求压缩」，而本能力不支持，静默丢弃就是吞字。
     * 前端也做同样校验，两边口径一致 —— 只在前端拦，绕过界面就没人管了。</p>
     */
    @Operation(summary = "手工压缩会话上下文并重算用量审计")
    @PostMapping("/completion/{sessionId}/compact")
    public Result<ContextCompactionVO> compactContext(@PathVariable long sessionId,
                                                      @RequestParam(required = false) String body) {
        return Result.success(contextCompactionService.compact(sessionId, body));
    }

    /**
     * 恢复当前会话最近暂停的执行。
     *
     * <p>带补充正文时回执是补充消息标识；不带时只表示受理成功 —— 真正的恢复由协调器异步派发，
     * 执行状态仍以事件流与回查为准。回执文案只属于接口层，服务层不产出界面文案。</p>
     */
    @Operation(summary = "恢复当前会话最近暂停的执行")
    @PostMapping("/completion/{sessionId}/resume")
    public Result<String> resume(@PathVariable Long sessionId,
                                 @RequestBody(required = false) ResumeSupplementCommand supplement) {
        if (supplement != null) {
            return Result.success(resumeSupplementService.accept(sessionId, supplement));
        }
        chatService.resume(sessionId);
        return Result.success("已受理，正在恢复");
    }

    /** 请求 → 命令：{@code /plan} 开关与工作树意图由请求显式声明。团队按会话绑定取值。 */
    private ChatCommand command(ChatRequest request, List<String> imageUrls) {
        return new ChatCommand(request.input(),
                // 本轮模型不由请求声明：一律由服务端记录（Agent 绑定 / 显式跟随默认模型 / 单例默认模型）解析，
                // 采信请求带来的 modelId 等于让输入栏的展示回落值变成真实选择。
                // 执行身份也不由请求声明（同模型）：团队指挥者 / 会话 executor_agent_id / 默认智能体才是真源。
                new ChatCommand.Target(request.sessionId(), null, request.cwd(),
                        request.messageId(), worktreeIntent(request)),
                Boolean.TRUE.equals(request.plan()),
                ChatCommand.Attachments.of(request.draftImageIds(), imageUrls, request.attachmentIds()),
                inputSchemas(request.inputSchemas()),
                request.commandId()
        );
    }

    /** 工作树创建意图：没给分支名就是没有意图；「是否新建分支」缺省为否（复用已有分支）。 */
    private static ChatCommand.WorktreeIntent worktreeIntent(ChatRequest request) {
        String branch = request.worktreeBranch();
        if (branch == null || branch.isBlank()) {
            return null;
        }
        return new ChatCommand.WorktreeIntent(branch, Boolean.TRUE.equals(request.worktreeCreateBranch()));
    }

    /**
     * 解析表单里的 {@code inputSchemas}：空串视为不带 Schema。
     *
     * <p>Schema 自身的约束在它的构造点校验并抛 {@link ClientException}，Jackson 会把该异常包在
     * 反序列化异常里；这里把业务原话原样透出，用户才能知道是哪一条评论不合法。其余解析失败
     * （不是合法 JSON、未知 type）一律归为格式不合法。</p>
     */
    private List<ChatInputSchema> inputSchemas(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            List<ChatInputSchema> parsed = objectMapper.readValue(raw, new TypeReference<>() {
            });
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (JsonProcessingException invalid) {
            if (invalid.getCause() instanceof ClientException domain) {
                throw domain;
            }
            throw new ClientException("inputSchemas 格式不合法");
        }
    }

    /**
     * 图片地址按原始参数值读，不走 {@code List<String>} 绑定。
     *
     * <p>『单个值』的参数在绑定阶段会被 Spring 当成一个字符串再转成列表，而字符串转集合是
     * <b>按逗号切</b> 的 —— Data URL 的 `data:image/png;base64,xxx` 会被切成
     * `data:image/png;base64` 和正文两段，前者既不是合法 Data URL 也不是可用地址。
     * {@code getParameterValues} 拿到的是原样的多值数组，不做任何格式推断。</p>
     */
    private static List<String> imageAddresses(HttpServletRequest request) {
        String[] values = request.getParameterValues("imageUrl");
        return values == null || values.length == 0 ? List.of() : List.of(values);
    }
}
