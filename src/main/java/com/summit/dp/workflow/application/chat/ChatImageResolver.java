package com.summit.dp.workflow.application.chat;

import cn.hutool.core.codec.Base64;
import com.summit.core.agent.Image;
import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.workflow.application.image.ModelImageEncoder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * 把一次请求里的图片按原始顺序解析为可落入会话附件目录的字节或外部图片地址：
 * 草稿图与 Data URL 解码后统一进入会话附件存储，仅保留 http(s)/未知引用为外部地址。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChatImageResolver {

    private final SessionDraftImageStore draftImages;

    /** 按请求顺序排列的已解析图片条目。 */
    public sealed interface ResolvedImage permits UploadedImage, ExternalImage {
    }

    /** 可落盘的用户上传图片（来自草稿图或 Data URL）。 */
    public record UploadedImage(String name, String mime, byte[] bytes) implements ResolvedImage {
    }

    /** 保留外部引用的 URL 图片。 */
    public record ExternalImage(Image image) implements ResolvedImage {
    }

    /**
     * 解析本轮图片为模型图片列表（草稿图在前、地址图在后，保留各条在请求中的先后顺序）。
     *
     * @param sessionId     会话 id
     * @param draftImageIds 草稿图片标识；null 按空列表处理
     * @param imageUrls     Data URL / http 地址；null 按空列表处理
     * @return 模型图片列表
     */
    public List<Image> resolve(long sessionId, List<String> draftImageIds, List<String> imageUrls) {
        List<ResolvedImage> detailed = resolveDetailed(sessionId, draftImageIds, imageUrls);
        List<Image> all = new ArrayList<>(detailed.size());
        for (ResolvedImage item : detailed) {
            if (item instanceof UploadedImage uploaded) {
                all.add(ModelImageEncoder.encode(uploaded.bytes(), uploaded.mime()));
            } else if (item instanceof ExternalImage external) {
                all.add(external.image());
            }
        }
        return all;
    }

    /**
     * 按原始顺序解析本轮图片：保持草稿图与地址图中各条目的相对顺序不重排。
     */
    public List<ResolvedImage> resolveDetailed(long sessionId, List<String> draftImageIds, List<String> imageUrls) {
        List<String> ids = draftImageIds == null ? List.of() : draftImageIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .toList();
        List<String> urls = imageUrls == null ? List.of() : imageUrls.stream()
                .filter(url -> url != null && !url.isBlank())
                .toList();
        UploadRules.ensureImageCount(ids.size() + urls.size());

        List<ResolvedImage> resolved = new ArrayList<>(ids.size() + urls.size());
        for (String imageId : ids) {
            SessionDraftImageStore.DraftImageContent content = draftImages.read(sessionId, imageId)
                    .orElseThrow(() -> new ClientException("图片已失效，请重新上传"));
            String name = draftImages.find(sessionId, imageId)
                    .map(SessionDraftImageStore.DraftStoredImage::name)
                    .orElse(imageId);
            resolved.add(new UploadedImage(name, content.mime(), content.data()));
        }

        for (String url : urls) {
            String trimmed = url.trim();
            if (trimmed.startsWith("data:")) {
                resolved.add(parseDataUrl(trimmed));
            } else {
                resolved.add(new ExternalImage(parseRemoteAddress(trimmed)));
            }
        }
        return List.copyOf(resolved);
    }

    private UploadedImage parseDataUrl(String address) {
        int separator = address.indexOf(',');
        throwIf(separator < 0, "图片 Data URL 格式不正确");
        String header = address.substring(5, separator);
        throwIf(!header.startsWith("image/") || !header.endsWith(";base64"),
                "图片 Data URL 必须使用图片 MIME 类型和 base64 编码");
        String data = address.substring(separator + 1);
        throwIf(data.isBlank(), "图片 Data URL 内容不能为空");
        String rawMime = header.substring(0, header.length() - 7);
        UploadRules.ResolvedAttachmentType type = UploadRules.requireSupportedImage(rawMime);
        byte[] bytes;
        try {
            bytes = Base64.decode(data);
        } catch (IllegalArgumentException failure) {
            throw new ClientException("图片 Data URL Base64 内容无效");
        }
        UploadRules.ensureImageSize(bytes.length);
        return new UploadedImage("image." + type.extension(), type.mime(), bytes);
    }

    private Image parseRemoteAddress(String address) {
        if (address.startsWith("http:") || address.startsWith("https:")) {
            URI uri;
            try {
                uri = URI.create(address);
            } catch (IllegalArgumentException error) {
                throw new ClientException("图片地址格式不正确");
            }
            throwIf(uri.getHost() == null, "图片地址必须包含有效主机名");
            return Image.from(uri);
        }
        return Image.from(address);
    }

    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }
}
