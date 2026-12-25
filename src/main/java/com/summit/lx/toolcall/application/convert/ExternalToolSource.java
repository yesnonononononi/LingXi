package com.summit.lx.toolcall.application.convert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.toolcall.domain.model.ToolCallKeys;

import java.util.Map;

/**
 * 外部 ACP 工具来源判定（单一真源）。
 *
 * <p>用于区分工具调用是本机内置工具还是外部 ACP 代理产生的工具调用，
 * 避免同名工具（如 {@code read_file} / {@code write_file}）在展示层被误识别为内置工具。</p>
 */
public final class ExternalToolSource {

    private ExternalToolSource() {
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
