package com.summit.lx.toolcall.application.convert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.toolcall.domain.model.ToolCallKeys;
import com.summit.lx.tools.application.port.ToolCatalog;

import java.util.Map;
import java.util.Set;

/**
 * 工具调用原始参数展示策略（单一真源）。
 *
 * <p>仅对白名单内置工具与显式标记为外部 ACP 来源的工具放行参数展示，
 * 避免前端再各自维护硬编码工具名清单。</p>
 */
public final class ToolArgumentVisibility {

    private static final Set<String> ALLOWED_BUILTIN_TOOLS = Set.of(
            ToolCatalog.EXECUTE_COMMAND,
            ToolCatalog.EDIT_FILE,
            ToolCatalog.WRITE_FILE
    );

    private ToolArgumentVisibility() {
    }

    /**
     * 基于运行时事件元数据判定是否允许向前端展示原始参数。
     *
     * @param toolName      工具名
     * @param eventMetaData 框架工具事件元数据
     * @return 是否放行参数展示
     */
    public static boolean shouldShowFromEventMeta(String toolName, Map<String, Object> eventMetaData) {
        return isAllowedBuiltin(toolName) || isExternalAcpEventMeta(eventMetaData);
    }

    /**
     * 基于落库的 {@code tool_call.meta_data} JSON 判定是否允许向前端展示原始参数。
     *
     * @param toolName     工具名
     * @param metaDataJson 持久化元数据 JSON 文本
     * @param objectMapper JSON 解析器
     * @return 是否放行参数展示
     */
    public static boolean shouldShowFromStoredMeta(String toolName, String metaDataJson, ObjectMapper objectMapper) {
        return isAllowedBuiltin(toolName) || isExternalAcpStoredMeta(metaDataJson, objectMapper);
    }

    /**
     * 判断工具名是否命中内置放行白名单。
     *
     * @param toolName 工具名
     * @return 命中返回 {@code true}
     */
    public static boolean isAllowedBuiltin(String toolName) {
        return toolName != null && ALLOWED_BUILTIN_TOOLS.contains(toolName.trim());
    }

    /**
     * 判断运行时事件元数据是否显式标识为外部 ACP 工具调用。
     *
     * @param eventMetaData 框架工具事件元数据
     * @return 命中返回 {@code true}
     */
    public static boolean isExternalAcpEventMeta(Map<String, Object> eventMetaData) {
        if (eventMetaData == null || eventMetaData.isEmpty()) {
            return false;
        }
        Object raw = eventMetaData.get(ToolCallKeys.EXTERNAL_SOURCE);
        if (!(raw instanceof Map<?, ?> section)) {
            return false;
        }
        return ToolCallKeys.SOURCE_ACP.equals(section.get(ToolCallKeys.SOURCE));
    }

    /**
     * 判断持久化 {@code meta_data} JSON 是否显式标识为外部 ACP 工具调用。
     *
     * @param metaDataJson 持久化元数据 JSON 文本
     * @param objectMapper JSON 解析器
     * @return 命中返回 {@code true}；解析失败或缺失返回 {@code false}
     */
    public static boolean isExternalAcpStoredMeta(String metaDataJson, ObjectMapper objectMapper) {
        if (metaDataJson == null || metaDataJson.isBlank() || objectMapper == null) {
            return false;
        }
        try {
            JsonNode source = objectMapper.readTree(metaDataJson)
                    .path(ToolCallKeys.META)
                    .path(ToolCallKeys.EXTERNAL_SOURCE)
                    .path(ToolCallKeys.SOURCE);
            return source.isTextual() && ToolCallKeys.SOURCE_ACP.equals(source.asText());
        } catch (Exception ignored) {
            return false;
        }
    }
}
