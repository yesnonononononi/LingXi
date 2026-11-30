package com.summit.dp.instruction.application.support;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 从用户级长期记忆里抽出「说话的口径」类短条目，供预测提示词带上用户偏好。
 *
 * <p><b>为什么不整篇塞</b>：用户记忆上限 3000 token，内容大半是开发规范、提交流程与工程约定，
 * 对「猜用户下一句」既无指导意义，又会把一句 40 字的建议淹掉。这里只收标题在讲
 * 称呼、语言、口吻、风格、偏好、习惯的那几节，其余一律不看。</p>
 *
 * <p>纯静态、无 IO：正文由调用方从用户级记忆文件读出来传进来，便于单独测试与变异。</p>
 */
public final class PreferenceBrief {

    /** 单条偏好上限：记忆里的条目可以写成一整段，太长就失去「短条目」的意义。 */
    private static final int ITEM_MAX_CHARS = 80;
    /** 标题命中即认为这一节在讲用户怎么说话、怎么被称呼。 */
    private static final Pattern PREFERENCE_HEADING = Pattern.compile("称呼|名字|语言|口吻|语气|风格|偏好|习惯");
    private static final Pattern BULLET_PREFIX = Pattern.compile("^(?:[-*+]|\\d+\\.)\\s+");

    private PreferenceBrief() {
    }

    /**
     * 抽取偏好短条目。
     *
     * @param userMemory 用户级长期记忆全文，允许 {@code null} 或空
     * @return 以 {@code "- "} 开头的多行条目；没有命中任何偏好节时返回空串
     */
    public static String extract(String userMemory) {
        if (userMemory == null || userMemory.isBlank()) {
            return "";
        }
        Set<String> items = new LinkedHashSet<>();
        boolean inPreference = false;
        for (String raw : userMemory.lines().toList()) {
            String line = raw.strip();
            if (line.startsWith("#")) {
                inPreference = PREFERENCE_HEADING.matcher(line).find();
                continue;
            }
            if (!inPreference || line.isEmpty()) {
                continue;
            }
            String item = clip(BULLET_PREFIX.matcher(line).replaceFirst(""));
            if (!item.isEmpty()) {
                items.add(item);
            }
        }
        StringBuilder brief = new StringBuilder();
        for (String item : items) {
            if (!brief.isEmpty()) {
                brief.append('\n');
            }
            brief.append("- ").append(item);
        }
        return brief.toString();
    }

    private static String clip(String item) {
        String trimmed = item.strip();
        return trimmed.length() <= ITEM_MAX_CHARS ? trimmed : trimmed.substring(0, ITEM_MAX_CHARS) + "……";
    }
}
