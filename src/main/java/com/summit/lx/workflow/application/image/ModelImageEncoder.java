package com.summit.lx.workflow.application.image;

import cn.hutool.core.codec.Base64;
import com.summit.core.agent.Image;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workflow.infrastructure.tools.image.ImageFormat;
import com.summit.lx.workflow.infrastructure.tools.image.ImageNormalizer;

import java.io.IOException;

/**
 * 模型输入图片的唯一编码入口：上传图、会话附件、输入 Schema 的裁剪图在进入模型请求前都经此处编码。
 *
 * <p><b>为什么必须收在一处</b>：原图直接 base64 会同时撑爆两样东西 —— 堆（单条消息最多 9 张、单张 10MB，
 * 编码后 1.33 倍，且随上下文常驻）与输入预算（同一张图按像素烧 token）。调用点各自 encode 就会漏出单点，
 * 所以这里不提供「原样编码」的旁路。</p>
 *
 * <p><b>为什么不新增拒绝</b>：没有可用解码器的格式（如 WEBP）无法测量尺寸，沿用调用方声明的 MIME 原样透传，
 * 与上传白名单保持一致；解码失败或像素超限才明确失败，并给出可执行的处置提示。</p>
 *
 * <p>长边上限与 {@code ReadImageToolExecutor}、{@code PdfDocumentReader} 共用
 * {@link ImageNormalizer} 的同一套判据，不另立阈值。</p>
 */
public final class ModelImageEncoder {

    /** 无状态协作对象：与看图、PDF 渲染共用同一份规整实现，不再各自 new 一套判据。 */
    private static final ImageNormalizer NORMALIZER = new ImageNormalizer();

    private ModelImageEncoder() {
    }

    /**
     * 把原始图片字节规整为长边不超过 {@link ImageNormalizer#MAX_LONG_EDGE} 的模型图片。
     *
     * @param data         原始图片字节
     * @param declaredMime 调用方声明的 MIME；无法解码的格式沿用它
     * @return 模型可接受的图片：base64 数据与描述该份字节的 MIME
     */
    public static Image encode(byte[] data, String declaredMime) {
        ImageFormat format = ImageFormat.detect(data);
        if (format == null) {
            return Image.from(Base64.encode(data), declaredMime);
        }
        try {
            ImageNormalizer.NormalizedImage normalized = NORMALIZER.normalize(data, format);
            return Image.from(Base64.encode(normalized.data()), normalized.mimeType());
        } catch (IOException failure) {
            throw new ClientException("图片无法处理，请转换为 PNG/JPEG 或缩小尺寸后重新上传");
        }
    }
}
