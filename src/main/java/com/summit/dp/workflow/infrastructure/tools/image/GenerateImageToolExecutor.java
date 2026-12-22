package com.summit.dp.workflow.infrastructure.tools.image;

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
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.model.domain.model.ModelCapability;
import com.summit.dp.sandbox_security.application.FileRuleMatcher;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.model.ModelHeaderTemplates;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.application.image.ModelImageEncoder;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditReport;
import com.summit.dp.workflow.infrastructure.tools.file.FileMutation;
import com.summit.dp.workflow.infrastructure.tools.file.PathFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.record.ContentDigest;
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
        description = "使用已配置的生图模型生成一张图片，保存到工作区内的新文件，不覆盖已有文件。"
                + "可用 reference_image_path 指定一张参考图，或用 reference_image_paths 按顺序指定多张参考图；都省略时按文字生成。参考图传文件路径，工作区外路径需要完全访问档。"
                + "编辑需要模型和服务端支持图片编辑接口，不支持时直接返回错误。"
                + "可传 mask_image_path 使用与首张参考图同尺寸的 PNG 蒙版，完全透明区域为待编辑位置。"
                + "background 与 output_format 是向服务端显式请求，格式或透明度不符合要求会返回失败。"
                + "prompt 必须完整自洽，path 使用相对路径。size、quality、count 均可不传：默认尺寸沿用模型配置，"
                + "未配置尺寸时为 1024x1024；默认质量沿用模型配置，未配置则由服务端决定；每次固定一张。"
                + "本地只校验参数格式，模型不支持的尺寸或质量由工具返回服务端错误信息。调用有次数上限，失败也占次数。"
                + "生成的图片随本次工具结果一并送达模型，可直接描述画面；需要重新查看像素时使用 read_image。",
        parameters = @ObjectValue(properties = {
                @ToolProperty(key = "prompt", value = @Value(type = ValueType.STRING, description = "完整、自洽的生图提示词。")),
                @ToolProperty(key = "path", value = @Value(type = ValueType.STRING, description = "相对于工作区的新图片路径，扩展名为 .png、.jpg 或 .jpeg，不覆盖已有文件。")),
                @ToolProperty(key = "reference_image_path", value = @Value(type = ValueType.STRING,
                        description = "可不传。用于润色的单张 PNG/JPEG 文件路径，支持工作区内的相对或绝对路径，工作区外路径需要完全访问档；不接受 URL 或 Base64。图片不超过 16MB、4000 万像素，保持原图字节。")),
                @ToolProperty(key = "reference_image_paths", value = @Value(type = ValueType.ARRAY,
                        arrayValue = @ArrayValue(itemType = ScalarType.STRING, minItems = 1, maxItems = ReferenceImageLoader.MAX_REFERENCES),
                        description = "可不传。按顺序提供 PNG/JPEG 的相对或绝对路径，工作区外路径需要完全访问档；每张不超过 16MB、4000 万像素，合计不超过 64MB。与 reference_image_path 互斥。")),
                @ToolProperty(key = "mask_image_path", value = @Value(type = ValueType.STRING,
                        description = "可不传。PNG 蒙版路径，工作区外路径需要完全访问档；必须同时传参考图，尺寸与首张参考图一致，包含 alpha 通道，完全透明区域为待编辑位置。")),
                @ToolProperty(key = "background", value = @Value(type = ValueType.STRING,
                        description = "可不传。transparent 请求透明背景，opaque 请求不透明背景，auto 由服务端决定。transparent 必须保存为 PNG，省略 output_format 时自动请求 png。")),
                @ToolProperty(key = "output_format", value = @Value(type = ValueType.STRING,
                        description = "可不传。显式请求 png 或 jpeg，必须与 path 扩展名一致。服务端返回的实际格式不符时失败，不通过转码伪装成功。")),
                @ToolProperty(key = "size", value = @Value(type = ValueType.STRING, description = ImageGenerationSpecValidator.SIZE_DESCRIPTION)),
                @ToolProperty(key = "quality", value = @Value(type = ValueType.STRING, description = ImageGenerationSpecValidator.QUALITY_DESCRIPTION)),
                @ToolProperty(key = "count", value = @Value(type = ValueType.INTEGER, integerValue = @IntegerValue(enums = 1),
                        description = "可不传，默认 1。每次仅生成一张图片，保存到 path 指定的文件。"))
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
                    || response.getAiMessageEntity().getImages().size() != 1, "生图模型未返回一张完整图片");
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
                    "note", "图片随本次结果一并送达模型，可直接描述画面；文件已保存到工作区。")), ToolResultType.NORMAL, Map.copyOf(metadata))
                    .withImages(List.of(ToolImage.of(ModelImageEncoder.encode(bytes, mimeTypeOf(bytes)),
                            "生成的" + target.relativePath())));
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            return ToolExecuteResult.err("生图失败: " + error.getMessage(), ToolResultType.NORMAL, Map.copyOf(metadata));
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
                "生图提示词 prompt 不能为空");
        ImageToolChecks.rejectIf(!args.path("path").isTextual() || args.path("path").asText().isBlank(),
                "生图文件路径 path 不能为空");
        return args;
    }

    /** 目标必须是工作区内的新文件：几何包含挡不住链接，真实目录还要再复核一次。 */
    private GeneratedImageTarget writableTarget(ToolExecution execution, JsonNode args) throws IOException {
        Workspace workspace = execution.getWorkspace();
        ImageToolChecks.rejectIf(workspace == null, "生图需要先配置工作区");
        String relativePath = args.path("path").asText().trim();
        ImageToolChecks.rejectIf(Path.of(relativePath).isAbsolute(), "生图文件路径必须相对于工作区");
        Path target;
        try {
            // 目标还不存在，框架按几何判定；父目录链接由 writer 的真实目录复核兜住。
            target = workspace.resolveInside(relativePath);
        } catch (OutWorkSpaceException outside) {
            throw new ClientException("生图文件只能保存在工作区内");
        }
        String lower = relativePath.toLowerCase(Locale.ROOT);
        ImageToolChecks.rejectIf(!(lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")),
                "生图文件扩展名必须是 png、jpg 或 jpeg");
        String extension = lower.endsWith(".png") ? ImageFormat.PNG.storedExtension() : ImageFormat.JPEG.storedExtension();
        WorkspaceFiles files = workspace.bridge().files();
        ImageToolChecks.rejectIf(files.exists(target), "生图目标文件已存在，请选择其它路径");
        writer.validateTarget(workspace, target);
        return new GeneratedImageTarget(workspace, target, files, extension, relativePath);
    }

    /** 配额与模型配置：只有被放行的那次调用才有模型，且上限口径与拦截器一致。 */
    private GenerationQuota authorizedQuota(ToolExecution execution) {
        Map<String, Object> attributes = execution.getAttributes();
        Long modelId = ExecutionAttributes.readLong(attributes, GenerateImageInterceptor.MODEL);
        ImageToolChecks.rejectIf(modelId == null, "请先在其它模型配置中选择生图模型");
        Object allowed = attributes.get(GenerateImageInterceptor.ALLOWED);
        ImageToolChecks.rejectIf(!(allowed instanceof List<?> ids) || !ids.contains(execution.getId()),
                "本次执行已达到生图次数上限（" + GenerateImageInterceptor.number(attributes, GenerateImageInterceptor.LIMIT) + " 次）");
        Long sessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.SESSION_ID);
        ImageToolChecks.rejectIf(sessionId == null, "生图执行缺少会话标识");
        RuntimeModel runtime = models.resolveRuntimeConfig(modelId, null);
        ImageToolChecks.rejectIf(runtime.capability() != ModelCapability.IMAGE,
                "配置的生图模型不是图片模型，请重新选择");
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
