package com.summit.dp.session.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.session.application.port.SessionDraftImageStore.DraftImageContent;
import com.summit.dp.session.application.port.SessionDraftImageStore.DraftStoredImage;
import com.summit.dp.session.application.port.SessionDraftStore;
import com.summit.dp.session.domain.model.SessionDraft;
import com.summit.dp.session.domain.model.SessionDraftImage;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.shared.vo.SessionDraftImageVO;
import com.summit.dp.shared.vo.SessionDraftVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * 会话草稿的读写入口。
 *
 * <p><b>为什么独立成类</b>：草稿是「磁盘文件 + 会话存在性校验」两件事的组合，
 * 与 {@link SessionService} 那套会话元数据写路径没有共享状态，塞进去只会让那个类继续变长。</p>
 *
 * <p><b>会话必须存在</b>：草稿挂在会话 id 上，给一个不存在的会话存草稿会留下永远无人认领的文件
 * （孤儿清扫要等会话「不存在」才收，而它从来没存在过）。因此所有入口都先过
 * {@link SessionAggregateService#requireOwned}。</p>
 *
 * <p><b>草稿图片单独成文件</b>：草稿 JSON 每次输入都整笔重写，图片字节留在里面等于每敲一个字
 * 就写一遍几 MB；所以图片走 {@link SessionDraftImageStore}，草稿里只留标识与名字。</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SessionDraftService {

    private final SessionDraftStore drafts;
    private final SessionDraftImageStore draftImages;
    private final SessionAggregateService sessions;

    /**
     * 读草稿：没有草稿时返回空正文 + 空图片（不是 404）。
     *
     * @param sessionId 会话 id
     * @return 草稿视图，永不为 null
     */
    public Result<SessionDraftVO> read(Long sessionId) {
        throwIf(sessionId == null, "会话ID不能为空");
        sessions.requireOwned(sessionId);
        return Result.success(drafts.read(sessionId).map(SessionDraftService::toVO)
                .orElseGet(SessionDraftVO::empty));
    }

    /**
     * 整笔覆盖草稿：正文与图片一起写，空内容等价清空。
     *
     * @param sessionId 会话 id
     * @param text      正文；null 按空串处理
     * @param images    图片引用；null 按空列表处理
     */
    public Result<Void> save(Long sessionId, String text, List<SessionDraftImage> images) {
        throwIf(sessionId == null, "会话ID不能为空");
        sessions.requireOwned(sessionId);
        drafts.write(sessionId, text, images);
        return Result.success();
    }

    /**
     * 上传一张草稿图片：先落盘再回标识，发送时才按标识读字节。
     *
     * @param sessionId 会话 id
     * @param file      表单里的单张图片
     * @return 图片标识与展示名
     */
    public Result<SessionDraftImageVO> uploadImage(Long sessionId, MultipartFile file) {
        throwIf(sessionId == null, "会话ID不能为空");
        throwIf(file == null || file.isEmpty(), "请选择要上传的图片");
        sessions.requireOwned(sessionId);
        String mime = UploadRules.requireImageMime(file.getContentType());
        // 白名单必须先过：落盘后缀由它决定，收下不认识的格式等于埋一个读不出来的文件。
        UploadRules.requireSupportedImageFormat(mime);
        // 张数按「目录现有 + 本次」算：草稿图是一张一张传的，只算本次会让上限形同虚设。
        UploadRules.ensureImageCount(draftImages.list(sessionId).size() + 1);
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException failure) {
            // 请求体没读完（连接中断）是用户可见的失败，不能当成空图存下去。
            log.warn("读取上传图片失败: sessionId={}, name={}", sessionId, file.getOriginalFilename(), failure);
            throw new ClientException("读取上传图片失败");
        }
        DraftStoredImage stored = draftImages.store(sessionId, mime, file.getOriginalFilename(), data);
        return Result.success(new SessionDraftImageVO(stored.id(), stored.name()));
    }

    /**
     * 删除一张草稿图片：用户从输入区移除时调用。
     *
     * <p>必须真删字节：上传张数上限数的是草稿目录里的文件数，只删界面条目会让额度
     * 被孤儿文件占着，删完图再传就被上限挡下来（用户看到的是「明明删了 3 张却传不了」）。</p>
     *
     * @param sessionId 会话 id
     * @param imageId   图片标识
     */
    public Result<Void> deleteImage(Long sessionId, String imageId) {
        throwIf(sessionId == null, "会话ID不能为空");
        throwIf(imageId == null || imageId.isBlank(), "图片标识不能为空");
        sessions.requireOwned(sessionId);
        // 本来就不在（已被发送消费或另一个窗口删过）也是成功：调用方要的是「它不在了」。
        draftImages.delete(sessionId, imageId);
        // 草稿里的引用一并摘掉：否则用户删完立即刷新会拿回一条指向已删字节的悬空引用（缩略图裂开）。
        drafts.read(sessionId).ifPresent(draft -> {
            List<SessionDraftImage> kept = draft.images().stream()
                    .filter(image -> !imageId.equals(image.id()))
                    .toList();
            if (kept.size() != draft.images().size()) {
                drafts.write(sessionId, draft.text(), kept);
            }
        });
        return Result.success();
    }

    /**
     * 读一张草稿图片的字节。
     *
     * @param sessionId 会话 id
     * @param imageId   图片标识
     * @return 图片内容；已被发送或清理时为空（控制器回 404，而不是 500）
     */
    public Optional<DraftImageContent> readImage(Long sessionId, String imageId) {
        throwIf(sessionId == null, "会话ID不能为空");
        sessions.requireOwned(sessionId);
        return draftImages.read(sessionId, imageId);
    }

    /** 出参转换：图片只回标识与名字，前端靠标识继续引用缓存里的字节。 */
    private static SessionDraftVO toVO(SessionDraft draft) {
        SessionDraft normalized = draft.normalized();
        return new SessionDraftVO(normalized.text(),
                normalized.images().stream()
                        .map(image -> new SessionDraftImageVO(image.id(), image.name()))
                        .toList());
    }

    private void throwIf(boolean condition, String errorMessage) {
        if (condition) {
            throw new ClientException(errorMessage);
        }
    }
}
