package com.summit.lx.session.domain.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.message.UserMessageEntity;

import java.util.Locale;

/**
 * 纯用户消息检索文本规整工具：负责从落库载荷中提取可搜索纯文本、规范大小写与截断上限，以及转义 LIKE 通配符。
 *
 * <p>落库时统一转小写并截断，查询期只需做一次关键字转小写与通配符转义，避免对整张表逐行调用 {@code LOWER()}
 * 或因单条超长粘贴（最高 20 万字符）拖垮扫描速率。</p>
 */
public final class UserMessageSearchText {

    /** 单条用户消息进入检索投影的最大字符数：覆盖绝大多数正常提问，同时封死超长日志把表撑胖。 */
    public static final int MAX_PLAIN_TEXT_LENGTH = 2048;

    /** 单次搜索关键词最大字符数：超过部分无检索意义，避免构造超长 LIKE 模式串。 */
    public static final int MAX_QUERY_LENGTH = 200;

    private UserMessageSearchText() {
    }

    /**
     * 从 {@code session_message.content}（序列化的 {@link UserMessageEntity} JSON）提取规整后的检索纯文本。
     *
     * <p>载荷为空、不可解析、或纯图片无文字时返回 {@code null}，调用方跳过不入表。</p>
     */
    public static String extractFromPayload(ObjectMapper objectMapper, String rawPayload) {
        if (rawPayload == null || rawPayload.isBlank()) {
            return null;
        }
        String text = parseUserText(objectMapper, rawPayload);
        return normalizeForIndex(text);
    }

    /** 规整纯文本：去首尾空白、转小写并按上限安全截断（不劈断代理对）。 */
    public static String normalizeForIndex(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String lowered = trimmed.toLowerCase(Locale.ROOT);
        if (lowered.length() <= MAX_PLAIN_TEXT_LENGTH) {
            return lowered;
        }
        int end = MAX_PLAIN_TEXT_LENGTH;
        if (Character.isHighSurrogate(lowered.charAt(end - 1))) {
            end--;
        }
        return lowered.substring(0, end);
    }

    /**
     * 规整用户输入查询串；为空白时返回 {@code null}。
     */
    public static String normalizeQuery(String rawQuery) {
        if (rawQuery == null) {
            return null;
        }
        String trimmed = rawQuery.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_QUERY_LENGTH) {
            trimmed = trimmed.substring(0, MAX_QUERY_LENGTH);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    /**
     * 将已规整的小写查询串转为带反斜杠转义的 {@code LIKE} 包含模式（配套 {@code ESCAPE '\'}）。
     */
    public static String toLikePattern(String normalizedQuery) {
        StringBuilder escaped = new StringBuilder(normalizedQuery.length() + 8);
        escaped.append('%');
        for (int i = 0; i < normalizedQuery.length(); i++) {
            char c = normalizedQuery.charAt(i);
            if (c == '\\' || c == '%' || c == '_') {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        escaped.append('%');
        return escaped.toString();
    }

    private static String parseUserText(ObjectMapper objectMapper, String rawPayload) {
        if (objectMapper == null) {
            return null;
        }
        try {
            UserMessageEntity entity = objectMapper.readValue(rawPayload, UserMessageEntity.class);
            return entity == null ? null : entity.text();
        } catch (Exception ignored) {
            return null;
        }
    }
}
