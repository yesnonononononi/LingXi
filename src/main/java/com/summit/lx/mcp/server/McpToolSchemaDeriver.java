package com.summit.lx.mcp.server;

import com.summit.core.anno.Tool;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.OptionalBoolean;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.anno.type.Value;
import com.summit.core.tool.ToolExecutor;
import org.springframework.aop.support.AopUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 从 {@link Tool} / {@link ToolProperty} 注解元数据派生标准 MCP 工具描述符的工具类，
 * 供所有后端内置 MCP 服务复用，保证对外 Schema 与后端参数解析严格同源。
 */
public final class McpToolSchemaDeriver {

    private McpToolSchemaDeriver() {
    }

    /** 从单个 {@link ToolExecutor} 派生标准 MCP {@code tools/list} 条目。 */
    public static Map<String, Object> deriveToolDescriptor(String fallbackName, ToolExecutor executor) {
        Class<?> targetClass = AopUtils.getTargetClass(executor);
        Tool annotation = targetClass.getAnnotation(Tool.class);
        if (annotation == null) {
            throw new IllegalStateException("MCP 工具缺少 @Tool 注解: " + targetClass.getName());
        }
        String name = annotation.name().isBlank() ? fallbackName : annotation.name();
        String description = annotation.description() == null ? "" : annotation.description().trim();
        Map<String, Object> inputSchema = deriveObjectSchema(annotation.parameters());
        return Map.of("name", name, "description", description, "inputSchema", inputSchema);
    }

    private static Map<String, Object> deriveObjectSchema(ObjectValue objectValue) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        for (ToolProperty prop : objectValue.properties()) {
            Value value = prop.value();
            Map<String, Object> propSchema = new LinkedHashMap<>();
            propSchema.put("type", value.type().name().toLowerCase(Locale.ROOT));
            if (value.description() != null && !value.description().isBlank()) {
                propSchema.put("description", value.description());
            }
            properties.put(prop.key(), propSchema);
        }
        schema.put("properties", properties);
        if (objectValue.required().length > 0) {
            schema.put("required", List.of(objectValue.required()));
        }
        if (objectValue.additionalProperties() == OptionalBoolean.FALSE) {
            schema.put("additionalProperties", false);
        } else if (objectValue.additionalProperties() == OptionalBoolean.TRUE) {
            schema.put("additionalProperties", true);
        }
        return schema;
    }
}
