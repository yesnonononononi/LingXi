package com.summit.lx.workflow.infrastructure.tools.image;

import com.fasterxml.jackson.databind.JsonNode;
import com.summit.core.agent.Image;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.LocalWorkspaceBridge;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** 润色依赖原图细节，不沿用看图流程的缩放与重编码。 */
@Component
public class ReferenceImageLoader {
    static final int MAX_BYTES = 16 * 1024 * 1024;
    static final int MAX_REFERENCES = 16;
    private static final int MAX_TOTAL_BYTES = 64 * 1024 * 1024;
    private final ImageNormalizer normalizer = new ImageNormalizer();

    public List<Image> loadReferences(JsonNode args, Workspace workspace, Map<String, Object> attributes) throws IOException {
        if (!args.has("reference_image_paths")) {
            return args.has("reference_image_path")
                    ? List.of(readSource(args.path("reference_image_path"), workspace, attributes).toImage())
                    : List.of();
        }
        ImageToolChecks.rejectIf(args.has("reference_image_path"), "Provide only one of reference_image_path or reference_image_paths");
        JsonNode paths = args.path("reference_image_paths");
        ImageToolChecks.rejectIf(!paths.isArray() || paths.isEmpty() || paths.size() > MAX_REFERENCES,
                "reference_image_paths must be an array of 1 to 16 file paths");
        List<Image> images = new ArrayList<>(paths.size());
        int totalBytes = 0;
        for (JsonNode path : paths) {
            LoadedImage source = readSource(path, workspace, attributes);
            totalBytes += source.bytes().length;
            // 同一次请求会同时持有 Base64 和上传字节，限制多图总大小。
            ImageToolChecks.rejectIf(totalBytes > MAX_TOTAL_BYTES, "Total size of reference images cannot exceed 64MB");
            images.add(source.toImage());
        }
        return List.copyOf(images);
    }

    public Image loadMask(JsonNode args, Workspace workspace, Image reference,
                          Map<String, Object> attributes) throws IOException {
        if (!args.has("mask_image_path")) return null;
        ImageToolChecks.rejectIf(reference == null, "A reference image is required when using mask_image_path");
        LoadedImage mask = readSource(args.path("mask_image_path"), workspace, attributes);
        ImageToolChecks.rejectIf(mask.format() != ImageFormat.PNG, "Mask must be a PNG image with transparent regions");
        ImageNormalizer.ImageSize original = normalizer.probe(Base64.getDecoder().decode(reference.getBase64Data()));
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(mask.bytes()));
        ImageToolChecks.rejectIf(decoded.getWidth() != original.width() || decoded.getHeight() != original.height(),
                "Mask dimensions must exactly match the first reference image");
        ImageToolChecks.rejectIf(!decoded.getColorModel().hasAlpha(), "Mask must include an alpha channel and fully transparent regions to edit");
        ImageToolChecks.rejectIf(!ImagePixels.hasFullyTransparentPixel(decoded),
                "Mask has no fully transparent regions; mark the areas to edit as transparent");
        return mask.toImage();
    }

    /** 校验后保留原始字节，避免上传时损失细节或透明通道。 */
    private LoadedImage readSource(JsonNode value, Workspace workspace, Map<String, Object> attributes) throws IOException {
        ImageToolChecks.rejectIf(!value.isTextual() || value.asText().isBlank(), "Input image path must be a non-empty file path; omit the parameter if unused");
        String path = value.asText().trim();
        Path target;
        try {
            // 与 read_image 同一判据：完全访问档可读工作区外参照图，其余档位连链接逃逸一起由框架拒绝。
            target = AgentPermissionMode.from(attributes).allowsOutsideWorkspace()
                    ? workspace.resolve(path)
                    : workspace.resolveInside(path);
        } catch (InvalidPathException invalid) {
            throw new ClientException("Invalid reference image path format; provide a valid image file path");
        } catch (OutWorkSpaceException outside) {
            throw new ClientException("Reference images can only be read inside the workspace; switch to Full Access mode to read outside the workspace");
        }
        if (workspace.bridge() instanceof LocalWorkspaceBridge) {
            ImageToolChecks.rejectIf(!Files.isRegularFile(target), "Reference image file does not exist or is not a regular file");
            ImageToolChecks.rejectIf(Files.size(target) > MAX_BYTES, "Reference image cannot exceed 16MB");
        }
        byte[] bytes = workspace.bridge().files().readBytes(target, MAX_BYTES)
                .orElseThrow(() -> new ClientException("Reference image cannot exceed 16MB"));
        ImageFormat format = ImageFormat.detect(bytes);
        ImageToolChecks.rejectIf(format == null || !format.isPngOrJpeg(), "Reference image must be PNG or JPEG; convert the format first");
        try {
            ImageNormalizer.ImageSize size = normalizer.probe(bytes);
            ImageToolChecks.rejectIf(size.width() <= 0 || size.height() <= 0
                    || (long) size.width() * size.height() > ImageNormalizer.MAX_PIXELS, "Reference image dimensions are invalid or exceed 40 megapixels; resize it first");
            ImageToolChecks.rejectIf(ImageIO.read(new ByteArrayInputStream(bytes)) == null, "Reference image cannot be decoded; check if the file is corrupted");
        } catch (IOException invalid) {
            throw new ClientException("Reference image cannot be decoded; check if the file is corrupted");
        }
        return new LoadedImage(bytes, format);
    }

    /** 已校验的原图字节；模型 SDK 要 base64 + mimeType，蒙版比对要原始字节。 */
    private record LoadedImage(byte[] bytes, ImageFormat format) {

        private Image toImage() {
            return Image.from(Base64.getEncoder().encodeToString(bytes), format.mimeType());
        }
    }
}
