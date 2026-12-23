package com.summit.lx.workflow.infrastructure.tools.image;

import com.fasterxml.jackson.databind.JsonNode;
import com.summit.core.conf.ImageOptions;
import com.summit.core.conf.VisionModelConfig;
import com.summit.core.model.image.ImageGenerationOptions;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 本地只检查参数格式，规格是否受模型支持交给服务端判断。 */
@Component
public class ImageGenerationSpecValidator {
    public static final String DEFAULT_SIZE = "1024x1024";
    public static final String SIZE_DESCRIPTION = "Optional. Defaults to the model-configured size, or 1024x1024 if unset. "
            + "Use positive integer widthxheight format such as 1536x1024, or auto. Unsupported values return the server's error.";
    public static final String QUALITY_DESCRIPTION = "Optional. Defaults to the model-configured quality, or server default if unset. "
            + "Pass a non-empty quality string; unsupported values return the server's error.";
    private static final Pattern DIMENSIONS = Pattern.compile("(?:auto|[1-9][0-9]*x[1-9][0-9]*)");
    /** 生图接口的请求词汇，与落盘扩展名无关。 */
    private static final String BACKGROUND_TRANSPARENT = "transparent";
    private static final String FORMAT_PNG = "png";
    private static final String FORMAT_JPEG = "jpeg";
    private static final Set<String> BACKGROUNDS = Set.of(BACKGROUND_TRANSPARENT, "opaque", "auto");
    private static final Set<String> OUTPUT_FORMATS = Set.of(FORMAT_PNG, FORMAT_JPEG);

    public ImageGenerationOptions resolve(JsonNode args, VisionModelConfig config) {
        String requestedSize = readOptionalText(args, "size", "size must be a string such as 1024x1024, or omitted to use the default");
        String requestedQuality = readOptionalText(args, "quality", "quality must be a string, or omitted to use the default");
        String background = readOptionalText(args, "background", "background must be transparent, opaque, or auto");
        String outputFormat = readOptionalText(args, "output_format", "output_format must be png or jpeg");
        ImageToolChecks.rejectIf(args.hasNonNull("count") && (!args.path("count").isIntegralNumber() || !args.path("count").canConvertToInt()
                || args.path("count").intValue() != 1), "Only one image is generated per call; count must be 1 or omitted");
        ImageOptions defaults = config.getImageOptions();
        String size = requestedSize != null ? requestedSize
                : defaults != null && defaults.size() != null && !defaults.size().isBlank() ? defaults.size() : DEFAULT_SIZE;
        String quality = requestedQuality != null ? requestedQuality
                : defaults != null && defaults.quality() != null && !defaults.quality().isBlank() ? defaults.quality() : null;
        ImageToolChecks.rejectIf(!DIMENSIONS.matcher(size).matches(), "size must be positive integer widthxheight such as 1536x1024, or auto; omit to use the default");
        ImageToolChecks.rejectIf(quality != null && quality.isBlank(), "quality cannot be a blank string; omit to use the default");
        ImageToolChecks.rejectIf(background != null && !BACKGROUNDS.contains(background), "background only supports transparent, opaque, or auto");
        ImageToolChecks.rejectIf(outputFormat != null && !OUTPUT_FORMATS.contains(outputFormat), "output_format only supports png or jpeg");
        String requestedFormat = BACKGROUND_TRANSPARENT.equals(background) && outputFormat == null ? FORMAT_PNG : outputFormat;
        ImageToolChecks.rejectIf(BACKGROUND_TRANSPARENT.equals(background) && !FORMAT_PNG.equals(requestedFormat), "Transparent background requires PNG output");
        String path = args.path("path").asText().toLowerCase(Locale.ROOT);
        ImageToolChecks.rejectIf(requestedFormat != null
                        && !(FORMAT_PNG.equals(requestedFormat) ? path.endsWith(".png") : path.endsWith(".jpg") || path.endsWith(".jpeg")),
                "output_format must match the extension of path");
        return new ImageGenerationOptions(size, quality, 1, background, requestedFormat);
    }

    /** 读取可选字符串参数：缺失返回 {@code null}，类型不对按 {@code wrongTypeHint} 报错。 */
    private static String readOptionalText(JsonNode args, String key, String wrongTypeHint) {
        if (!args.hasNonNull(key)) return null;
        ImageToolChecks.rejectIf(!args.path(key).isTextual(), wrongTypeHint);
        return args.path(key).asText();
    }
}
