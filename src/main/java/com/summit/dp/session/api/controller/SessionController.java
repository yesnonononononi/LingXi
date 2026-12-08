package com.summit.dp.session.api.controller;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.api.dto.SessionBatchDeleteRequest;
import com.summit.dp.session.api.dto.SessionDraftRequest;
import com.summit.dp.session.api.dto.SessionRequest;
import com.summit.dp.session.application.command.SessionCommand;
import com.summit.dp.session.application.service.SessionAttachmentService;
import com.summit.dp.session.application.service.SessionBootstrapService;
import com.summit.dp.session.application.service.SessionDraftService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.SessionDraftImage;
import com.summit.dp.shared.vo.*;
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
     */
    @PostMapping("/create")
    public Result<SessionVO> create(@RequestBody SessionRequest sessionRequest) {
        return sessionService.ensureDraft(
                sessionRequest.name(),
                sessionRequest.workspaceId(),
                sessionRequest.teamId()
        );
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
        return sessionService.update(new SessionCommand(request.id(), request.name(), null));
    }

    /**
     * 换绑会话的协作团队（前端团队下拉框选中的同步落点）。
     *
     * <p>{@code teamId} 不传或传空表示解绑，回到非团队会话。</p>
     */
    @PostMapping("/{id}/team")
    public Result<Void> bindTeam(@PathVariable Long id, Long teamId) {
        return sessionService.bindTeam(id, teamId);
    }
}
