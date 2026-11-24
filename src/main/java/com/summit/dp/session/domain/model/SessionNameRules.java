package com.summit.dp.session.domain.model;

/**
 * 会话名生成规则：唯一实现，禁止在应用层再写一份。
 *
 * <p>两个调用方：预建草稿会话时取默认名、首条消息受理时按提问内容改名。
 * 两处规则一旦分叉，会话列表里同一段提问会显示成两种名字。</p>
 */
public final class SessionNameRules {

    /** 会话名最多保留的 code point 数：emoji 按一个字算，不按 Java char 算。 */
    public static final int NAME_MAX_CODE_POINTS = 20;

    /** 里外都没有内容（预建时还没有提问）时使用的默认名。 */
    public static final String DEFAULT_NAME = "新会话";

    /** 纯图片提问的会话名标签：没有正文可截断，就按「是张图」起名。 */
    public static final String IMAGE_LABEL = "[图片]";

    private SessionNameRules() {
    }

    /**
     * 从提问内容得出会话名：正文优先，其次图片张数，都没有则用默认名。
     *
     * @param input      用户提问；可为 null / 空白
     * @param imageCount 这条提问带的图片张数
     * @return 非空的会话名
     */
    public static String toName(String input, int imageCount) {
        String normalized = normalize(input);
        if (!normalized.isEmpty()) {
            return truncate(normalized);
        }
        if (imageCount > 0) {
            return imageCount == 1 ? IMAGE_LABEL : IMAGE_LABEL + " x" + imageCount;
        }
        return DEFAULT_NAME;
    }

    /** 没有图片可数的场景（预建草稿、纯文本重命名）。 */
    public static String toName(String input) {
        return toName(input, 0);
    }

    /**
     * 这条提问够不够格给会话起名。
     *
     * <p>与 {@link #toName(String, int)} 必须同口径：拆成两处判断，迟早出现
     * 「改了名但其实没内容」或者「有内容却仍叫新会话」。</p>
     */
    public static boolean canName(String input, int imageCount) {
        return !normalize(input).isEmpty() || imageCount > 0;
    }

    /** 空白归一：null、不可见字符都折成空串。 */
    private static String normalize(String input) {
        if (input == null) {
            return "";
        }
        return input.strip().replaceAll("\\s+", " ");
    }

    /** 按 code point 截断，不切断代理对。 */
    private static String truncate(String normalized) {
        int totalCodePoints = normalized.codePointCount(0, normalized.length());
        int end = normalized.offsetByCodePoints(0, Math.min(totalCodePoints, NAME_MAX_CODE_POINTS));
        return normalized.substring(0, end);
    }
}
