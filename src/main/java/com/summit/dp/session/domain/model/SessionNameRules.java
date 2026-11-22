package com.summit.dp.session.domain.model;

/**
 * 会话名生成规则：唯一实现，禁止在应用层再写一份。
 *
 * <p>有两个调用方：预建草稿会话时取默认名、首条消息受理时按提问内容改名。
 * 两处规则一旦分叉，会话列表里同一段提问会显示成两种名字。</p>
 */
public final class SessionNameRules {

    /** 会话名最多保留的 code point 数：emoji 按一个字算，不按 Java char 算。 */
    public static final int NAME_MAX_CODE_POINTS = 20;

    /** 提问为空（纯图片、或预建时还没有提问）时使用的默认名。 */
    public static final String DEFAULT_NAME = "新会话";

    private SessionNameRules() {
    }

    /**
     * 从提问内容得出会话名：空白归一后按 code point 截断。
     *
     * @param input 用户提问；null、空白或只有不可见字符时返回 {@link #DEFAULT_NAME}
     * @return 非空的会话名
     */
    public static String toName(String input) {
        if (input == null) {
            return DEFAULT_NAME;
        }
        String normalized = input.strip().replaceAll("\\s+", " ");
        if (normalized.isEmpty()) {
            return DEFAULT_NAME;
        }
        int totalCodePoints = normalized.codePointCount(0, normalized.length());
        int end = normalized.offsetByCodePoints(0, Math.min(totalCodePoints, NAME_MAX_CODE_POINTS));
        return normalized.substring(0, end);
    }
}
