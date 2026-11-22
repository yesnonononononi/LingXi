package com.summit.dp.workflow.application.chat;

import cn.hutool.core.codec.Base64;
import com.summit.core.agent.Image;
import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.ImageUploadRules;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * 把一次请求里的图片解析成模型图片：草稿图读字节，地址图按原样解析。
 *
 * <p>草稿图的字节只有在发送这一刻才读：上传接口已经把图落盘，请求线程不再搬一次 base64。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChatImageResolver {

    private final SessionDraftImageStore draftImages;

    /**
     * 解析本轮图片。
     *
     * @param sessionId      会话 id（草稿目录按它组织，调用方必须已经确定会话）
     * @param draftImageIds  草稿图片标识；null 按空列表处理
     * @param imageUrls      Data URL / http 地址；null 按空列表处理
     * @return 模型图片，草稿图在前、地址图在后
     * @throws ClientException 张数超限、草稿图已失效、地址或 Data URL 不合法
     */
    public List<Image> resolve(long sessionId, List<String> draftImageIds, List<String> imageUrls) {
        List<String> ids = draftImageIds == null ? List.of() : draftImageIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .toList();
        List<String> urls = imageUrls == null ? List.of() : imageUrls.stream()
                .filter(url -> url != null && !url.isBlank())
                .toList();
        // 数量先于读字节校验：超限请求不能进入模型或留下已受理记录。
        ImageUploadRules.ensureCount(ids.size() + urls.size());

        List<Image> images = new ArrayList<>(ids.size() + urls.size());
        for (String imageId : ids) {
            SessionDraftImageStore.DraftImageContent content = draftImages.read(sessionId, imageId)
                    .orElseThrow(() -> new ClientException("图片已失效，请重新上传"));
            images.add(Image.from(Base64.encode(content.data()), content.mime()));
        }
        for (String url : urls) {
            images.add(parseAddress(url.trim()));
        }
        return images;
    }

    private Image parseAddress(String address) {
        if (address.startsWith("data:")) {
            int separator = address.indexOf(',');
            throwIf(separator < 0, "图片 Data URL 格式不正确");
            String header = address.substring(5, separator);
            throwIf(!header.startsWith("image/") || !header.endsWith(";base64"), "图片 Data URL 必须使用图片 MIME 类型和 base64 编码");
            String data = address.substring(separator + 1);
            throwIf(data.isBlank(), "图片 Data URL 内容不能为空");
            return Image.from(data, header.substring(0, header.length() - 7));
        }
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
        if (condition) throw new ClientException(err);
    }
}
