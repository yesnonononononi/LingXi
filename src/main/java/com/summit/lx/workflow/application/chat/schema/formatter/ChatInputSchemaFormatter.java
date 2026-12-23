package com.summit.lx.workflow.application.chat.schema.formatter;

import com.summit.core.agent.Image;
import com.summit.lx.session.domain.model.ChatInputSchema;
import com.summit.lx.workflow.application.chat.ChatInputRules;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 输入 Schema 格式化编排器：按 Schema 类型分发到策略，把各段落与用户自由输入拼成最终模型文本，
 * 并累加图片序号。
 *
 * <p>构造时把策略折叠成不可变分发表：分发键是 Schema 的运行时类型，新增一种 Schema 就必须
 * 同时登记一条策略，缺策略当场失败（而不是悄悄产出一段空文本）。</p>
 *
 * <p><b>预算在这里扣</b>：输入上限来自 {@link ChatInputRules}，每段落拿到的剩余额度 = 总上限 −
 * 已拼正文 − 段落分隔符。带正文的段落（技能）必须靠它提前判越界，不能等拼完后被一句
 * 「输入内容不能超过 N 个字符」笼统拒掉。</p>
 */
@Component
public class ChatInputSchemaFormatter {

    /** 段落间空行分隔符（{@code "\n\n"}）的长度：预算扣除与实际拼接共用这一个口径。 */
    private static final int SEPARATOR_CHARS = 2;

    private final Map<Class<?>, InputSchemaFormatterStrategy<?>> strategies;

    /** 输入长度上限的唯一来源。 */
    private final ChatInputRules chatInputRules;

    public ChatInputSchemaFormatter(List<InputSchemaFormatterStrategy<?>> strategies, ChatInputRules chatInputRules) {
        Map<Class<?>, InputSchemaFormatterStrategy<?>> byType = new HashMap<>();
        for (InputSchemaFormatterStrategy<?> strategy : strategies) {
            if (byType.put(strategy.schemaType(), strategy) != null) {
                throw new IllegalStateException("输入 Schema 格式化策略重复登记: " + strategy.schemaType().getName());
            }
        }
        this.strategies = Map.copyOf(byType);
        this.chatInputRules = chatInputRules;
    }

    /**
     * 格式化本轮全部 Schema。
     *
     * @param sessionId          会话标识
     * @param baseModelText      用户自由输入经文档解析后的模型正文（可为空）
     * @param existingImageCount 现有图片张数（普通附件图与地址图），决定首个段落的第一张图片序号
     * @param schemas            本轮携带的 Schema；空列表表示纯文本消息
     * @return 最终模型文本、追加图片与归档态 Schema
     */
    public FormattedResult format(long sessionId, String baseModelText, int existingImageCount,
                                 List<ChatInputSchema> schemas) {
        String baseText = baseModelText == null ? "" : baseModelText;
        if (schemas == null || schemas.isEmpty()) {
            return new FormattedResult(baseText, List.of(), List.of());
        }
        int maxChars = chatInputRules.maxChars();
        int usedChars = baseText.codePointCount(0, baseText.length());
        List<String> segments = new ArrayList<>(schemas.size() + 1);
        if (!baseText.isBlank()) {
            segments.add(baseText);
        }
        List<Image> extraImages = new ArrayList<>();
        List<ChatInputSchema> persistedSchemas = new ArrayList<>(schemas.size());
        int nextImageIndex = existingImageCount + 1;
        for (ChatInputSchema schema : schemas) {
            int separator = segments.isEmpty() ? 0 : SEPARATOR_CHARS;
            InputSchemaFormatterStrategy.FormattedSchemaSegment segment = formatOne(schema,
                    new InputSchemaFormatterStrategy.FormatContext(sessionId, nextImageIndex,
                            Math.max(0, maxChars - usedChars - separator)));
            if (!segment.modelText().isBlank()) {
                usedChars += separator + segment.modelText().codePointCount(0, segment.modelText().length());
                segments.add(segment.modelText());
            }
            extraImages.addAll(segment.modelImages());
            persistedSchemas.add(segment.persistedSchema());
            nextImageIndex += segment.modelImages().size();
        }
        return new FormattedResult(String.join("\n\n", segments), extraImages, persistedSchemas);
    }

    @SuppressWarnings("unchecked")
    private InputSchemaFormatterStrategy.FormattedSchemaSegment formatOne(ChatInputSchema schema,
                                                                         InputSchemaFormatterStrategy.FormatContext ctx) {
        InputSchemaFormatterStrategy<ChatInputSchema> strategy =
                (InputSchemaFormatterStrategy<ChatInputSchema>) strategies.get(schema.getClass());
        if (strategy == null) {
            throw new IllegalStateException("输入 Schema 缺少格式化策略: " + schema.getClass().getName());
        }
        return strategy.format(schema, ctx);
    }

    /**
     * 本轮格式化汇总结果。
     *
     * @param finalModelText   喂给模型的最终用户消息正文
     * @param extraImages      各段落追加的有序图片（接在普通附件图之后）
     * @param persistedSchemas 归档态 Schema，随消息落库并下发前端渲染
     */
    public record FormattedResult(String finalModelText, List<Image> extraImages,
                                  List<ChatInputSchema> persistedSchemas) {

        public FormattedResult {
            finalModelText = finalModelText == null ? "" : finalModelText;
            extraImages = extraImages == null ? List.of() : List.copyOf(extraImages);
            persistedSchemas = persistedSchemas == null ? List.of() : List.copyOf(persistedSchemas);
        }
    }
}
