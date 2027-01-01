package com.summit.lx.workflow.infrastructure.tools.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolDefinition;
import com.summit.lx.workflow.infrastructure.tools.arguments.ExecuteCommandRequest;
import com.summit.lx.workflow.infrastructure.tools.config.properties.CommandToolProperties;
import com.summit.lx.workflow.infrastructure.tools.terminal.CommandToolDefinitionExecutor;
import com.summit.lx.workflow.infrastructure.tools.terminal.backend.ManageCommandToolExecutor;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 工具定义里的 parametersJsonSchema 就是模型请求的一部分，必须是合法 JSON 且是对象型 schema。
 *
 * <p>这类错误编译期发现不了：Java 文本块同样处理转义序列，写成 {@code \"} 只会退化成裸引号，
 * 让 JSON 在运行时解析失败并阻断整批工具请求组装。所以用真实工具定义跑一次解析。</p>
 *
 * <p>旧的 {@code ToolCodecAdapter} 已随 LangChain4j 适配器退役；模型请求直接读取
 * {@link ToolDefinition#parametersJsonSchema()} 与 {@link ToolDefinition#name()}，
 * 因此契约测试改为直接断言这份 JSON，不再经过中间层。</p>
 */
class ToolDefinitionSchemaContractTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private List<ToolDefinition<?>> allDefinitions() {
        return List.of(
                AnnotatedToolTestDefinitions.create(CommandToolDefinitionExecutor.class, new CommandToolDefinitionExecutor(objectMapper, null, null, new CommandToolProperties(), null)),
                AnnotatedToolTestDefinitions.create(ManageCommandToolExecutor.class, new ManageCommandToolExecutor(objectMapper, null)));
    }

    /** 每个工具都必须给出可解析的对象型 schema，且工具名与描述可直接进模型请求。 */
    @Test
    void everyToolSchemaParsesAsModelFacingJson() {
        for (ToolDefinition<?> definition : allDefinitions()) {
            JsonNode schema = assertDoesNotThrow(() -> objectMapper.readTree(definition.parametersJsonSchema()),
                    () -> "工具 " + definition.name() + " 的 parametersJsonSchema 不是合法 JSON");
            assertTrue(schema.isObject(), () -> "工具 " + definition.name() + " 的 parametersJsonSchema 必须是 JSON 对象");
            assertTrue(schema.path("properties").isObject(), () -> "工具 " + definition.name() + " 缺少 properties 对象");
            assertEquals("object", schema.path("type").asText(), () -> "工具 " + definition.name() + " 的 schema 类型必须是 object");
            assertFalse(definition.name() == null || definition.name().isBlank(), "工具名必须可用于模型请求");
            assertFalse(definition.description() == null || definition.description().isBlank(),
                    () -> "工具 " + definition.name() + " 缺少模型可见的描述");
        }
    }

    @Test
    void executeCommandExposesOptionalShellWithoutChangingRequiredArguments() throws Exception {
        ToolDefinition<?> definition = AnnotatedToolTestDefinitions.create(CommandToolDefinitionExecutor.class, new CommandToolDefinitionExecutor(objectMapper, null, null, new CommandToolProperties(), null));

        JsonNode schema = objectMapper.readTree(definition.parametersJsonSchema());
        JsonNode required = schema.get("required");
        List<String> requiredNames = new ArrayList<>();
        required.forEach(property -> requiredNames.add(property.asText()));
        assertEquals(List.of("command", "description"), requiredNames);

        List<String> properties = new ArrayList<>();
        schema.get("properties").fieldNames().forEachRemaining(properties::add);
        assertEquals(List.of("command", "shell", "description", "background", "timeout"), properties);

        // timeout 是唯一允许模型自行声明的时限：声明只给下限，上限由执行侧封顶。
        // 框架会硬性拒收超出 schema 声明的取值，一旦在这里写 maximum，超出就会被拒而不是按标定上限封顶。
        JsonNode timeout = schema.get("properties").get("timeout");
        assertEquals("integer", timeout.path("type").asText());
        assertEquals(1, timeout.path("minimum").asInt());
        assertTrue(timeout.path("maximum").isMissingNode(),
                "schema 不得声明 maximum：超上限时只能由执行侧封顶，不能被框架直接拒收");
        assertEquals(ExecuteCommandRequest.FOREGROUND_TOOL_TIMEOUT_MILLIS,
                definition.timeout(), "注解时限（毫秒）= （标定上限 + 框架余量）× 1000，进程侧才能先于框架硬闸收尾");

        JsonNode shell = schema.get("properties").get("shell");
        assertEquals("string", shell.path("type").asText());
        List<String> shellNames = new ArrayList<>();
        shell.path("enum").forEach(value -> shellNames.add(value.asText()));
        assertEquals(List.of("cmd", "pwsh", "powershell", "bash", "sh", "zsh"), shellNames);

        String description = definition.description();
        // 解释器不由命令文本推断：这条只存在于描述里，一旦丢失模型就会反过来依赖省略 shell。
        assertTrue(description.contains("never infers the interpreter from text"),
                "必须说明运行时不从命令文本推断解释器");
        // 未指定 shell 走工作区默认、以及如何选解释器，是模型唯一的取值依据。
        assertTrue(description.toLowerCase().contains("workspace default"),
                "未指定 shell 时应说明使用工作区默认解释器");
        assertTrue(description.contains("pwsh") && description.contains("cmd") && description.contains("Linux"),
                "工具描述应明确说明如何选择解释器");
        assertFalse(description.toLowerCase().contains("do not add a shell launcher prefix"),
                "旧的启动前缀禁令必须删除，否则模型不敢显式调用其它解释器");
        assertFalse(definition.parametersJsonSchema().toLowerCase().contains("do not add a shell launcher prefix"));
    }

    /**
     * 每次调用都必须显式给 shell，且同批次的其它调用不会继承前一次的 shell 或目录：
     * 这几条是模型不敢省略参数的唯一依据，文案可以改，语义不能丢。
     */
    @Test
    void modelFacingGuidanceRequiresShellSelectionForEveryIndependentCall() throws Exception {
        ToolDefinition<?> definition = AnnotatedToolTestDefinitions.create(CommandToolDefinitionExecutor.class, new CommandToolDefinitionExecutor(objectMapper));
        // 旧实现读 codec 转换后的 ToolSpecification.description()；新实现里模型看到的就是 definition.description()。
        String description = definition.description();
        assertTrue(description.contains("Set shell on every call"),
                "必须要求模型在每次调用时显式给出 shell");
        assertTrue(description.contains("inheriting no shell or directory change"),
                "必须说明每次调用都是新进程，不继承上一次的 shell 与目录");
        assertTrue(description.contains("within one batch"),
                "必须说明同批次的其它调用也不互相继承");
        assertTrue(description.contains("; is not a CMD statement separator"),
                "必须点明分号不是 CMD 的语句分隔符");
        assertTrue(description.contains("node -e") && description.contains("does not choose the outer shell"),
                "必须说明 node -e 里的 JavaScript 不影响外层 shell 的选择");
        assertTrue(description.contains("check shell first"),
                "解析失败时应先查 shell，而不是改路径或脚本");

        JsonNode properties = objectMapper.readTree(definition.parametersJsonSchema()).get("properties");
        assertTrue(properties.get("shell").get("description").asText().contains("Set on every call"),
                "shell 参数自身也要说明每次调用都得给");
        assertTrue(properties.get("command").get("description").asText().contains("node -e"),
                "command 参数要说明引号内 node -e 里的分号不是外层分隔符");
    }

    /**
     * 描述里原先内嵌的 PowerShell / CMD JSON 示例已删除（单个工具的声明成本因此从 896 降到 300 以内），
     * 所以改用语义断言守住同一个防回归目标：Windows 上「PowerShell 语法配 pwsh、CMD 语法配 cmd」
     * 这一分工必须仍能从模型可见的文案里读到，并且示例不得回流重新撞破 token 预算。
     */
    @Test
    void modelFacingGuidancePointsAtTheMatchingWindowsShell() {
        ToolDefinition<?> definition = AnnotatedToolTestDefinitions.create(CommandToolDefinitionExecutor.class, new CommandToolDefinitionExecutor(objectMapper));
        String description = definition.description();
        assertTrue(description.contains("pwsh") && description.contains("powershell"),
                "必须点明 PowerShell 语法该选哪些 shell");
        assertTrue(description.contains("cmd"),
                "必须点明 CMD 语法该选哪个 shell");
        assertTrue(description.toLowerCase().contains("workspace default"),
                "省略 shell 时的落点必须是工作区默认解释器，模型才能判断省略的后果");
        assertFalse(description.contains("```json"),
                "描述不得再内嵌 JSON 示例，否则单个工具的声明会重新超出 token 预算");
    }
}
