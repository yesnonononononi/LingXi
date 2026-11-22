package com.summit.dp.shared.utils;

import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.shared.exception.ClientException;

import java.util.Locale;
import java.util.Map;

/**
 * 上传图片的唯一校验入口：张数、MIME、格式白名单与文案都只在这里。
 *
 * <p>为什么是静态规则而非 bean：它只有一张纯数据白名单、没有依赖也没有状态，
 * 聊天受理、待发送附件落盘、界面限制三处都要用，做成 bean 反而要把构造参数一路往上传。</p>
 */
public final class ImageUploadRules {

    /** 白名单：既能落盘也能送模型的格式，值同时是附件文件名用的后缀。 */
    private static final Map<String, String> EXTENSIONS = Map.of(
            "image/png", "png",
            "image/jpeg", "jpg",
            "image/webp", "webp",
            "image/gif", "gif");

    private ImageUploadRules() {
    }

    /** 张数上限：一条消息里的图片总数（含地址与上传）。 */
    public static void ensureCount(int count) {
        throwIf(count > SessionMessage.MAX_IMAGE_COUNT,
                "每条消息最多上传 " + SessionMessage.MAX_IMAGE_COUNT + " 张图片");
    }

    /** 校验并归一 MIME（去空白、小写）；调用方用返回值，避免各自 trim 出不同结果。 */
    public static String requireImageMime(String mime) {
        String normalized = mime == null ? "" : mime.trim().toLowerCase(Locale.ROOT);
        throwIf(!normalized.startsWith("image/"), "只支持上传图片文件");
        return normalized;
    }

    /** 白名单内的格式返回扩展名，不支持的按原有文案拒绝。 */
    public static String requireSupportedFormat(String mime) {
        String extension = extension(mime);
        throwIf(extension == null, "暂不支持的图片格式: " + mime);
        return extension;
    }

    /** 白名单查询：不支持返回 {@code null}，供只判断可落盘性、不需要抛错的流程使用。 */
    public static String extension(String mime) {
        return mime == null ? null : EXTENSIONS.get(mime.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * 后缀 → MIME（读草稿图片时按文件名还原 Content-Type）。
     *
     * <p>反向查询只走同一张白名单：另写一份后缀表就会和 {@link #extension(String)} 各说各话。</p>
     *
     * @param extension 后缀，大小写不敏感
     * @return 白名单内的 MIME；不在白名单返回 {@code null}
     */
    public static String mimeByExtension(String extension) {
        if (extension == null) {
            return null;
        }
        String normalized = extension.trim().toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : EXTENSIONS.entrySet()) {
            if (entry.getValue().equals(normalized)) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
