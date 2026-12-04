package com.summit.dp.devicecontrol;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.devicecontrol.DeviceProtocol.DeviceRpcResponse;
import com.summit.dp.devicecontrol.DeviceProtocol.OnlineDeviceInfo;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 手机控机 MCP 工具目录与执行分发器。
 *
 * <p>全部工具 Schema、参数校验与错误归一化集中在 PC 侧维护，手机原生层只需稳定实现底层原子动作。</p>
 */
@Component
public class DeviceMcpToolCatalog {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(12);
    private static final Duration SCREENSHOT_TIMEOUT = Duration.ofSeconds(18);

    private final DeviceConnectionRegistry registry;
    private final ObjectMapper objectMapper;
    private final List<Map<String, Object>> toolSchemas;

    public DeviceMcpToolCatalog(DeviceConnectionRegistry registry, ObjectMapper objectMapper) {
        this.registry = registry;
        this.objectMapper = objectMapper;
        this.toolSchemas = buildSchemas();
    }

    /**
     * 返回 MCP {@code tools/list} 所需的工具定义清单。
     */
    public List<Map<String, Object>> toolDefinitions() {
        return toolSchemas;
    }

    /**
     * 执行单个 MCP 工具调用并返回标准 content 列表与错误标记。
     *
     * @param name      工具名
     * @param arguments 工具参数
     * @return 工具执行结果
     */
    public ToolCallOutput callTool(String name, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        try {
            return switch (name) {
                case "phone_list_devices" -> handleListDevices();
                case "phone_ui_tree" -> forwardAction(args, "ui_tree", DEFAULT_TIMEOUT);
                case "phone_screenshot" -> handleScreenshot(args);
                case "phone_tap" -> handleTap(args);
                case "phone_swipe" -> handleSwipe(args);
                case "phone_input_text" -> handleInputText(args);
                case "phone_keyevent" -> handleKeyevent(args);
                case "phone_launch_app" -> handleLaunchApp(args);
                case "phone_list_apps" -> forwardAction(args, "list_apps", DEFAULT_TIMEOUT);
                default -> errorOutput("未知控机工具: " + name);
            };
        } catch (IllegalArgumentException | IllegalStateException e) {
            return errorOutput(e.getMessage());
        }
    }

    private ToolCallOutput handleListDevices() {
        List<OnlineDeviceInfo> online = registry.listDevices();
        return textOutput(toPrettyJson(Map.of("count", online.size(), "devices", online)));
    }

    private ToolCallOutput handleScreenshot(Map<String, Object> args) {
        String deviceId = optionalString(args, "deviceId");
        Map<String, Object> params = stripDeviceId(args);
        params.putIfAbsent("maxWidth", 720);
        params.putIfAbsent("quality", 70);

        DeviceRpcResponse resp = registry.invoke(deviceId, "screenshot", params, SCREENSHOT_TIMEOUT);
        if (!resp.ok()) {
            return errorOutput(nonBlankOrDefault(resp.error(), "手机截屏失败"));
        }
        JsonNode data = resp.data();
        String base64 = data == null ? "" : data.path("base64").asText("");
        if (base64.isBlank()) {
            return errorOutput("手机返回的截屏数据为空");
        }
        String mimeType = data.path("mimeType").asText("image/jpeg");
        int width = data.path("width").asInt(0);
        int height = data.path("height").asInt(0);

        Map<String, Object> imageBlock = new LinkedHashMap<>();
        imageBlock.put("type", "image");
        imageBlock.put("data", base64);
        imageBlock.put("mimeType", mimeType);

        Map<String, Object> textBlock = textBlock("截屏尺寸: " + width + "x" + height + " (" + mimeType + ")");
        return new ToolCallOutput(List.of(imageBlock, textBlock), false);
    }

    private ToolCallOutput handleTap(Map<String, Object> args) {
        requireNumber(args, "x");
        requireNumber(args, "y");
        return forwardAction(args, "tap", DEFAULT_TIMEOUT);
    }

    private ToolCallOutput handleSwipe(Map<String, Object> args) {
        requireNumber(args, "startX");
        requireNumber(args, "startY");
        requireNumber(args, "endX");
        requireNumber(args, "endY");
        return forwardAction(args, "swipe", DEFAULT_TIMEOUT);
    }

    private ToolCallOutput handleInputText(Map<String, Object> args) {
        Object rawText = args.get("text");
        if (!(rawText instanceof String)) {
            throw new IllegalArgumentException("缺少字符串参数: text");
        }
        return forwardAction(args, "input_text", DEFAULT_TIMEOUT);
    }

    private ToolCallOutput handleKeyevent(Map<String, Object> args) {
        String key = optionalString(args, "key");
        if (key.isBlank()) {
            throw new IllegalArgumentException("缺少参数: key");
        }
        return forwardAction(args, "keyevent", DEFAULT_TIMEOUT);
    }

    private ToolCallOutput handleLaunchApp(Map<String, Object> args) {
        String pkg = optionalString(args, "packageName");
        String query = optionalString(args, "query");
        if (pkg.isBlank() && query.isBlank()) {
            throw new IllegalArgumentException("packageName 与 query 至少需要提供一个");
        }
        return forwardAction(args, "launch_app", DEFAULT_TIMEOUT);
    }

    private ToolCallOutput forwardAction(Map<String, Object> args, String action, Duration timeout) {
        String deviceId = optionalString(args, "deviceId");
        Map<String, Object> params = stripDeviceId(args);
        DeviceRpcResponse resp = registry.invoke(deviceId, action, params, timeout);
        if (!resp.ok()) {
            return errorOutput(nonBlankOrDefault(resp.error(), "手机执行失败"));
        }
        return textOutput(resp.data() == null ? "{\"ok\":true}" : toPrettyJson(resp.data()));
    }

    private Map<String, Object> stripDeviceId(Map<String, Object> args) {
        Map<String, Object> copy = new LinkedHashMap<>(args);
        copy.remove("deviceId");
        return copy;
    }

    private String optionalString(Map<String, Object> args, String key) {
        Object val = args.get(key);
        return val == null ? "" : val.toString().trim();
    }

    private void requireNumber(Map<String, Object> args, String key) {
        Object val = args.get(key);
        if (!(val instanceof Number)) {
            throw new IllegalArgumentException("缺少数值参数: " + key);
        }
    }

    private String nonBlankOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private String toPrettyJson(Object value) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return String.valueOf(value);
        }
    }

    private static ToolCallOutput textOutput(String text) {
        return new ToolCallOutput(List.of(textBlock(text)), false);
    }

    private static ToolCallOutput errorOutput(String message) {
        return new ToolCallOutput(List.of(textBlock(message)), true);
    }

    private static Map<String, Object> textBlock(String text) {
        return Map.of("type", "text", "text", text == null ? "" : text);
    }

    private static List<Map<String, Object>> buildSchemas() {
        return List.of(
                schema("phone_list_devices",
                        "列出当前通过 WebSocket 连接到电脑端的在线手机及屏幕分辨率、无障碍就绪状态。",
                        Map.of(),
                        List.of()),
                schema("phone_ui_tree",
                        "获取手机当前前台界面的精简无障碍控件树（DOM 节点：文本、描述、resourceId、可点击状态与 bounds 坐标）。需要手机端开启无障碍服务。",
                        Map.of(
                                "deviceId", prop("string", "目标设备 ID；仅一台设备在线时可省略"),
                                "maxDepth", prop("integer", "最大遍历层级，默认 18")
                        ),
                        List.of()),
                schema("phone_screenshot",
                        "截取手机当前屏幕并返回缩放后的 JPEG 图片与分辨率（Android 11+ 无障碍截屏，部分含 FLAG_SECURE 的金融/密码页面会被系统保护）。",
                        Map.of(
                                "deviceId", prop("string", "目标设备 ID；仅一台设备在线时可省略"),
                                "maxWidth", prop("integer", "最大宽度像素，默认 720"),
                                "quality", prop("integer", "JPEG 压缩质量 20-95，默认 70")
                        ),
                        List.of()),
                schema("phone_tap",
                        "在手机屏幕指定像素坐标点击或长按。坐标可从 phone_ui_tree 的 centerX/centerY 或截屏估算。",
                        Map.of(
                                "x", prop("number", "屏幕 X 坐标（px）"),
                                "y", prop("number", "屏幕 Y 坐标（px）"),
                                "longPress", prop("boolean", "是否长按（约 600ms），默认 false"),
                                "deviceId", prop("string", "目标设备 ID；仅一台设备在线时可省略")
                        ),
                        List.of("x", "y")),
                schema("phone_swipe",
                        "在手机屏幕上执行滑动或滚动手势（从起点坐标滑到终点坐标）。",
                        Map.of(
                                "startX", prop("number", "起点 X 坐标（px）"),
                                "startY", prop("number", "起点 Y 坐标（px）"),
                                "endX", prop("number", "终点 X 坐标（px）"),
                                "endY", prop("number", "终点 Y 坐标（px）"),
                                "durationMs", prop("integer", "滑动耗时毫秒，默认 300"),
                                "deviceId", prop("string", "目标设备 ID；仅一台设备在线时可省略")
                        ),
                        List.of("startX", "startY", "endX", "endY")),
                schema("phone_input_text",
                        "向当前聚焦或指定坐标位置的输入框填入文本（原生支持中文），可选先点击坐标聚焦。",
                        Map.of(
                                "text", prop("string", "待填入的文本内容（支持中文与换行）"),
                                "x", prop("number", "可选：先点击该 X 坐标激活输入框"),
                                "y", prop("number", "可选：先点击该 Y 坐标激活输入框"),
                                "clearFirst", prop("boolean", "是否直接替换框内原有文本，默认 true"),
                                "deviceId", prop("string", "目标设备 ID；仅一台设备在线时可省略")
                        ),
                        List.of("text")),
                schema("phone_keyevent",
                        "触发手机系统级全局导航动作：返回、回桌面、最近任务、下拉通知栏或锁屏。",
                        Map.of(
                                "key", Map.of(
                                        "type", "string",
                                        "enum", List.of("BACK", "HOME", "RECENTS", "NOTIFICATIONS", "LOCK_SCREEN"),
                                        "description", "全局按键动作"),
                                "deviceId", prop("string", "目标设备 ID；仅一台设备在线时可省略")
                        ),
                        List.of("key")),
                schema("phone_launch_app",
                        "启动手机上已安装的应用，支持传入精确 packageName 或应用名关键词模糊匹配。",
                        Map.of(
                                "packageName", prop("string", "精确包名，如 com.tencent.mm"),
                                "query", prop("string", "应用名称关键词，如 微信 / 抖音 / 设置"),
                                "deviceId", prop("string", "目标设备 ID；仅一台设备在线时可省略")
                        ),
                        List.of()),
                schema("phone_list_apps",
                        "列出手机上可启动的应用（应用名与 packageName），支持关键词过滤。",
                        Map.of(
                                "keyword", prop("string", "按名称或包名过滤的关键词，省略返回前 80 个"),
                                "deviceId", prop("string", "目标设备 ID；仅一台设备在线时可省略")
                        ),
                        List.of())
        );
    }

    private static Map<String, Object> schema(String name,
                                              String description,
                                              Map<String, Object> properties,
                                              List<String> required) {
        Map<String, Object> inputSchema = new LinkedHashMap<>();
        inputSchema.put("type", "object");
        inputSchema.put("properties", properties);
        if (!required.isEmpty()) {
            inputSchema.put("required", required);
        }
        inputSchema.put("additionalProperties", false);

        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", description);
        tool.put("inputSchema", inputSchema);
        return tool;
    }

    private static Map<String, Object> prop(String type, String description) {
        return Map.of("type", type, "description", description);
    }

    /**
     * MCP {@code tools/call} 标准输出载体。
     *
     * @param content 内容块列表
     * @param isError 是否为工具执行错误
     */
    public record ToolCallOutput(List<Map<String, Object>> content, boolean isError) {
    }
}
