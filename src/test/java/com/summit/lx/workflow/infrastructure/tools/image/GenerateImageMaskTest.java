package com.summit.lx.workflow.infrastructure.tools.image;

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
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.edit.EditDiffer;
import com.summit.lx.workflow.infrastructure.tools.file.record.DefaultFileRecordManager;
import com.summit.lx.workflow.infrastructure.tools.file.record.InMemoryFileRecordStore;
import com.summit.harness.net.openai.image.DefaultImageModel;
import com.summit.runtime.model.DefaultModelGateway;
import com.summit.runtime.workspace.LocalWorkspace;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 蒙版须进入真实请求，输出要求不满足时仍保留已产生用量。 */
class GenerateImageMaskTest {
    @TempDir Path root;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ModelService models = mock(ModelService.class);
    /** 网关建模型时实际收到的配置：用来确认走的是图片族。 */
    private final List<VisionModelConfig> created = new CopyOnWriteArrayList<>();
    /** 每个用例自己决定建出哪个生图实现：真 HTTP 或 mock。 */
    private Function<VisionModelConfig, ImageModel> modelFactory = config -> {
        throw new IllegalStateException("本用例不应创建模型");
    };
    /** 真网关 + 单一图片 provider：命令分派与用量结算走生产同一条链路。 */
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void uploadsOrderedReferencesMaskAndOutputRequirements(boolean multiple) throws Exception {
        byte[] reference = image("transparent", 3);
        byte[] second = image("jpeg", 4);
        byte[] mask = image("mask", 3);
        Files.write(root.resolve("ref.png"), reference);
        Files.write(root.resolve("second.jpg"), second);
        Files.write(root.resolve("mask.png"), mask);
        AtomicReference<byte[]> request = new AtomicReference<>();
        AtomicReference<String> route = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            route.set(exchange.getRequestURI().getPath());
            request.set(exchange.getRequestBody().readAllBytes());
            byte[] body = mapper.writeValueAsBytes(Map.of("created", 1,
                    "data", List.of(Map.of("b64_json", Base64.getEncoder().encodeToString(reference))),
                    "usage", Map.of("input_tokens", 15, "output_tokens", 80, "total_tokens", 95)));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream stream = exchange.getResponseBody()) { stream.write(body); }
        });
        server.start();
        try {
            runtimeImageModel(VisionModelConfig.builder()
                    .modelName("image-test").protocol(ModelProtocol.OPENAI).apiKey("test-key")
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/images/edits").build());
            modelFactory = this::imageModelOf;
            Map<String, Object> args = arguments();
            if (multiple) {
                args.remove("reference_image_path");
                args.put("reference_image_paths", List.of("ref.png", root.resolve("second.jpg").toString()));
            }
            ToolExecuteResult result = executor().execute(call(args));
            assertTrue(result.isSuccess(), result.getToolOutput());
            assertEquals(1, calls.get());
            assertEquals("/v1/images/edits", route.get());
            String multipart = new String(request.get(), StandardCharsets.ISO_8859_1);
            String payload = new String(mask, StandardCharsets.ISO_8859_1);
            int maskOffset = multipart.indexOf("name=\"mask\"");
            assertTrue(maskOffset >= 0, multipart);
            assertTrue(multipart.substring(maskOffset).contains(payload), "蒙版原始字节必须随 mask 文件上传");
            int firstOffset = multipart.indexOf(new String(reference, StandardCharsets.ISO_8859_1));
            assertTrue(firstOffset >= 0 && firstOffset < maskOffset, multipart);
            if (multiple) {
                int secondOffset = multipart.indexOf(new String(second, StandardCharsets.ISO_8859_1));
                assertTrue(secondOffset > firstOffset && secondOffset < maskOffset, multipart);
                assertEquals(2, multipart.split("name=\"image\\[\\]\"", -1).length - 1, multipart);
            }
            assertTrue(multipart.contains("name=\"background\"\r\n\r\ntransparent"));
            assertTrue(multipart.contains("name=\"output_format\"\r\n\r\npng"));
            assertArrayEquals(reference, Files.readAllBytes(root.resolve("out.png")));
            assertArrayEquals(mask, Files.readAllBytes(root.resolve("mask.png")));
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"no-reference", "wrong-size", "matches-second", "rgb", "opaque", "semi", "jpeg", "missing", "outside", "null", "number"})
    void rejectsInvalidMasksBeforeCreatingTheProvider(String problem) throws Exception {
        Files.write(root.resolve("ref.png"), image("transparent", 3));
        Files.write(root.resolve("mask.png"), image("transparent", 3));
        Map<String, Object> args = arguments();
        switch (problem) {
            case "no-reference" -> args.remove("reference_image_path");
            case "wrong-size" -> Files.write(root.resolve("mask.png"), image("transparent", 4));
            case "matches-second" -> {
                Files.write(root.resolve("first.png"), image("transparent", 4));
                args.remove("reference_image_path");
                args.put("reference_image_paths", List.of("first.png", "ref.png"));
            }
            case "rgb", "opaque", "semi", "jpeg" -> Files.write(root.resolve("mask.png"), image(problem, 3));
            case "missing" -> args.put("mask_image_path", "missing.png");
            case "outside" -> args.put("mask_image_path", "../outside.png");
            case "null" -> args.put("mask_image_path", null);
            case "number" -> args.put("mask_image_path", 123);
            default -> fail(problem);
        }
        runtimeImageModel(VisionModelConfig.builder()
                .modelName("image-test").protocol(ModelProtocol.OPENAI).build());
        ToolExecuteResult result = executor().execute(call(args));
        assertFalse(result.isSuccess(), problem);
        if ("matches-second".equals(problem)) assertTrue(result.getToolOutput().contains("first reference image"), result.getToolOutput());
        assertTrue(created.isEmpty(), "不该创建模型");
        assertFalse(Files.exists(root.resolve("out.png")));
    }

    @ParameterizedTest
    @CsvSource({"rgb,transparent,png,alpha", "opaque,transparent,png,no transparent pixels", "semi,transparent,png,no transparent pixels",
            "jpeg,auto,png,requested png format", "transparent,opaque,png,opaque background"})
    void rejectsNonconformingRawOutputsBeforeSavingAndKeepsUsage(String mode, String background, String format, String error) throws Exception {
        Files.write(root.resolve("ref.png"), image("transparent", 3));
        Files.write(root.resolve("mask.png"), image("transparent", 3));
        ImageModel model = mock(ImageModel.class);
        runtimeImageModel(VisionModelConfig.builder()
                .modelName("image-test").protocol(ModelProtocol.OPENAI).build());
        modelFactory = config -> model;
        when(model.edit(any(Image.class), any(Image.class), anyString(), any(), anyMap())).thenReturn(ChatResponseEntity.builder()
                .aiMessageEntity(AiMessageEntity.builder().attachments(GeneratedAttachments.ofImages(List.of(Image.from(Base64.getEncoder().encodeToString(image(mode, 3)))))).build())
                .tokenUsage(TokenUsageEntity.of(95, 15, 80)).build());
        Map<String, Object> args = arguments();
        args.put("background", background);
        args.put("output_format", format);
        ToolExecuteResult result = executor().execute(call(args));
        assertFalse(result.isSuccess(), mode);
        assertTrue(result.getToolOutput().contains(error), result.getToolOutput());
        assertFalse(Files.exists(root.resolve("out.png")));
        assertEquals(95, mapper.valueToTree(result.getToolMetaData().get(GenerateImageInterceptor.USAGE)).path("totalTokens").asInt());
        verify(model).edit(any(Image.class), any(Image.class), eq("保留轮廓，润色蒙版区域"),
                eq(new ImageGenerationOptions("1024x1024", null, 1, background, format)), anyMap());
    }

    /** 框架自带的生图实现：对本地 HTTP 端点发真实请求，蒙版必须真的进入 multipart 请求体。 */
    private ImageModel imageModelOf(VisionModelConfig selected) {
        return new DefaultImageModel(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(), mapper, selected);
    }

    private GenerateImageToolExecutor executor() {
        return new GenerateImageToolExecutor(mapper, models, gateway, new GeneratedImageFileWriter(),
                new ImageCacheDirectory(root.resolve("cache").toString()), new ImageGenerationSpecValidator(), new ReferenceImageLoader(),
                new FileEditRecorder(new EditDiffer(), new DefaultFileRecordManager(new InMemoryFileRecordStore())));
    }

    private Map<String, Object> arguments() {
        Map<String, Object> args = new HashMap<>();
        args.put("prompt", "保留轮廓，润色蒙版区域");
        args.put("path", "out.png");
        args.put("reference_image_path", "ref.png");
        args.put("mask_image_path", "mask.png");
        args.put("background", "transparent");
        return args;
    }

    private ToolExecution call(Map<String, Object> args) throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(ExecutionAttributes.SESSION_ID, 42L);
        attributes.put(GenerateImageInterceptor.MODEL, 9L);
        attributes.put(GenerateImageInterceptor.LIMIT, 1);
        attributes.put(GenerateImageInterceptor.ALLOWED, List.of("mask-1"));
        return ToolExecution.builder().id("mask-1").executionId("100").workspace(new LocalWorkspace("w", root.toString()))
                .attributes(attributes).args(mapper.writeValueAsString(args)).build();
    }

    private byte[] image(String mode, int width) throws Exception {
        boolean rgb = mode.equals("rgb") || mode.equals("jpeg");
        BufferedImage image = new BufferedImage(width, 2, rgb ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        if (mode.equals("opaque") || mode.equals("semi")) {
            for (int y = 0; y < 2; y++) for (int x = 0; x < width; x++) image.setRGB(x, y, mode.equals("semi") ? 0x80eeeeee : 0xffeeeeee);
        }
        image.setRGB(1, 1, mode.equals("mask") ? 0xffffffff : 0xffe87832);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, mode.equals("jpeg") ? "jpg" : "png", output));
        return output.toByteArray();
    }
}
