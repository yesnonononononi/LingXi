package com.summit.dp.workflow.infrastructure.tools.checklist;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.checklist.domain.model.ChecklistRules;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.dp.workflow.infrastructure.tools.config.ToolDefinitionSchemaGate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 清单工具必须过真实的 Schema 门禁，并且带上「与 create_plan 的边界」说明。
 *
 * <p>门禁本体在这里是同一个实现（不是测试里另写的近似），所以它一旦被改成永远通过，
 * 这几条用例仍是绿的——但其它故意写坏的用例会红（见 {@code ToolDefinitionSchemaGateTest}）。</p>
 */
class ChecklistToolSchemaTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ToolDefinitionSchemaGate gate = new ToolDefinitionSchemaGate(null, objectMapper);

    @Test
    @DisplayName("全部清单工具一起过门禁：参数 Schema 都是合法 JSON 对象")
    void allChecklistToolsPassTheRealSchemaGate() throws Exception {
        Map<String, ToolDefinition<?>> definitions = new LinkedHashMap<>();
        definitions.put("createChecklistTool", definition(CreateChecklistTool.class));
        definitions.put("getCurrentChecklistTool", definition(GetCurrentChecklistTool.class));
        definitions.put("getChecklistTool", definition(GetChecklistTool.class));
        definitions.put("updateChecklistStepTool", definition(UpdateChecklistStepTool.class));
        definitions.put("modifyChecklistTool", definition(ModifyChecklistTool.class));
        definitions.put("deleteChecklistTool", definition(DeleteChecklistTool.class));

        assertEquals(List.of(), gate.check(definitions));
        for (ToolDefinition<?> definition : definitions.values()) {
            JsonNode schema = objectMapper.readTree(definition.parametersJsonSchema());
            assertEquals("object", schema.path("type").asText(), definition.name() + " 根节点必须是 object");
            assertFalse(schema.path("additionalProperties").asBoolean(true),
                    definition.name() + " 必须显式关闭 additionalProperties");
        }
    }

    @Test
    void getCurrentChecklistIsReadOnlyAndCannotAcceptAnotherSessionId() throws Exception {
        JsonNode schema = buildSchema(GetCurrentChecklistTool.class);
        assertTrue(schema.path("properties").isMissingNode() || schema.path("properties").isEmpty());
        assertFalse(schema.path("additionalProperties").asBoolean(true));
        assertTrue(resolveRequiredFields(schema).isEmpty());
        assertEquals(ConcurrentPolicy.CONCURRENT, definition(GetCurrentChecklistTool.class).concurrentPolicy());
        assertFalse(definition(GetCurrentChecklistTool.class).hasSideEffects());
        assertTrue(definition(GetCurrentChecklistTool.class).readOnly());
    }

    @Test
    @DisplayName("create_checklist 的步骤数组上下限与领域常量同源")
    void createChecklistSchemaBindsStepBoundsToDomainConstants() throws Exception {
        JsonNode schema = buildSchema(CreateChecklistTool.class);
        JsonNode steps = schema.path("properties").path("steps");

        assertEquals("array", steps.path("type").asText());
        assertEquals(ChecklistRules.MIN_STEPS, steps.path("minItems").asInt());
        assertEquals(ChecklistRules.MAX_STEPS, steps.path("maxItems").asInt());
        assertEquals(List.of("title", "steps"), resolveRequiredFields(schema));
    }

    @Test
    @DisplayName("步骤工具公开回退、进行中与三个终态")
    void updateStepSchemaExposesExplicitStartAndOutcomes() throws Exception {
        JsonNode status = buildSchema(UpdateChecklistStepTool.class).path("properties").path("status");

        assertEquals("string", status.path("type").asText());
        List<String> enums = new java.util.ArrayList<>();
        status.path("enum").forEach(node -> enums.add(node.asText()));
        assertEquals(List.of("PENDING", "IN_PROGRESS", "COMPLETED", "FAILED", "SKIPPED"), enums);
    }

    @Test
    void deleteSchemaExposesOptionalCompletionFlag() throws Exception {
        JsonNode schema = buildSchema(DeleteChecklistTool.class);
        assertEquals("boolean", schema.path("properties").path("completeOpenSteps").path("type").asText());
        assertEquals(List.of("checklistId"), resolveRequiredFields(schema));
    }

    @Test
    void updateSchemaExposesOptionalContinueNextStepFlag() throws Exception {
        JsonNode schema = buildSchema(UpdateChecklistStepTool.class);
        assertEquals("boolean", schema.path("properties").path("continueNextStep").path("type").asText());
        assertTrue(resolveRequiredFields(schema).isEmpty());
        assertEquals(List.of("stepId", "status"), resolveRequiredFields(schema.path("oneOf").get(0)));
        assertEquals(List.of("updates"), resolveRequiredFields(schema.path("oneOf").get(1)));

        JsonNode properties = schema.path("properties");
        JsonNode updates = properties.path("updates");
        assertEquals("array", updates.path("type").asText());
        assertEquals(1, updates.path("minItems").asInt());
        assertEquals(ChecklistRules.MAX_STEPS, updates.path("maxItems").asInt());
        JsonNode item = updates.path("items");
        assertEquals(List.of("stepId", "status"), resolveRequiredFields(item));
        assertEquals("integer", item.path("properties").path("stepId").path("type").asText());
        assertEquals(properties.path("status").path("enum"), item.path("properties").path("status").path("enum"));
    }

    @Test
    @DisplayName("modify_checklist 用嵌套 schema 表达补丁：步骤内容项是对象数组")
    void modifyChecklistSchemaDescribesNestedPatch() throws Exception {
        JsonNode schema = buildSchema(ModifyChecklistTool.class);
        JsonNode contentItem = schema.path("properties").path("stepContents").path("items");

        assertEquals("object", contentItem.path("type").asText());
        assertEquals(List.of("stepId", "content"), resolveRequiredFields(contentItem));
        assertTrue(schema.path("required").toString().contains("checklistId"), "必须要求权威清单标识");
    }

    @Test
    @DisplayName("工具描述写明与 create_plan 的边界，并说明何时才建清单")
    void descriptionsStateTheBoundaryWithCreatePlan() {
        for (Class<? extends ToolExecutor> type : List.of(CreateChecklistTool.class,
                GetCurrentChecklistTool.class, GetChecklistTool.class, UpdateChecklistStepTool.class,
                ModifyChecklistTool.class, DeleteChecklistTool.class)) {
            String description = type.getAnnotation(com.summit.core.anno.Tool.class).description();
            assertTrue(description.toLowerCase().contains("create_plan"),
                    type.getSimpleName() + " 的描述必须点明与 create_plan 的边界");
        }
        String createDescription = CreateChecklistTool.class.getAnnotation(com.summit.core.anno.Tool.class)
                .description();
        assertTrue(createDescription.contains("multi-step tasks"),
                "必须说明只对多步任务建清单");
        assertTrue(createDescription.contains("single-step tasks do not need a checklist"),
                "必须说明单步任务不要建清单");
    }

    @Test
    @DisplayName("默认智能体的出厂工具清单包含全部清单工具：否则它用不了清单")
    void defaultAgentToolsContainChecklistTools() {
        assertTrue(ToolCatalog.DEFAULT_AGENT_TOOLS.containsAll(List.of(
                ToolCatalog.CREATE_CHECKLIST, ToolCatalog.GET_CURRENT_CHECKLIST, ToolCatalog.GET_CHECKLIST,
                ToolCatalog.UPDATE_CHECKLIST_STEP, ToolCatalog.MODIFY_CHECKLIST, ToolCatalog.DELETE_CHECKLIST)));
    }

    @Test
    @DisplayName("get_checklist 只读、必须给权威标识，且不接受会话标识")
    void getChecklistIsReadOnlyAndRequiresTheAuthoritativeId() throws Exception {
        JsonNode schema = buildSchema(GetChecklistTool.class);

        assertEquals(List.of("checklistId"), resolveRequiredFields(schema));
        assertEquals("integer", schema.path("properties").path("checklistId").path("type").asText());
        assertTrue(schema.path("properties").path("sessionId").isMissingNode(),
                "会话归属只能来自执行上下文，模型不能指定");
        assertFalse(schema.path("additionalProperties").asBoolean(true));
        assertEquals(ConcurrentPolicy.CONCURRENT, definition(GetChecklistTool.class).concurrentPolicy());
        assertFalse(definition(GetChecklistTool.class).hasSideEffects());
        assertTrue(definition(GetChecklistTool.class).readOnly());
    }

    private JsonNode buildSchema(Class<? extends ToolExecutor> type) throws Exception {
        return objectMapper.readTree(definition(type).parametersJsonSchema());
    }

    private List<String> resolveRequiredFields(JsonNode schema) {
        List<String> required = new java.util.ArrayList<>();
        schema.path("required").forEach(node -> required.add(node.asText()));
        return required;
    }

    private ToolDefinition<?> definition(Class<? extends ToolExecutor> type) {
        ToolExecutor executor = mock(type);
        return AnnotatedToolTestDefinitions.create(type, executor);
    }
}
