package com.summit.lx.session.domain.model;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 会话名生成规则：唯一实现，禁止在应用层再写一份。
 *
 * <p>调用方：预建草稿会话时取默认名、首条消息受理时按提问内容改名、
 * 模型命名结果回填时清洗输出、用户显式改名时截断。几处规则一旦分叉，
 * 会话列表里同一段提问会显示成两种名字。</p>
 */
public final class SessionNameRules {

    /**
     * 会话名最多保留的 code point 数：emoji 按一个字算，不按 Java char 算。
     *
     * <p>会话名的唯一上限：侧栏名、子会话名、用户改名都从这里取，别在别处另起一个数。</p>
     */
    public static final int NAME_MAX_CODE_POINTS = 50;

    /** 里外都没有内容（预建时还没有提问）时使用的默认名。 */
    public static final String DEFAULT_NAME = "新会话";

    /** 纯图片提问的会话名标签：没有正文可截断，就按「是张图」起名。 */
    public static final String IMAGE_LABEL = "[图片]";

    /** 侧栏聊天会话名的类型标签，由后端拼接，前端不造。 */
    public static final String SIDE_LABEL = "旁路";

    /** 同一个来源下可能同时挂着多条侧栏，标签后跟创建时刻（秒粒度）以便区分。 */
    public static final DateTimeFormatter SIDE_STAMP = DateTimeFormatter.ofPattern("HH:mm:ss");

    private SessionNameRules() {
    }

    /**
     * 从提问内容得出会话名：正文优先，其次图片张数，其次文件附件名，都没有则用默认名。
     *
     * @param input      用户提问；可为 null / 空白
     * @param imageCount 这条提问带的图片张数
     * @return 非空的会话名
     */
    public static String toName(String input, int imageCount) {
        return toName(input, imageCount, List.of());
    }

    /**
     * 从提问内容得出会话名（含纯文件附件兜底）：正文优先，其次图片张数，其次首份文件名，都没有则用默认名。
     *
     * @param input           用户提问；可为 null / 空白
     * @param imageCount      这条提问带的图片张数
     * @param attachmentNames 随消息携带的文件附件名称列表
     * @return 非空的会话名
     */
    public static String toName(String input, int imageCount, List<String> attachmentNames) {
        String normalized = normalize(input);
        if (!normalized.isEmpty()) {
            return truncate(normalized);
        }
        if (imageCount > 0) {
            return imageCount == 1 ? IMAGE_LABEL : IMAGE_LABEL + " x" + imageCount;
        }
        if (attachmentNames != null && !attachmentNames.isEmpty()) {
            String first = normalize(attachmentNames.getFirst());
            if (!first.isEmpty()) {
                if (attachmentNames.size() == 1) {
                    return truncate(first);
                }
                String suffix = " 等" + attachmentNames.size() + "个文件";
                int suffixLen = suffix.codePointCount(0, suffix.length());
                int budget = Math.max(1, NAME_MAX_CODE_POINTS - suffixLen);
                return truncateTo(first, budget) + suffix;
            }
            return attachmentNames.size() == 1 ? "[文件]" : "[文件] x" + attachmentNames.size();
        }
        return DEFAULT_NAME;
    }

    /** 没有图片可数的场景（预建草稿、纯文本重命名）。 */
    public static String toName(String input) {
        return toName(input, 0);
    }

    /**
     * 从模型输出得出会话名：只取第一行，剥掉包裹符号与「标题：」这类前缀，再按同一上限截断。
     *
     * <p>模型输出不可控（引号、井号、书名号、解释段都可能出现），清洗后为空就返回 {@code null}，
     * 由调用方降级保留受理时写下的截断名 —— 命名失败不是错误，不能让会话变成空名。</p>
     *
     * @param output 模型返回的正文；可为 null
     * @return 可用的会话名；没有可用内容时为 {@code null}
     */
    public static String fromModelOutput(String output) {
        if (output == null || output.isBlank()) {
            return null;
        }
        String firstLine = output.strip().lines().findFirst().orElse("");
        String withoutLabel = firstLine.replaceFirst("^(会话名|标题|名称|title|Title)\\s*[:：]\\s*", "");
        String cleaned = normalize(stripDecoration(withoutLabel));
        return cleaned.isEmpty() ? null : truncate(cleaned);
    }

    /** 去掉模型爱加的包裹符号（引号、井号、星号、反引号、书名号）。 */
    private static String stripDecoration(String line) {
        return line.replaceAll("^[\\s#*`\"'“”‘’《]+|[\\s#*`\"'“”‘’》]+$", "");
    }

    /**
     * 侧栏聊天会话名：来源会话名 + 「 · 旁路(HH:mm:ss)」，总长按 code point 截断到 {@code maxLength} 以内。
     *
     * <p><b>为什么带时刻</b>：同一个来源下允许并存多条侧栏，纯固定后缀会让切换器里一排名字完全一样，
     * 选不出是哪条。按秒取创建时刻即可区分；连续两秒内建出的两条会同名，这点已接受。</p>
     *
     * <p><b>为什么在后缀之前先截名</b>：直接「先拼后截」会把后缀切掉一半，出现「主会话 · 旁路(12:3」。
     * 后缀是给人看的类型标识与区分信息，必须完整保留。</p>
     *
     * @param sourceName 来源会话名；空白时用默认名
     * @param maxLength  会话名总长上限（code point），须大于后缀长度
     * @param createdAt  侧栏会话的创建时刻，只取时分秒
     */
    public static String toSideName(String sourceName, int maxLength, LocalTime createdAt) {
        String suffix = sideSuffix(createdAt);
        String base = normalize(sourceName);
        if (base.isEmpty()) {
            base = DEFAULT_NAME;
        }
        int budget = Math.max(1, maxLength - suffix.codePointCount(0, suffix.length()));
        return truncateTo(base, budget) + suffix;
    }

    /** 侧栏名后缀：类型标签 + 创建时刻，例如 {@code " · 旁路(12:34:56)"}。 */
    private static String sideSuffix(LocalTime createdAt) {
        return " · " + SIDE_LABEL + "(" + SIDE_STAMP.format(createdAt) + ")";
    }

    /**
     * 这条提问够不够格给会话起名。
     *
     * <p>与 {@link #toName(String, int)} 必须同口径：拆成两处判断，迟早出现
     * 「改了名但其实没内容」或者「有内容却仍叫新会话」。</p>
     */
    public static boolean canName(String input, int imageCount) {
        return canName(input, imageCount, 0);
    }

    /**
     * 这条提问够不够格给会话起名（含纯文件附件）。
     */
    public static boolean canName(String input, int imageCount, int attachmentCount) {
        return !normalize(input).isEmpty() || imageCount > 0 || attachmentCount > 0;
    }

    /** 空白归一：null、不可见字符都折成空串。 */
    private static String normalize(String input) {
        if (input == null) {
            return "";
        }
        return input.strip().replaceAll("\\s+", " ");
    }

    /**
     * 从一组候选中取首个非空文本作为会话名；全为空时再取兜底名，最后统一空白归一并按码点截断。
     *
     * <p>委派子会话（Agent 名 → 任务）与工作流节点子会话（节点标题 → Agent 名）共用本规则，
     * 不在各业务分支重复实现空白归一与码点截断。</p>
     *
     * @param fallback   候选全部为空白时的默认文本；本身也为空时回落 {@link #DEFAULT_NAME}
     * @param candidates 按优先级排列的候选名称，可含 {@code null} 或空白串
     * @return 归一并截断后的非空会话名
     */
    public static String firstNonBlankName(String fallback, String... candidates) {
        if (candidates != null) {
            for (String candidate : candidates) {
                String normalized = normalize(candidate);
                if (!normalized.isEmpty()) {
                    return truncate(normalized);
                }
            }
        }
        String normalizedFallback = normalize(fallback);
        return normalizedFallback.isEmpty() ? DEFAULT_NAME : truncate(normalizedFallback);
    }

    /**
     * 子会话展示名：{@code 基础名 (n)}，总长按码点截断到会话名上限以内。
     *
     * <p><b>为什么序号进名字而不是前端拼</b>：侧栏二级分支、成员卡片、概览抽屉、详情抽屉、
     * 任务栏胶囊五处都读 {@code session.name}；把「第几路」写进名字，五处自动生效，
     * 模型在会话树与窥探里也能看出这是第几路。</p>
     *
     * <p><b>后缀不可被截掉</b>：先截基础名再拼序号，否则长任务名会把「(2)」切掉一半，
     * 两路并行时名字又变成一模一样。</p>
     *
     * @param base 基础名（通常取 {@link #firstNonBlankName} 的结果）；空白时用 {@link #DEFAULT_NAME}
     * @param seq  同根同目标内的子会话序号
     * @return 带序号后缀的子会话名
     */
    public static String toSubSessionName(String base, int seq) {
        String suffix = " (" + seq + ")";
        String normalized = normalize(base);
        if (normalized.isEmpty()) {
            normalized = DEFAULT_NAME;
        }
        int budget = Math.max(1, NAME_MAX_CODE_POINTS - suffix.codePointCount(0, suffix.length()));
        return truncateTo(normalized, budget) + suffix;
    }

    /**
     * 把用户改的名字截到会话名上限，按 code point 截断，不切断代理对。
     *
     * @param name 用户输入的名字
     * @return 不超过 {@link #NAME_MAX_CODE_POINTS} 的名字
     */
    public static String fitName(String name) {
        return truncate(name);
    }

    /** 按 code point 截断，不切断代理对。 */
    private static String truncate(String normalized) {
        return truncateTo(normalized, NAME_MAX_CODE_POINTS);
    }

    /** 按 code point 截断到指定上限，不切断代理对。 */
    private static String truncateTo(String normalized, int maxCodePoints) {
        int totalCodePoints = normalized.codePointCount(0, normalized.length());
        int end = normalized.offsetByCodePoints(0, Math.min(totalCodePoints, maxCodePoints));
        return normalized.substring(0, end);
    }
}
