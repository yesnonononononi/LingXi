package com.summit.lx.workflow.infrastructure.tools.image;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.summit.core.agent.Image;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.anno.type.Value;
import com.summit.core.anno.type.ValueType;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.core.tool.*;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.sandbox_security.application.FileRuleMatcher;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.infrastructure.tools.arguments.ReadImageRequest;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.file.PathFileToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code read_image}：把一张图规整、落盘，并把图像随工具回执交给模型。
 *
 * <p>路径边界跟随会话权限档位：完全访问档可读工作区外图片，其余档位只认工作区内路径。</p>
 *
 * <p>像素只能走用户侧消息（任何厂商都不允许工具消息带图），所以工具把图挂在回执的图片通道上，
 * 由框架在本轮工具批次结束后作为一条运行时用户消息注入，并统一处理张数预算、去重与降级说明。</p>
 */
@Slf4j
@Component
@Tool(
    id = ToolCatalog.READ_IMAGE,
    name = ToolCatalog.READ_IMAGE,
    executor = ReadImageToolExecutor.class,
    description = """
        Load one image from the workspace into your context so you can actually see it.
        The image travels with this tool round: the pixels follow the text result as a separate
        user-side message right after it, so you can describe what you see on your next turn.
        Images consume model input tokens.
        Only PNG/JPEG/GIF/BMP are accepted.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "path", value = @Value(
                type = ValueType.STRING,
                description = "Image path: a relative path resolves against the workspace root. A path outside the workspace is rejected unless the session runs with full access"))
        },
        required = {"path"}),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = false,
    maxOutput = 400,
    timeout = 20_000L)
public class ReadImageToolExecutor implements PathFileToolExecutor {

    /** 单图字节上限：再大就不是「看一眼」的场景了。 */
    static final long MAX_BYTES = 10L * 1024 * 1024;

    private final ObjectMapper objectMapper;
    private final ImageNormalizer normalizer;
    private final ImageCacheDirectory cache;

    public ReadImageToolExecutor(ObjectMapper objectMapper, ImageNormalizer normalizer,
                                 ImageCacheDirectory cache) {
        this.objectMapper = objectMapper;
        this.normalizer = normalizer;
        this.cache = cache;
    }

    /** 只读打开图片。 */
    @Override
    public FileRuleMatcher.Operation fileOperation() {
        return FileRuleMatcher.Operation.READ;
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            return read(toolExecution);
        } catch (ReadRejected rejected) {
            return failure(rejected.reason, rejected.detail);
        }
    }

    /** 解析 → 校验闸门 → 读取字节 → 探测与规整 → 组装回执，失败统一由 {@link ReadRejected} 带回出口。 */
    private ToolExecuteResult read(ToolExecution toolExecution) {
        String displayPath = requestedPath(toolExecution);
        Workspace workspace = requireWorkspace(toolExecution);
        Map<String, Object> attributes = toolExecution.getAttributes() == null ? Map.of() : toolExecution.getAttributes();
        Path target = resolveTarget(workspace, attributes, displayPath);
        long sessionId = requireVisionSession(attributes);
        byte[] raw = readBytes(workspace, target, displayPath);
        ImageFormat format = requireSupportedFormat(raw);
        requireSafePixelCount(raw, displayPath);
        StoredImage stored = encodeAndCache(raw, format, sessionId, displayPath);
        return ToolExecuteResult.success(
                receipt(displayPath, stored.cached(), stored.normalized()),
                ToolResultType.NORMAL,
                metadata(stored.cached(), stored.normalized(), displayPath))
                .withImages(List.of(ToolImage.of(
                        Image.from(Base64.getEncoder().encodeToString(stored.normalized().data()),
                                stored.normalized().mimeType()),
                        caption(displayPath, stored.normalized()))));
    }

    private String requestedPath(ToolExecution toolExecution) {
        ReadImageRequest request;
        try {
            request = ToolArgumentReader.read(toolExecution.getArgs(), ReadImageRequest.class);
        } catch (Exception malformed) {
            throw new ReadRejected("READ_FAILED", "Failed to parse arguments; expected {\"path\": \"...\"}");
        }
        if (request == null || request.getPath() == null || request.getPath().isBlank()) {
            throw new ReadRejected("READ_FAILED", "path cannot be empty");
        }
        String displayPath = request.getPath().trim();
        log.info("读取工作区图片: path={}", displayPath);
        return displayPath;
    }

    private Workspace requireWorkspace(ToolExecution toolExecution) {
        Workspace workspace = toolExecution.getWorkspace();
        if (workspace == null) throw new ReadRejected("READ_FAILED", "No workspace is available for this execution");
        return workspace;
    }

    /** 完全访问档放行越界读，与其余文件工具同一判据；其余档位靠框架 resolveInside 连链接一起复核。 */
    private Path resolveTarget(Workspace workspace, Map<String, Object> attributes, String displayPath) {
        try {
            return AgentPermissionMode.from(attributes).allowsOutsideWorkspace()
                    ? workspace.resolve(displayPath)
                    : workspace.resolveInside(displayPath);
        } catch (InvalidPathException invalid) {
            throw new ReadRejected("READ_FAILED", "Invalid image path format");
        } catch (OutWorkSpaceException outside) {
            throw new ReadRejected("OUTSIDE_WORKSPACE",
                    "Image reading is restricted to the workspace; switch to Full Access mode to read images outside the workspace: " + displayPath);
        }
    }

    /** 缺少视觉能力或会话标识时无需读取文件。 */
    private long requireVisionSession(Map<String, Object> attributes) {
        if (!Boolean.TRUE.equals(attributes.get(ExecutionAttributes.MODEL_VISION))) {
            throw new ReadRejected("VISION_UNAVAILABLE", "The current model does not support reading images directly; use text descriptions or switch to a vision-capable model");
        }
        Long sessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.SESSION_ID);
        if (sessionId == null) {
            throw new ReadRejected("READ_FAILED", "Session ID is missing; cannot locate image cache");
        }
        return sessionId;
    }

    private byte[] readBytes(Workspace workspace, Path target, String displayPath) {
        byte[] raw;
        try {
            if (!Files.isRegularFile(target)) {
                throw new ReadRejected("READ_FAILED", "Not a readable image file: " + displayPath);
            }
            if (Files.size(target) > MAX_BYTES) {
                throw new ReadRejected("FILE_TOO_LARGE", "Image exceeds " + (MAX_BYTES / 1024 / 1024) + "MB");
            }
            WorkspaceFiles files = workspace.bridge().files();
            raw = files.readBytes(target, (int) MAX_BYTES).orElseThrow(() ->
                    new ReadRejected("FILE_TOO_LARGE", "Image exceeds " + (MAX_BYTES / 1024 / 1024) + "MB"));
        } catch (IOException unreadable) {
            // 沙箱路径映射不等价时，宿主看不到这个文件；不要抛异常炸整轮。
            log.warn("读取图片失败: path={}", displayPath, unreadable);
            throw new ReadRejected("SANDBOX_UNREADABLE", "This workspace cannot read raw bytes from the file: " + displayPath);
        }
        return raw;
    }

    private ImageFormat requireSupportedFormat(byte[] raw) {
        ImageFormat format = ImageFormat.detect(raw);
        if (format != null) return format;
        String label = ImageFormat.unsupportedLabel(raw);
        if (label != null) throw new ReadRejected("UNSUPPORTED_FORMAT", label + " is not supported yet; convert to PNG/JPEG first");
        throw new ReadRejected("NOT_AN_IMAGE", "File header is not PNG/JPEG/GIF/BMP");
    }

    /** 尺寸闸门必须早于解码：一张解压炸弹不该被 {@code normalize} 先展开。 */
    private void requireSafePixelCount(byte[] raw, String displayPath) {
        ImageNormalizer.ImageSize size;
        try {
            size = normalizer.probe(raw);
        } catch (IOException undecodable) {
            log.warn("图片尺寸探测失败: path={}", displayPath, undecodable);
            throw new ReadRejected("NOT_AN_IMAGE", "Failed to decode image; the file may be corrupted");
        }
        if ((long) size.width() * size.height() > ImageNormalizer.MAX_PIXELS) {
            throw new ReadRejected("PIXEL_BOMB", "Image pixel count is too large (" + size.width() + "x" + size.height() + "); compress it first");
        }
    }

    /** 规整与落盘共用一个 catch：对用户而言两者都是「这图转换不出来」。 */
    private StoredImage encodeAndCache(byte[] raw, ImageFormat format, long sessionId, String displayPath) {
        try {
            ImageNormalizer.NormalizedImage normalized = normalizer.normalize(raw, format);
            ImageCacheDirectory.CachedImage cached = cache.store(sessionId, normalized.data(), normalized.extension());
            return new StoredImage(normalized, cached);
        } catch (IOException encodeFailed) {
            log.warn("图片规整失败: path={}", displayPath, encodeFailed);
            throw new ReadRejected("READ_FAILED", "Image conversion failed; try another image or convert it to PNG/JPEG first");
        }
    }

    private String receipt(String displayPath, ImageCacheDirectory.CachedImage cached,
                           ImageNormalizer.NormalizedImage normalized) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("ok", true);
        ArrayNode images = root.putArray("images");
        ObjectNode image = images.addObject();
        image.put("imageId", cached.imageId());
        image.put("ext", normalized.extension());
        image.put("path", displayPath);
        image.put("mimeType", normalized.mimeType());
        image.put("width", normalized.width());
        image.put("height", normalized.height());
        image.put("bytes", normalized.data().length);
        root.put("note", "The image is attached with this result; you can re-read it once it leaves the image window.");
        return root.toString();
    }

    /** 注入说明里唯一的文字依据：模型看不到图注，就看不出这张图对应哪个文件。 */
    private static String caption(String displayPath, ImageNormalizer.NormalizedImage normalized) {
        return displayPath + " (" + normalized.width() + "x" + normalized.height() + ")";
    }

    private Map<String, Object> metadata(ImageCacheDirectory.CachedImage cached,
                                         ImageNormalizer.NormalizedImage normalized, String displayPath) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("imageId", cached.imageId());
        metadata.put("ext", normalized.extension());
        metadata.put("mimeType", normalized.mimeType());
        metadata.put("width", normalized.width());
        metadata.put("height", normalized.height());
        metadata.put("path", displayPath);
        return Map.copyOf(metadata);
    }

    private ToolExecuteResult failure(String reason, String detail) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("ok", false);
        root.put("reason", reason);
        root.put("detail", detail);
        return ToolExecuteResult.err(root.toString());
    }

    /** 规整结果与缓存句柄：回执与元数据都要同时用到两者。 */
    private record StoredImage(ImageNormalizer.NormalizedImage normalized, ImageCacheDirectory.CachedImage cached) {
    }

    /**
     * 链路深处的校验失败信号。
     *
     * <p>用它把 {@code reason}/{@code detail} 带回唯一出口，避免每个校验点都写一遍 {@code return failure(...)}；
     * 不填栈、不填 cause，因为它不是异常路径而是既定的失败分支。</p>
     */
    private static final class ReadRejected extends RuntimeException {

        private final String reason;
        private final String detail;

        private ReadRejected(String reason, String detail) {
            super(detail, null, false, false);
            this.reason = reason;
            this.detail = detail;
        }
    }

}
