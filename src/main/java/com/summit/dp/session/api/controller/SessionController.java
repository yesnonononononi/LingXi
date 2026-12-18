package com.summit.dp.session.api.controller;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.api.dto.ExecutionBindingRequest;
import com.summit.dp.session.api.dto.SessionBatchDeleteRequest;
import com.summit.dp.session.api.dto.SessionDraftRequest;
import com.summit.dp.session.api.dto.SessionExecutionBindingSpec;
import com.summit.dp.session.api.dto.SessionRequest;
import com.summit.dp.session.api.dto.SubmitModeRequest;
import com.summit.dp.session.application.command.SessionCommand;
import com.summit.dp.session.application.service.SessionAttachmentService;
import com.summit.dp.session.application.service.SessionBootstrapService;
import com.summit.dp.session.application.service.SessionDraftService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.SessionDraftImage;
import com.summit.dp.session.domain.model.SessionExecutionBinding;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.*;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/session")
@RequiredArgsConstructor
public class SessionController {
    private final SessionService sessionService;
    /** v3 bootstrap 装配入口（重连显式同步）。 */
    private final SessionBootstrapService sessionBootstrapService;
    /** 草稿读写：落磁盘文件，与库内会话元数据分开。 */
    private final SessionDraftService sessionDraftService;
    /** 文档/文本附件上传与读取：落盘为无意义标识，绝不向前端暴露真实路径。 */
    private final SessionAttachmentService sessionAttachmentService;

    /**
     * 预建/取回本工作空间的草稿会话（前端点「新会话」时调用）。
     *
     * <p>幂等：同一工作空间重复调用返回同一条会话，因此前端刷新、切工作空间都不会堆出空会话。</p>
     *
     * <p>新建会话不携带团队（无全局团队，残留团队曾是跨会话污染的主路径）；
     * {@code executionBinding} 只在用户显式选了单 Agent / 档位时才有值。</p>
     */
    @PostMapping("/create")
    public Result<SessionVO> create(@RequestBody SessionRequest sessionRequest) {
        SessionExecutionBindingSpec spec = sessionRequest.executionBinding();
        SessionExecutionBinding binding = new SessionExecutionBinding(
                sessionRequest.teamId(),
                spec == null ? null : parseNullableId(spec.executorAgentId(), "executorAgentId"),
                spec == null ? null : parsePermissionMode(spec.permissionMode(), "permissionMode"));
        return sessionService.ensureDraft(sessionRequest.name(), sessionRequest.workspaceId(), binding);
    }

    /**
     * 读会话草稿：没有草稿时返回空正文 + 空图片，不返回 404。
     *
     * @param id 会话 id
     */
    @GetMapping("/{id}/draft")
    public Result<SessionDraftVO> draft(@PathVariable Long id) {
        return sessionDraftService.read(id);
    }

    /**
     * 整笔覆盖会话草稿；正文与图片都为空等价于清空。
     *
     * @param id      会话 id
     * @param request 草稿内容
     */
    @PutMapping("/{id}/draft")
    public Result<Void> saveDraft(@PathVariable Long id, @RequestBody(required = false) SessionDraftRequest request) {
        SessionDraftRequest body = request == null ? new SessionDraftRequest("", List.of()) : request;
        return sessionDraftService.save(id, body.text(), toDraftImages(body.images()));
    }

    /** 入参图片转领域值对象：空集合与 null 同义，都不挂图。 */
    private static List<SessionDraftImage> toDraftImages(List<SessionDraftImageVO> images) {
        if (images == null || images.isEmpty()) {
            return List.of();
        }
        return images.stream()
                .filter(Objects::nonNull)
                .map(image -> new SessionDraftImage(image.id(), image.name()))
                .toList();
    }

    /**
     * 上传一张草稿图片：先落盘，返回可回传的标识。
     *
     * <p>字段名固定为 {@code image}（单文件）。图片字节不进请求正文，发送时只传标识。</p>
     *
     * @param id    会话 id
     * @param image 表单里的图片
     */
    @PostMapping(value = "/{id}/draft/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<SessionDraftImageVO> uploadDraftImage(@PathVariable Long id,
                                                        @RequestParam("image") MultipartFile image) {
        return sessionDraftService.uploadImage(id, image);
    }

    /**
     * 删除一张草稿图片：用户从输入区移除时调用。
     *
     * <p>必须真删字节：上传张数上限数的是草稿目录里的文件数，只删界面条目就会让额度被孤儿文件占着，
     * 用户删完图再传反而被上限拦下。</p>
     *
     * @param id      会话 id
     * @param imageId 图片标识
     */
    @DeleteMapping("/{id}/draft/images/{imageId}")
    public Result<Void> deleteDraftImage(@PathVariable Long id, @PathVariable String imageId) {
        return sessionDraftService.deleteImage(id, imageId);
    }

    /**
     * 读草稿图片的原始字节：输入区缩略图与发送前的回看都用它。
     *
     * <p>图片已被发送或清理时回 404 —— 那是一个可判定的「不在了」，
     * 落进兜底 handler 会变成误导人的 500「系统繁忙」。</p>
     *
     * @param id      会话 id
     * @param imageId 图片标识
     */
    @GetMapping("/{id}/draft/images/{imageId}")
    public ResponseEntity<byte[]> draftImage(@PathVariable Long id, @PathVariable String imageId) {
        return sessionDraftService.readImage(id, imageId)
                .map(content -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(content.mime()))
                        .body(content.data()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * 上传一个文档或纯文本附件：先落盘，返回可回传的无意义标识。
     *
     * <p>字段名固定为 {@code file}（单文件），绝不返回服务端路径。</p>
     */
    @PostMapping(value = "/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<SessionAttachmentVO> uploadAttachment(@PathVariable Long id,
                                                        @RequestParam("file") MultipartFile file) {
        return sessionAttachmentService.upload(id, file);
    }

    /**
     * 读取已上传文档/文本附件的原始字节。
     *
     * <p>附件已被发送消费或清理时回 404，避免落进全局兜底变成 500。</p>
     */
    @GetMapping("/{id}/attachments/{attachmentId}")
    public ResponseEntity<byte[]> readAttachment(@PathVariable Long id, @PathVariable String attachmentId) {
        return sessionAttachmentService.read(id, attachmentId)
                .map(content -> {
                    ContentDisposition disposition = (content.mime() != null && content.mime().startsWith("image/")
                            ? ContentDisposition.inline()
                            : ContentDisposition.attachment())
                            .filename(content.name(), StandardCharsets.UTF_8)
                            .build();
                    return ResponseEntity.ok()
                            .contentType(MediaType.parseMediaType(content.mime()))
                            .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                            .body(content.data());
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/list")
    public Result<PageResult<SessionVO>> list(Integer page, Integer pageSize) {
        return sessionService.list(page, pageSize);
    }

    @GetMapping("/{id}/messages")
    public Result<SessionMessagePageVO> messages(@PathVariable Long id, String cursor, Integer size) {
        return sessionService.messages(id, cursor, size);
    }

    /**
     * 会话树：一次返回根会话 + 其下全部子会话（平铺列表）。
     * 传根会话 id 或子会话 id 都可以，后端自动解析出真正的根会话；
     * 子会话详情按子会话 id 再请求 /session/{id}/messages。
     */
    @GetMapping("/{id}/tree")
    public Result<SessionTreeVO> tree(@PathVariable Long id) {
        return sessionService.tree(id);
    }

    /**
     * v3 bootstrap 显式同步：前端收到 {@code STREAM_READY} 后调用一次，拿持久化状态与实时帧合并。
     *
     * <p>信封内容见 {@link SessionBootstrapVO}（会话树 / 历史首屏 / 未决卡片 / 进行中轮次 /
     * 进行中或挂起执行）。翻页仍走 {@code /session/{id}/messages}；本接口只在重连时各调一次，
     * 不承担分页。</p>
     *
     * @param rootSessionId 根会话 id（或任意子会话 id，内部解析为根）
     */
    @GetMapping("/{rootSessionId}/bootstrap")
    public Result<SessionBootstrapVO> bootstrap(@PathVariable Long rootSessionId) {
        return Result.success(sessionBootstrapService.bootstrap(rootSessionId));
    }

    /** 删除会话；只接受 DELETE 的理由见 {@code AgentController#delById}。 */
    @DeleteMapping("/del")
    public Result<Void> del(Long id) {
        return sessionService.del(id);
    }

    /**
     * 批量删除会话树（侧栏「批量操作」的落点）。
     *
     * <p>用 POST + body 而不是 {@code GET /session/del?a=1&b=2}：勾选数量不设上限，
     * URL 长度会成为硬约束，且 GET 带删除语义本身就不该出现在日志/代理缓存里。</p>
     *
     * @param request 待删会话 id 列表（字符串形态，避免雪花 id 经 JSON 数字丢精度）
     */
    @Operation(summary = "批量删除会话")
    @PostMapping("/batch-del")
    public Result<SessionBatchDeleteVO> batchDel(@RequestBody SessionBatchDeleteRequest request) {
        return sessionService.batchDel(request == null ? null : request.ids());
    }

    @PostMapping("/clear")
    public Result<Integer> clear() {
        return sessionService.clearAll();
    }
    @GetMapping("/{id}")
    public Result<SessionVO> findById(@PathVariable Long id) {
        return sessionService.findById(id);
    }
    @PostMapping("/update")
    public Result<Void> update(@RequestBody SessionRequest request) {
        return sessionService.update(new SessionCommand(request.id(), request.name()));
    }

    /**
     * 整笔覆盖会话的执行绑定（团队 / 单 Agent / 权限档位）；空字段即清空该维。
     *
     * <p>三个字段共用后端的执行锁（{@code CREATED}/{@code RUNNING}/{@code SUSPENDED} 一律拒绝），
     * 与删除会话同一份判据；失败走全局处理器转非成功码，前端按 {@code classifyResult} 判。</p>
     *
     * @param id      会话 id
     * @param request 三字段整笔覆盖的入参
     * @return 改写后的会话视图
     */
    @PutMapping("/{id}/execution-binding")
    public Result<SessionVO> updateExecutionBinding(@PathVariable Long id,
                                                    @RequestBody ExecutionBindingRequest request) {
        ExecutionBindingRequest body = request == null
                ? new ExecutionBindingRequest(null, null, null) : request;
        return sessionService.updateExecutionBinding(id, new SessionExecutionBinding(
                parseNullableId(body.teamId(), "teamId"),
                parseNullableId(body.executorAgentId(), "executorAgentId"),
                parsePermissionMode(body.permissionMode(), "permissionMode")));
    }

    /**
     * 切换会话的发送意图（AUTO / PLAN / ASK）；<b>不上锁</b>。
     *
     * @param id      会话 id
     * @param request 目标意图
     * @return 改写后的会话视图
     */
    @PutMapping("/{id}/submit-mode")
    public Result<SessionVO> updateSubmitMode(@PathVariable Long id,
                                              @RequestBody SubmitModeRequest request) {
        return sessionService.updateSubmitMode(id, SubmitMode.parseStrict(request == null ? null : request.submitMode()));
    }

    /**
     * 雪花 id 以字符串下发，入口处转回 {@code Long}；空串与 null 同义（未选）。
     *
     * @param raw    字符串形态的 id
     * @param field  字段名（仅用于错误文案）
     * @return 解析出的 id；空值为 {@code null}
     */
    private static Long parseNullableId(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            throw new ClientException(field + " 格式不正确: " + raw);
        }
    }

    /**
     * 权限档位名转枚举：不可选档位（只读审阅）在此就拒，不等到领域层。
     *
     * @param raw   档位名；空值表示用默认档
     * @param field 字段名（仅用于错误文案）
     * @return 档位枚举；空值为 {@code null}（由领域记录类归一到默认档）
     */
    private static AgentPermissionMode parsePermissionMode(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return AgentPermissionMode.parseSelectableStrict(raw);
        } catch (IllegalArgumentException e) {
            throw new ClientException(field + " 不支持: " + raw);
        }
    }
}
