package com.summit.lx.workflow.application.image;

import com.summit.core.agent.Image;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workflow.infrastructure.tools.image.ImageNormalizer;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

/** 模型输入图片编码：长边规整、无法解码格式的原样透传，以及失败口径。 */
class ModelImageEncoderTest {

    @Test
    void scalesOversizedImageToTheSharedModelLongEdgeLimit() throws Exception {
        Image encoded = ModelImageEncoder.encode(png(3000, 100), "image/png");
        assertEquals("image/png", encoded.mimeType());
        BufferedImage sent = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(encoded.getBase64Data())));
        assertEquals(ImageNormalizer.MAX_LONG_EDGE, sent.getWidth());
        assertEquals(52, sent.getHeight());
    }

    @Test
    void keepsImageWithinLimitByteForByteWithoutReencoding() throws Exception {
        byte[] original = png(8, 8);
        Image encoded = ModelImageEncoder.encode(original, "image/png");
        assertEquals("image/png", encoded.mimeType());
        assertArrayEquals(original, Base64.getDecoder().decode(encoded.getBase64Data()));
    }

    @Test
    void passesThroughFormatWithoutDecoderUsingDeclaredMime() {
        byte[] raw = "没有可用解码器的字节".getBytes(StandardCharsets.UTF_8);
        Image encoded = ModelImageEncoder.encode(raw, "image/webp");
        assertEquals("image/webp", encoded.mimeType());
        assertArrayEquals(raw, Base64.getDecoder().decode(encoded.getBase64Data()));
    }

    @Test
    void rejectsUndecodableImageWithActionableMessage() throws Exception {
        byte[] truncated = Arrays.copyOf(png(8, 8), 33);
        assertEquals("图片无法处理，请转换为 PNG/JPEG 或缩小尺寸后重新上传",
                assertThrows(ClientException.class,
                        () -> ModelImageEncoder.encode(truncated, "image/png")).getMessage());
    }

    private static byte[] png(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.BLUE);
            graphics.fillRect(0, 0, width, height);
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "png", output));
        return output.toByteArray();
    }
}
