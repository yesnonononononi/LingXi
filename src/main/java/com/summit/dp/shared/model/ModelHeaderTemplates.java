package com.summit.dp.shared.model;

import com.summit.core.conf.ModelHeaders;
import com.summit.dp.shared.exception.ClientException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 宿主侧自定义请求头的统一规则：校验、脱敏、提供商/模型继承合并、静态/动态拆分与占位符渲染。
 *
 * <p>框架层不解析模板：不含 {@code {{...}}} 的静态头进 {@code ModelConfig.headers} 随版本冻结；
 * 含 {@code {{...}}} 的动态头留在宿主按单次运行上下文渲染进 {@code AgentRequest.requestHeaders}。</p>
 */
public final class ModelHeaderTemplates {

    /** 敏感请求头回显占位符；客户端原样回传表示保留库中原值不变。 */
    public static final String MASKED_VALUE = "__MODEL_HEADER_UNCHANGED__";

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*}}");
    private static final Set<String> ALLOWED_VARIABLES = Set.of("sessionId", "rootSessionId", "executionId");
    private static final String[] SENSITIVE_KEYWORDS = {"authorization", "token", "key", "secret", "cookie", "signature"};

    private ModelHeaderTemplates() {
    }

    /** 单次调用的动态变量上下文；字段为 {@code null} 或空串表示当前场景无此上下文。 */
    public record HeaderContext(String sessionId, String rootSessionId, String executionId) {
        public static final HeaderContext EMPTY = new HeaderContext(null, null, null);

        public static HeaderContext of(Long sessionId, Long rootSessionId, String executionId) {
            return new HeaderContext(
                    sessionId == null ? null : String.valueOf(sessionId),
                    rootSessionId == null ? null : String.valueOf(rootSessionId),
                    executionId);
        }

        public static HeaderContext of(String sessionId, String rootSessionId, String executionId) {
            return new HeaderContext(sessionId, rootSessionId, executionId);
        }

        String resolve(String variable) {
            return switch (variable) {
                case "sessionId" -> nonBlank(sessionId);
                case "rootSessionId" -> nonBlank(rootSessionId);
                case "executionId" -> nonBlank(executionId);
                default -> null;
            };
        }

        private static String nonBlank(String value) {
            return value == null || value.isBlank() ? null : value.trim();
        }
    }

    /** 拆分结果：静态头进 ModelConfig 冻结，动态模板按轮渲染进 AgentRequest。 */
    public record Split(Map<String, String> staticHeaders, Map<String, String> dynamicTemplates) {
        public static final Split EMPTY = new Split(Map.of(), Map.of());
    }

    /**
     * 校验并规范化配置写入的请求头。
     *
     * @param raw            待保存的请求头
     * @param allowEmptyDrop 是否允许空串值（模型侧用于显式屏蔽提供商继承的同名头）
     */
    public static Map<String, String> normalizeForStorage(Map<String, String> raw, boolean allowEmptyDrop) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Entry> canonical = new LinkedHashMap<>();
        for (Map.Entry<String, String> item : raw.entrySet()) {
            String rawName = item.getKey();
            String value = item.getValue();
            try {
                ModelHeaders.validate(rawName, value);
            } catch (IllegalArgumentException error) {
                throw new ClientException("自定义请求头不合法: " + error.getMessage());
            }
            String name = rawName.trim();
            if (!allowEmptyDrop && value.isBlank()) {
                throw new ClientException("自定义请求头值不能为空: " + name);
            }
            validatePlaceholders(name, value);
            canonical.put(name.toLowerCase(Locale.ROOT), new Entry(name, value));
        }
        return toImmutableMap(canonical);
    }

    /** 更新时保留回传了 {@link #MASKED_VALUE} 的已有敏感头原值。 */
    public static Map<String, String> resolveUpdate(Map<String, String> existing,
                                                    Map<String, String> incoming,
                                                    boolean allowEmptyDrop) {
        if (incoming == null) {
            return existing == null ? Map.of() : existing;
        }
        if (incoming.isEmpty()) {
            return Map.of();
        }
        Map<String, String> existingByLower = new LinkedHashMap<>();
        if (existing != null) {
            for (Map.Entry<String, String> entry : existing.entrySet()) {
                if (entry.getKey() != null) {
                    existingByLower.put(entry.getKey().trim().toLowerCase(Locale.ROOT), entry.getValue());
                }
            }
        }
        Map<String, String> resolved = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : incoming.entrySet()) {
            String name = entry.getKey();
            String value = entry.getValue();
            if (MASKED_VALUE.equals(value) && name != null) {
                String previous = existingByLower.get(name.trim().toLowerCase(Locale.ROOT));
                if (previous != null) {
                    value = previous;
                }
            }
            resolved.put(name, value);
        }
        return normalizeForStorage(resolved, allowEmptyDrop);
    }

    /** 面向接口展示脱敏：敏感头值替换为 {@link #MASKED_VALUE}，非敏感头（含模板）明文回显。 */
    public static Map<String, String> maskForView(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return Map.of();
        }
        Map<String, String> masked = new LinkedHashMap<>(headers.size());
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String name = entry.getKey();
            String value = entry.getValue();
            if (value != null && !value.isEmpty() && isSensitiveHeader(name)) {
                masked.put(name, MASKED_VALUE);
            } else {
                masked.put(name, value);
            }
        }
        return Collections.unmodifiableMap(masked);
    }

    /** 提供商默认头 + 模型覆盖头按 Key 大小写不敏感合并；模型侧空串显式屏蔽提供商继承的同名头。 */
    public static Map<String, String> mergeHierarchy(Map<String, String> providerHeaders,
                                                     Map<String, String> modelHeaders) {
        boolean providerEmpty = providerHeaders == null || providerHeaders.isEmpty();
        boolean modelEmpty = modelHeaders == null || modelHeaders.isEmpty();
        if (providerEmpty && modelEmpty) {
            return Map.of();
        }
        Map<String, Entry> canonical = new LinkedHashMap<>();
        if (!providerEmpty) {
            for (Map.Entry<String, String> entry : providerHeaders.entrySet()) {
                String name = entry.getKey().trim();
                String value = entry.getValue();
                if (value != null && !value.isEmpty()) {
                    canonical.put(name.toLowerCase(Locale.ROOT), new Entry(name, value));
                }
            }
        }
        if (!modelEmpty) {
            for (Map.Entry<String, String> entry : modelHeaders.entrySet()) {
                String name = entry.getKey().trim();
                String key = name.toLowerCase(Locale.ROOT);
                String value = entry.getValue();
                if (value == null || value.isEmpty()) {
                    canonical.remove(key);
                } else {
                    canonical.put(key, new Entry(name, value));
                }
            }
        }
        return toImmutableMap(canonical);
    }

    /** 将合并后的有效头拆分为“可冻结静态头”和“按轮渲染动态模板”。 */
    public static Split split(Map<String, String> effectiveHeaders) {
        if (effectiveHeaders == null || effectiveHeaders.isEmpty()) {
            return Split.EMPTY;
        }
        Map<String, String> staticHeaders = new LinkedHashMap<>();
        Map<String, String> dynamicTemplates = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : effectiveHeaders.entrySet()) {
            if (hasPlaceholder(entry.getValue())) {
                dynamicTemplates.put(entry.getKey(), entry.getValue());
            } else {
                staticHeaders.put(entry.getKey(), entry.getValue());
            }
        }
        return new Split(
                staticHeaders.isEmpty() ? Map.of() : Collections.unmodifiableMap(staticHeaders),
                dynamicTemplates.isEmpty() ? Map.of() : Collections.unmodifiableMap(dynamicTemplates));
    }

    /** 按单次运行上下文渲染动态模板；任何占位符缺失时整条请求头省略，绝不发出字面量占位符。 */
    public static Map<String, String> render(Map<String, String> dynamicTemplates, HeaderContext context) {
        if (dynamicTemplates == null || dynamicTemplates.isEmpty()) {
            return Map.of();
        }
        HeaderContext effective = context == null ? HeaderContext.EMPTY : context;
        Map<String, String> rendered = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : dynamicTemplates.entrySet()) {
            String value = renderValue(entry.getValue(), effective);
            if (value != null && !value.isBlank()) {
                rendered.put(entry.getKey(), value);
            }
        }
        return rendered.isEmpty() ? Map.of() : ModelHeaders.normalize(rendered);
    }

    public static boolean hasPlaceholder(String value) {
        return value != null && PLACEHOLDER.matcher(value).find();
    }

    private static String renderValue(String template, HeaderContext context) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String replacement = context.resolve(matcher.group(1));
            if (replacement == null) {
                return null;
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static void validatePlaceholders(String headerName, String value) {
        Matcher matcher = PLACEHOLDER.matcher(value);
        while (matcher.find()) {
            String varName = matcher.group(1);
            if (!ALLOWED_VARIABLES.contains(varName)) {
                throw new ClientException("自定义请求头 " + headerName + " 使用了不支持的变量占位符: {{" + varName
                        + "}}，仅支持 {{sessionId}}、{{rootSessionId}}、{{executionId}}");
            }
        }
    }

    private static boolean isSensitiveHeader(String name) {
        if (name == null) return false;
        String lower = name.trim().toLowerCase(Locale.ROOT);
        for (String keyword : SENSITIVE_KEYWORDS) {
            if (lower.contains(keyword)) return true;
        }
        return false;
    }

    private static Map<String, String> toImmutableMap(Map<String, Entry> canonical) {
        if (canonical.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>(canonical.size());
        for (Entry entry : canonical.values()) {
            result.put(entry.name(), entry.value());
        }
        return Collections.unmodifiableMap(result);
    }

    private record Entry(String name, String value) {
    }
}
