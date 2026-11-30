package com.summit.dp.instruction.domain.model;

/**
 * 预测文本与用户真实下一句的比对口径（纯函数，度量与单测的唯一入口）。
 *
 * <p>为什么需要两个指标而不是一个：接受率只统计「点过 Tab 的」，用户不点 Tab 但自己敲出
 * 同一句话时预测其实也是对的。前缀命中率与相似度就是把这类「隐性命中」捞出来，
 * 否则调上下文时只能看到偏低且失真的接受率。</p>
 *
 * <p><b>先归一化再比对</b>：用户手打的下文里标点、空格、大小写都是噪音，
 * 不归一化会让「给脚本加个提醒」与「给脚本加个提醒。」算成两句不同的话。</p>
 */
public final class InstructionSimilarity {

    /** 前缀比对长度：中文四个字已足够区分「改测试」「改文案」「改配置」。 */
    public static final int PREFIX_CHARS = 4;

    /** 编辑距离的比对上限：预测与下文都可能很长，超过这个长度按前 N 个字符算，避免 O(n·m) 爆掉。 */
    private static final int MAX_COMPARE_CHARS = 200;

    private InstructionSimilarity() {
    }

    /**
     * 一次比对的结论。
     *
     * @param prefixHit  归一化后前 {@link #PREFIX_CHARS} 个字符相同
     * @param similarity 1 - 编辑距离 / 较长串长度，取值 [0,1]
     */
    public record Score(boolean prefixHit, double similarity) {
    }

    /** 任一侧为空即「无从比对」：返回不命中、相似度 0，调用方据空下文另行过滤。 */
    public static Score score(String prediction, String actual) {
        String left = cap(normalize(prediction));
        String right = cap(normalize(actual));
        if (left.isEmpty() || right.isEmpty()) {
            return new Score(false, 0d);
        }
        int distance = levenshtein(left, right);
        double similarity = 1d - (double) distance / Math.max(left.length(), right.length());
        return new Score(prefixHit(left, right), similarity);
    }

    /** 去空白与标点并转小写；中文标点也在此列，靠 Unicode 类别判断，不维护字符清单。 */
    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder normalized = new StringBuilder(text.length());
        for (char current : text.toCharArray()) {
            if (Character.isWhitespace(current) || isPunctuation(current)) {
                continue;
            }
            normalized.append(Character.toLowerCase(current));
        }
        return normalized.toString();
    }

    private static boolean isPunctuation(char current) {
        return switch (Character.getType(current)) {
            case Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
                 Character.START_PUNCTUATION, Character.END_PUNCTUATION,
                 Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                 Character.OTHER_PUNCTUATION -> true;
            default -> false;
        };
    }

    private static String cap(String text) {
        return text.length() <= MAX_COMPARE_CHARS ? text : text.substring(0, MAX_COMPARE_CHARS);
    }

    private static boolean prefixHit(String left, String right) {
        int length = Math.min(PREFIX_CHARS, Math.min(left.length(), right.length()));
        return length > 0 && left.regionMatches(0, right, 0, length);
    }

    /** 标准 Levenshtein，滚动一维数组：只保留上一行，空间 O(min)。 */
    private static int levenshtein(String left, String right) {
        int[] previous = new int[right.length() + 1];
        int[] current = new int[right.length() + 1];
        for (int column = 0; column <= right.length(); column++) {
            previous[column] = column;
        }
        for (int row = 1; row <= left.length(); row++) {
            current[0] = row;
            for (int column = 1; column <= right.length(); column++) {
                int substitution = previous[column - 1]
                        + (left.charAt(row - 1) == right.charAt(column - 1) ? 0 : 1);
                current[column] = Math.min(substitution, Math.min(previous[column] + 1, current[column - 1] + 1));
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[right.length()];
    }
}
