package com.summit.dp.workflow.infrastructure.tools.image;

import com.summit.core.model.image.ImageGenerationOptions;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;

/** 显式输出要求按模型原始结果验收，转格式不能代替服务端满足要求。 */
public class GeneratedImageOutputValidator {
    public void validate(byte[] bytes, ImageFormat format, ImageGenerationOptions options) throws IOException {
        if (options == null) return;
        ImageToolChecks.rejectIf(options.outputFormat() != null
                        && !(format == ImageFormat.PNG ? "png" : "jpeg").equals(options.outputFormat()),
                "Image service did not return the requested " + options.outputFormat() + " format; check model and server support");
        boolean requiresTransparency = "transparent".equals(options.background());
        if (!requiresTransparency && !"opaque".equals(options.background())) return;
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        ImageToolChecks.rejectIf(image == null, "Generated image could not be decoded; check the image returned by the server");
        ImageToolChecks.rejectIf(requiresTransparency && !image.getColorModel().hasAlpha(),
                "Image service did not return a transparent image with an alpha channel");
        if (requiresTransparency) {
            ImageToolChecks.rejectIf(!ImagePixels.hasFullyTransparentPixel(image),
                    "Generated image has no transparent pixels; server did not satisfy the transparent background request");
            return;
        }
        requireNoTranslucentPixel(image);
    }

    /** 不透明要求与透明要求是两套语义：这里连半透明都算服务端没照做，不能并入透明判定。 */
    private void requireNoTranslucentPixel(BufferedImage image) {
        if (!image.getColorModel().hasAlpha()) return;
        ImageToolChecks.rejectIf(!ImagePixels.isFullyOpaque(image),
                "Generated image still contains transparent or translucent pixels; server did not satisfy the opaque background request");
    }
}
