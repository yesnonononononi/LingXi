package com.summit.lx.workflow.infrastructure.tools.image;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.Image;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.conf.VisionModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.model.ModelGateway;
import com.summit.core.model.command.ImageCommand;
import com.summit.core.model.command.ImageEditCommand;
import com.summit.core.model.image.ImageGenerationOptions;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.core.tool.*;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.sandbox_security.application.FileRuleMatcher;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.image.ModelImageEncoder;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditReport;
import com.summit.lx.workflow.infrastructure.tools.file.FileMutation;
import com.summit.lx.workflow.infrastructure.tools.file.PathFileToolExecutor;
import com.summit.lx.workflow.infrastructure.tools.file.record.ContentDigest;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 生图为独立工具调用，主模型继续负责提示词、工具编排和最终回复。 */
@Component
@RequiredArgsConstructor
@Tool(id = ToolCatalog.GENERATE_IMAGE, name = ToolCatalog.GENERATE_IMAGE, executor = GenerateImageToolExecutor.class,
        description = "Generate an image using the configured image generation model and save it to a new file inside the workspace without overwriting existing files. "
                + "Use reference_image_path for a single reference image, or reference_image_paths for multiple ordered reference images; omit both for text-to-image generation. Pass file paths for reference images (paths outside the workspace require Full Access mode). "
                + "Image editing requires model and server support for the image edit API; otherwise an error is returned. "
                + "Optionally pass mask_image_path for a PNG mask matching the first reference image's dimensions, where fully transparent regions mark the areas to edit. "
                + "background and output_format are explicit requests to the server; mismatches in format or transparency fail the call. "
                + "prompt must be complete and self-contained, and path must be relative to the workspace. size, quality, and count are optional: size defaults to the model config (or 1024x1024 if unset), "
                + "quality defaults to the model config (or server default if unset), and count is always 1. "
                + "Only parameter format is validated locally; unsupported sizes or qualities return the server's error. Calls are subject to a per-run quota, and failed calls count toward it. "
                + "The generated image travels with this tool result so you can describe it directly; use read_image if you need to inspect its pixels again later.",
        parameters = @ObjectValue(properties = {
                @ToolProperty(key = "prompt", value = @Value(type = ValueType.STRING, description = "Complete, self-contained image generation prompt.")),
                @ToolProperty(key = "path", value = @Value(type = ValueType.STRING, description = "New image path relative to the workspace with a .png, .jpg, or .jpeg extension; never overwrites an existing file.")),
                @ToolProperty(key = "reference_image_path", value = @Value(type = ValueType.STRING,
                        description = "Optional. Path to a single PNG/JPEG reference image for editing (relative or absolute within the workspace; paths outside the workspace require Full Access mode; URLs and Base64 are not accepted). Max 16MB and 40 megapixels; original bytes are preserved.")),
                @ToolProperty(key = "reference_image_paths", value = @Value(type = ValueType.ARRAY,
                        arrayValue = @ArrayValue(itemType = ScalarType.STRING, minItems = 1, maxItems = ReferenceImageLoader.MAX_REFERENCES),
                        description = "Optional. Ordered list of PNG/JPEG file paths (paths outside the workspace require Full Access mode; each max 16MB and 40 megapixels, total max 64MB). Mutually exclusive with reference_image_path.")),
                @ToolProperty(key = "mask_image_path", value = @Value(type = ValueType.STRING,
                        description = "Optional. Path to a PNG mask (paths outside the workspace require Full Access mode); requires at least one reference image, must match the first reference image's dimensions, must include an alpha channel, and fully transparent pixels mark regions to edit.")),
                @ToolProperty(key = "background", value = @Value(type = ValueType.STRING,
                        description = "Optional. transparent requests a transparent background, opaque requests an opaque background, auto lets the server decide. transparent must be saved as PNG and automatically requests png if output_format is omitted.")),
                @ToolProperty(key = "output_format", value = @Value(type = ValueType.STRING,
                        description = "Optional. Explicitly request png or jpeg; must match the extension of path. Fails if the server returns a different format rather than silently transcoding.")),
                @ToolProperty(key = "size", value = @Value(type = ValueType.STRING, description = ImageGenerationSpecValidator.SIZE_DESCRIPTION)),
                @ToolProperty(key = "quality", value = @Value(type = ValueType.STRING, description = ImageGenerationSpecValidator.QUALITY_DESCRIPTION)),
                @ToolProperty(key = "count", value = @Value(type = ValueType.INTEGER, integerValue = @IntegerValue(enums = 1),
                        description = "Optional, defaults to 1. Only one image is generated per call and saved to path."))
        }, required = {"prompt", "path"}, additionalProperties = OptionalBoolean.FALSE), concurrentPolicy = ConcurrentPolicy.SERIAL, hasSideEffects = true, timeout = 360_000L, maxOutput = 700)
public class GenerateImageToolExecutor implements PathFileToolExecutor {
    private final ObjectMapper mapper;
    private final ModelService models;
    private final ModelGateway modelGateway;
    private final GeneratedImageFileWriter writer;
    private final ImageCacheDirectory cache;
    private final ImageGenerationSpecValidator specifications;
    private final ReferenceImageLoader references;
    private final FileEditRecorder fileEditRecorder;

    /**
     * 新写一个图片文件。
     *
     * <p>它不读任何源文件（参考图走独立参数），但目标路径仍是写操作：被规则禁止的目录
     * 不该因为「工具名叫 generate」就被放进来。</p>
     */
    @Override
    public FileRuleMatcher.Operation fileOperation() {
        return FileRuleMatcher.Operation.WRITE;
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution execution) {
        Map<String, Object> metadata = new HashMap<>();
        try {
            JsonNode args = arguments(execution);
            GeneratedImageTarget target = writableTarget(execution, args);
            GenerationQuota quota = authorizedQuota(execution);
            ImageGenerationOptions options = specifications.resolve(args, quota.config());
            List<Image> inputs = references.loadReferences(args, target.workspace(), execution.getAttributes());
            Image mask = references.loadMask(args, target.workspace(), inputs.isEmpty() ? null : inputs.getFirst(),
                    execution.getAttributes());
            ChatResponseEntity response = requestImage(
                    quota.config(), args.path("prompt").asText(), options, inputs, mask, quota.requestHeaders());
            // 用量先落进 metadata：后面任何一步失败，错误回执仍要带上已计费的 token。
            if (response.getTokenUsage() != null) metadata.put(GenerateImageInterceptor.USAGE, mapper.convertValue(response.getTokenUsage(), Map.class));
            ImageToolChecks.rejectIf(response.getAiMessageEntity() == null || response.getAiMessageEntity().getImages() == null
                    || response.getAiMessageEntity().getImages().size() != 1, "Image model did not return a complete image");
            byte[] bytes = writer.load(response.getAiMessageEntity().getImages().getFirst(), target.extension(), options);
            writer.write(target.files(), target.path(), bytes);
            // 落盘即登记：本轮改动清单里要能看到这张新图。图片没有文本行可标，
            // 只登记「这次执行建了它」与字节摘要，回滚凭摘要认出还是不是它。
            FileEditReport report = fileEditRecorder.record(execution, FileMutation.artifact(
                    target.path().toAbsolutePath().normalize().toString(), ContentDigest.computeBytes(bytes)));
            ImageCacheDirectory.CachedImage preview = cache.store(quota.sessionId(), bytes, target.extension());
            String url = "/a/images/" + quota.sessionId() + "/" + preview.imageId() + "." + target.extension();
            metadata.put("generatedImage", Map.of("path", target.relativePath(), "previewUrl", url, "bytes", bytes.length));
            // 与普通文件工具同一份改动元数据：前端按 recordId 定位这一行改动。
            metadata.putAll(report.metadata());
            return ToolExecuteResult.success(mapper.writeValueAsString(Map.of("ok", true, "path", target.relativePath(),
                    "previewUrl", url, "bytes", bytes.length, "modelName", quota.config().getModelName(), "size", options.size(),
                    "note", "The generated image is attached with this result so you can describe it directly; the file has been saved to the workspace.")), ToolResultType.NORMAL, Map.copyOf(metadata))
                    .withImages(List.of(ToolImage.of(ModelImageEncoder.encode(bytes, mimeTypeOf(bytes)),
                            "Generated " + target.relativePath())));
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            return ToolExecuteResult.err("Image generation failed: " + error.getMessage(), ToolResultType.NORMAL, Map.copyOf(metadata));
        }
    }

    /** 以字节为准判定 MIME：扩展名与真实格式不一致时（如把 jpg 存成 .png），注入照样正确。 */
    private static String mimeTypeOf(byte[] bytes) {
        ImageFormat detected = ImageFormat.detect(bytes);
        return detected == null ? ImageFormat.PNG.mimeType() : detected.mimeType();
    }

    private JsonNode arguments(ToolExecution execution) throws Exception {
        JsonNode args = mapper.readTree(execution.getArgs());
        ImageToolChecks.rejectIf(args == null || !args.path("prompt").isTextual() || args.path("prompt").asText().isBlank(),
                "Image generation prompt cannot be empty");
        ImageToolChecks.rejectIf(!args.path("path").isTextual() || args.path("path").asText().isBlank(),
                "Image output path cannot be empty");
        return args;
    }

    /** 目标必须是工作区内的新文件：几何包含挡不住链接，真实目录还要再复核一次。 */
    private GeneratedImageTarget writableTarget(ToolExecution execution, JsonNode args) throws IOException {
        Workspace workspace = execution.getWorkspace();
        ImageToolChecks.rejectIf(workspace == null, "A workspace is required for image generation");
        String relativePath = args.path("path").asText().trim();
        ImageToolChecks.rejectIf(Path.of(relativePath).isAbsolute(), "Image output path must be relative to the workspace");
        Path target;
        try {
            // 目标还不存在，框架按几何判定；父目录链接由 writer 的真实目录复核兜住。
            target = workspace.resolveInside(relativePath);
        } catch (OutWorkSpaceException outside) {
            throw new ClientException("Generated images can only be saved inside the workspace");
        }
        String lower = relativePath.toLowerCase(Locale.ROOT);
        ImageToolChecks.rejectIf(!(lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")),
                "Generated image file extension must be png, jpg, or jpeg");
        String extension = lower.endsWith(".png") ? ImageFormat.PNG.storedExtension() : ImageFormat.JPEG.storedExtension();
        WorkspaceFiles files = workspace.bridge().files();
        ImageToolChecks.rejectIf(files.exists(target), "Target image file already exists; choose a different path");
        writer.validateTarget(workspace, target);
        return new GeneratedImageTarget(workspace, target, files, extension, relativePath);
    }

    /** 配额与模型配置：只有被放行的那次调用才有模型，且上限口径与拦截器一致。 */
    private GenerationQuota authorizedQuota(ToolExecution execution) {
        Map<String, Object> attributes = execution.getAttributes();
        Long modelId = ExecutionAttributes.readLong(attributes, GenerateImageInterceptor.MODEL);
        ImageToolChecks.rejectIf(modelId == null, "No image generation model is configured; select one in model settings first");
        Object allowed = attributes.get(GenerateImageInterceptor.ALLOWED);
        ImageToolChecks.rejectIf(!(allowed instanceof List<?> ids) || !ids.contains(execution.getId()),
                "Image generation limit reached for this run (" + GenerateImageInterceptor.number(attributes, GenerateImageInterceptor.LIMIT) + " call(s))");
        Long sessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.SESSION_ID);
        ImageToolChecks.rejectIf(sessionId == null, "Session ID is missing for image generation");
        RuntimeModel runtime = models.resolveRuntimeConfig(modelId, null);
        ImageToolChecks.rejectIf(runtime.capability() != ModelCapability.IMAGE,
                "The configured image generation model is not an image model; select another model");
        Long rootSessionId = ExecutionAttributes.mailboxSessionId(attributes);
        ModelHeaderTemplates.HeaderContext headerContext = ModelHeaderTemplates.HeaderContext.of(
                sessionId, rootSessionId == null ? sessionId : rootSessionId, execution.getExecutionId());
        Map<String, String> requestHeaders = runtime.renderRequestHeaders(headerContext);
        // 一次工具调用只发一次请求：重试会绕过执行次数上限。
        return new GenerationQuota(sessionId, runtime.imageConfig().toBuilder().maxRetries(0).build(), requestHeaders);
    }

    /**
     * 按参考图/蒙版分派生成或编辑；一次工具调用只发一次请求，避免重试绕过执行次数上限。
     *
     * <p>两条命令都走框架网关：路由、中断与用量结算在框架里，这里只决定该问哪一条。</p>
     */
    private ChatResponseEntity requestImage(VisionModelConfig config, String prompt, ImageGenerationOptions options,
                                            List<Image> inputs, Image mask, Map<String, String> requestHeaders) throws Exception {
        if (inputs.isEmpty()) {
            return modelGateway.invoke(config, ImageCommand.class,
                    () -> ImageCommand.builder().prompt(prompt).imageOptions(options).requestHeaders(requestHeaders).build());
        }
        return modelGateway.invoke(config, ImageEditCommand.class,
                () -> ImageEditCommand.builder().prompt(prompt).imageOptions(options).images(inputs).mask(mask)
                        .requestHeaders(requestHeaders).build());
    }

    /** 校验过的落盘目标：桥接文件句柄、扩展名与回执里的相对路径。 */
    private record GeneratedImageTarget(Workspace workspace, Path path, WorkspaceFiles files,
                                        String extension, String relativePath) {
    }

    /** 已放行的配额：会话标识、上限配置、本次可用的生图模型与动态请求头。 */
    private record GenerationQuota(long sessionId, VisionModelConfig config, Map<String, String> requestHeaders) {
    }
}
