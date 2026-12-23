package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.exc.StreamReadException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工具参数解析的唯一入口。
 *
 * <p>为什么不能用 {@code JsonConfig} 的全局 ObjectMapper：那是快照与多态反序列化用的，
 * 必须「未知即失败」。工具参数是模型生成的，一个多余的键（模型把 intention 写成 intent）
 * 就会被放大成整次工具调用失败，且回执里只有一段 Java 堆栈。这里刻意另起一个宽容 mapper：
 * 未知键忽略、别名照常绑定，失败只回一句能自愈的中文提示。</p>
 */
public final class ToolArgumentReader {

    private static final ObjectMapper WIRE = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    /** 参数键名只用于错误提示，首次解析时算一次即可。 */
    private static final Map<Class<?>, List<String>> DECLARED_KEYS = new ConcurrentHashMap<>();

    private ToolArgumentReader() {
    }

    /**
     * 解析工具参数。
     *
     * @param args 模型下发的原始 JSON
     * @throws ToolArgumentException 参数为空、不是合法 JSON、或字段类型不符
     */
    public static <T> T read(String args, Class<T> type) {
        if (args == null || args.isBlank()) {
            throw new ToolArgumentException("Tool arguments cannot be empty; available parameters: " + String.join(" / ", declaredKeys(type)));
        }
        try {
            return WIRE.readValue(args, type);
        } catch (JsonProcessingException e) {
            // 语法错与类型错分开说：模型看到「不是合法 JSON」会去修转义，看到「不符合 schema」会去改字段。
            String problem = e instanceof StreamReadException
                    ? "are not valid JSON: " + e.getOriginalMessage()
                    : "do not match the schema: " + e.getOriginalMessage();
            throw new ToolArgumentException("Tool arguments " + problem + "; available parameters: " + String.join(" / ", declaredKeys(type)));
        }
    }

    private static List<String> declaredKeys(Class<?> type) {
        return DECLARED_KEYS.computeIfAbsent(type, key -> {
            List<String> names = new ArrayList<>();
            WIRE.getDeserializationConfig().introspect(WIRE.constructType(key))
                    .findProperties().forEach(property -> names.add(property.getName()));
            return List.copyOf(names);
        });
    }
}
