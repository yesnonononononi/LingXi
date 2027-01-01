package com.summit.lx.workflow.infrastructure.tools.image;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.GeneratedAttachments;
import com.summit.core.agent.Image;
import com.summit.core.conf.VisionModelConfig;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.TokenUsageEntity;
import com.summit.core.model.ModelGateway;
import com.summit.core.model.ModelProtocol;
import com.summit.core.model.ModelProvider;
import com.summit.core.model.image.ImageGenerationOptions;
import com.summit.core.model.image.ImageModel;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.edit.EditDiffer;
import com.summit.lx.workflow.infrastructure.tools.file.record.ContentDigest;
import com.summit.lx.workflow.infrastructure.tools.file.record.DefaultFileRecordManager;
import com.summit.lx.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.lx.workflow.infrastructure.tools.file.record.FileRecordManager;
import com.summit.lx.workflow.infrastructure.tools.file.record.InMemoryFileRecordStore;
import com.summit.harness.net.openai.image.DefaultImageModel;
import com.summit.runtime.model.DefaultModelGateway;
import com.summit.runtime.workspace.LocalWorkspace;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 外部调用、工作区写入和执行配额必须同时受约束。 */
class GenerateImageToolExecutorTest {
    @TempDir Path root;
    private final ObjectMapper mapper = new ObjectMapper();
    private final FileRecordManager records = new DefaultFileRecordManager(new InMemoryFileRecordStore());
    private final ModelService models = mock(ModelService.class);
    private final ImageModel imageModel = mock(ImageModel.class);
    /** 网关建模型时实际收到的配置：用来确认走了对的能力族与关掉重试。 */
    private final List<VisionModelConfig> created = new CopyOnWriteArrayList<>();
    /** 每个用例自己决定建出哪个生图实现：真 HTTP 或 mock。 */
    private Function<VisionModelConfig, ImageModel> modelFactory = config -> imageModel;
    /** 真网关 + 单一图片 provider：路由、命令分派与用量结算走生产同一条链路。 */
    private final ModelGateway gateway = DefaultModelGateway.withBuiltInBindings(List.of(new ModelProvider<VisionModelConfig, ImageModel>() {
        @Override
        public ModelProtocol protocol() { return ModelProtocol.OPENAI; }

        @Override
        public Class<VisionModelConfig> configType() { return VisionModelConfig.class; }

        @Override
        public Class<ImageModel> modelType() { return ImageModel.class; }

        @Override
        public ImageModel create(VisionModelConfig config) {
            created.add(config);
            return modelFactory.apply(config);
        }
    }));

    private void runtimeImageModel(VisionModelConfig config) {
        when(models.resolveRuntimeConfig(eq(9L), isNull()))
                .thenReturn(new RuntimeModel(config, false, ModelCapability.IMAGE));
    }

    private GenerateImageToolExecutor executor() throws Exception {
        runtimeImageModel(VisionModelConfig.builder()
                .modelName("image-test").protocol(ModelProtocol.OPENAI).maxRetries(5).build());
        modelFactory = config -> imageModel;
        when(imageModel.generate(anyString(), any(ImageGenerationOptions.class), anyMap())).thenReturn(ChatResponseEntity.builder()
                .aiMessageEntity(AiMessageEntity.builder().attachments(GeneratedAttachments.ofImages(List.of(Image.from(Base64.getEncoder().encodeToString(png()))))).build())
                .tokenUsage(TokenUsageEntity.of(95, 15, 80)).build());
        return new GenerateImageToolExecutor(mapper, models, gateway, new GeneratedImageFileWriter(),
                new ImageCacheDirectory(root.resolve("cache").toString()), new ImageGenerationSpecValidator(), new ReferenceImageLoader(),
                new FileEditRecorder(new EditDiffer(), records));
    }

    private ToolExecution call(String path) throws Exception {
        Map<String,Object> attributes = new HashMap<>();
        attributes.put(ExecutionAttributes.SESSION_ID, 42L);
        attributes.put(GenerateImageInterceptor.MODEL, 9L);
        attributes.put(GenerateImageInterceptor.LIMIT, 1);
        attributes.put(GenerateImageInterceptor.ALLOWED, List.of("call-1"));
        return ToolExecution.builder().id("call-1").executionId("100").eventMetaData(Map.of("turnId", "7"))
                .workspace(new LocalWorkspace("w", root.toString())).attributes(attributes)
                .args(mapper.writeValueAsString(Map.of("prompt","A red sailboat with a white sail", "path",path))).build();
    }

    @Test void writesExactBytesAndReturnsPersistentPreviewAndUsage() throws Exception {
        ToolExecuteResult result = executor().execute(call("art/boat.png"));
        assertTrue(result.isSuccess(),result.getToolOutput());
        assertArrayEquals(png(),Files.readAllBytes(root.resolve("art/boat.png")));
        JsonNode receipt = mapper.readTree(result.getToolOutput());
        assertEquals("art/boat.png",receipt.path("path").asText());
        assertTrue(receipt.path("previewUrl").asText().startsWith("/a/images/42/"));
        assertEquals(95,mapper.valueToTree(result.getToolMetaData().get(GenerateImageInterceptor.USAGE)).path("totalTokens").asInt());
        verify(imageModel).generate("A red sailboat with a white sail", new ImageGenerationOptions("1024x1024", null, 1), Map.of());
        assertEquals("1024x1024", receipt.path("size").asText());
        // 生成的图也走图片通道：模型不用再 read_image 一次就能描述画面。
        assertEquals(1, result.getImages().size());
        assertEquals("Generated art/boat.png", result.getImages().getFirst().caption());
        assertEquals("image/png", result.getImages().getFirst().image().getMimeType());
        assertEquals(Base64.getEncoder().encodeToString(png()),
                result.getImages().getFirst().image().getBase64Data());
        assertEquals(1, created.size());
        assertEquals(0, created.getLast().getMaxRetries());
    }

    @Test void refusesOutsidePathsAndExistingFilesBeforeCharging() throws Exception {
        GenerateImageToolExecutor executor = executor();
        Files.writeString(root.resolve("existing.png"),"keep");
        for(String path:List.of("../escape.png","existing.png","bad.txt",root.resolve("absolute.png").toString())) {
            assertFalse(executor.execute(call(path)).isSuccess(),path);
        }
        assertEquals("keep",Files.readString(root.resolve("existing.png")));
        verifyNoInteractions(imageModel);
    }

    @Test void refusesCallsWithoutQuotaAndDoesNotInvokeTheModel() throws Exception {
        GenerateImageToolExecutor executor=executor();
        ToolExecution call=call("out.png");
        call.getAttributes().put(GenerateImageInterceptor.ALLOWED,List.of());
        assertFalse(executor.execute(call).isSuccess());
        assertFalse(Files.exists(root.resolve("out.png")));
        verifyNoInteractions(imageModel);
    }

    @Test void outputExtensionMatchesActualJpegBytes() throws Exception {
        ToolExecuteResult result=executor().execute(call("art/boat.jpg"));
        assertTrue(result.isSuccess(),result.getToolOutput());
        assertEquals(ImageFormat.JPEG,ImageFormat.detect(Files.readAllBytes(root.resolve("art/boat.jpg"))));
    }

    @Test void rejectsWorkspaceLinksPointingOutsideBeforeCharging(@TempDir Path outside) throws Exception {
        try { Files.createSymbolicLink(root.resolve("outside-link"), outside); }
        catch (Exception unavailable) { Assumptions.assumeTrue(false,"当前环境不允许创建符号链接"); }
        GenerateImageToolExecutor executor=executor();
        assertFalse(executor.execute(call("outside-link/escape.png")).isSuccess());
        assertFalse(Files.exists(outside.resolve("escape.png")));
        verifyNoInteractions(imageModel);
    }

    @Test void writingFailureRetainsBilledUsage() throws Exception {
        GenerateImageToolExecutor executor=executor();
        Files.writeString(root.resolve("not-a-directory"),"keep");
        ToolExecuteResult result=executor.execute(call("not-a-directory/boat.png"));
        assertFalse(result.isSuccess());
        assertNotNull(result.getToolMetaData().get(GenerateImageInterceptor.USAGE));
        verify(imageModel).generate(anyString(), any(ImageGenerationOptions.class), anyMap());
    }

    @Test void forwardsPerCallSpecificationsAndRejectsInvalidSizesBeforeCallingProvider() throws Exception {
        GenerateImageToolExecutor executor = executor();
        ToolExecution call = call("art/wide.png");
        call.setArgs(mapper.writeValueAsString(Map.of("prompt", "wide scene", "path", "art/wide.png",
                "size", "123x456", "quality", "custom-quality")));
        assertTrue(executor.execute(call).isSuccess());
        verify(imageModel).generate("wide scene", new ImageGenerationOptions("123x456", "custom-quality", 1), Map.of());
        clearInvocations(imageModel);
        created.clear();
        call.setArgs(mapper.writeValueAsString(Map.of("prompt", "bad size", "path", "art/bad.png", "size", "123*456")));
        ToolExecuteResult result = executor.execute(call);
        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("positive integer widthxheight"), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("omit to use the default"), result.getToolOutput());
        assertFalse(Files.exists(root.resolve("art/bad.png")));
        assertTrue(created.isEmpty(), "不该创建模型");
        verifyNoInteractions(imageModel);
    }

    @Test void returnsTheRealServiceErrorWhenFormattedSpecificationsAreUnsupported() throws Exception {
        GenerateImageToolExecutor executor = executor();
        AtomicReference<JsonNode> received = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/images/generations", exchange -> {
            received.set(mapper.readTree(exchange.getRequestBody()));
            byte[] error = "{\"error\":{\"message\":\"unsupported size 123x456\",\"type\":\"invalid_request_error\",\"code\":\"invalid_size\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(400, error.length);
            try (OutputStream output = exchange.getResponseBody()) { output.write(error); }
        });
        server.start();
        try {
            runtimeImageModel(VisionModelConfig.builder()
                    .modelName("gpt-image-1").protocol(ModelProtocol.OPENAI)
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/images/generations").apiKey("test-key").build());
            modelFactory = this::imageModelOf;
            ToolExecution call = call("unsupported.png");
            call.setArgs(mapper.writeValueAsString(Map.of("prompt", "draw", "path", "unsupported.png", "size", "123x456")));
            ToolExecuteResult result = executor.execute(call);
            assertFalse(result.isSuccess());
            assertNotNull(received.get());
            assertEquals("123x456", received.get().path("size").asText());
            // 真实服务错误原样失败、不落文件：HTTP 状态与服务端 error.message 都必须出现在文案里。
            assertTrue(result.getToolOutput()
                            .contains("Image generations failed with HTTP 400: invalid_size: unsupported size 123x456"),
                    result.getToolOutput());
            assertFalse(Files.exists(root.resolve("unsupported.png")));
        } finally {
            server.stop(0);
        }
    }

    @Test void advertisesOptionalSpecificationsAndTheirDefaultsInTheActualToolSchema() throws Exception {
        ToolDefinition<GenerateImageToolExecutor> definition = AnnotatedToolTestDefinitions.create(GenerateImageToolExecutor.class, executor());
        JsonNode schema = mapper.readTree(definition.parametersJsonSchema());
        assertEquals(mapper.valueToTree(List.of("prompt", "path")), schema.path("required"));
        assertFalse(schema.path("additionalProperties").asBoolean());
        JsonNode properties = schema.path("properties");
        assertEquals("string", properties.path("reference_image_path").path("type").asText());
        assertTrue(properties.path("reference_image_path").path("description").asText().contains("reference image"),
                "参考图路径参数必须自带说明");
        JsonNode referencePaths = properties.path("reference_image_paths");
        assertEquals("array", referencePaths.path("type").asText());
        assertEquals("string", referencePaths.path("items").path("type").asText());
        assertEquals(1, referencePaths.path("minItems").asInt());
        assertEquals(16, referencePaths.path("maxItems").asInt());
        assertEquals("string", properties.path("mask_image_path").path("type").asText());
        assertTrue(properties.path("mask_image_path").path("description").asText().contains("transparent"),
                "掩码参数必须说明透明像素标记要编辑的区域");
        assertEquals("string", properties.path("background").path("type").asText());
        assertEquals("string", properties.path("output_format").path("type").asText());
        assertEquals("string", properties.path("size").path("type").asText());
        assertTrue(properties.path("size").path("description").asText().contains("defaults to the model size"),
                "尺寸参数必须说明默认取模型配置");
        assertTrue(properties.path("size").path("description").asText().contains("1024x1024"),
                "模型未配尺寸时的兜底值必须写在参数说明里");
        assertTrue(properties.path("quality").path("description").asText().contains("defaults to the model quality"),
                "质量参数必须说明默认取模型配置");
        assertTrue(properties.path("count").path("default").isMissingNode(),
                "默认值只承诺在 description 里，框架不再发射也不兑现 default 关键字");
        assertTrue(properties.path("count").path("description").asText().contains("always 1"),
                "count 只能为 1，且默认值只承诺在描述里");
        assertEquals(mapper.valueToTree(List.of(1)), properties.path("count").path("enum"));
        assertTrue(definition.description().contains("never overwrites"),
                "工具描述必须说明不会覆盖已有文件");
        assertTrue(definition.description().contains("attached"),
                "工具描述必须说明生成的图随本结果返回");
    }

    /** 新图落盘即登记：清单里能看到这张图，回滚凭字节摘要认出它还是不是它。 */
    @Test void recordsTheNewImageWithItsByteDigest() throws Exception {
        ToolExecuteResult result = executor().execute(call("art/boat.png"));

        assertTrue(result.isSuccess(), result.getToolOutput());
        FileRecord record = records.listRecords("100").getFirst();
        assertEquals(root.resolve("art/boat.png").toAbsolutePath().normalize().toString(), record.filePath());
        assertNull(record.baseline(), "产物之前不存在，回滚动作就是删掉它");
        assertEquals("", record.diff(), "图片没有文本行可标，不硬凑假差异");
        assertEquals(ContentDigest.computeBytes(png()), record.contentDigest(), "摘要按落盘字节算");
        assertEquals("7", record.turnId(), "轮次取自事件元数据");
        assertNotNull(result.getToolMetaData().get("fileEdit"), "落盘即下发改动定位元数据");
    }

    /** 动态请求头模板按单次运行上下文渲染进生图命令，静态头仍落在配置里。 */
    @Test void rendersDynamicHeaderTemplatesIntoTheGenerationCommand() throws Exception {
        GenerateImageToolExecutor executor = executor();
        when(models.resolveRuntimeConfig(eq(9L), isNull())).thenReturn(new RuntimeModel(
                VisionModelConfig.builder().modelName("image-test").protocol(ModelProtocol.OPENAI).maxRetries(5).build(),
                false, ModelCapability.IMAGE,
                new RuntimeModel.HeaderTemplates(Map.of("Command-Session-Id", "{{sessionId}}"), Map.of())));
        ToolExecuteResult result = executor.execute(call("art/session.png"));
        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(imageModel).generate(anyString(), any(ImageGenerationOptions.class), eq(Map.of("Command-Session-Id", "42")));
    }

    /** 框架自带的生图实现：真实发请求，用于校验 per-call 规格确实进了线上请求体。 */
    private ImageModel imageModelOf(VisionModelConfig selected) {
        return new DefaultImageModel(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(), mapper, selected);
    }

    private byte[] png() throws Exception {
        BufferedImage image=new BufferedImage(3,2,BufferedImage.TYPE_INT_ARGB);
        image.setRGB(1,1,0xffe87832);
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        ImageIO.write(image,"png",output);
        return output.toByteArray();
    }
}
