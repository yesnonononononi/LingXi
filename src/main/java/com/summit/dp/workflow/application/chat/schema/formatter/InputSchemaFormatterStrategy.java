package com.summit.dp.workflow.application.chat.schema.formatter;

import com.summit.core.agent.Image;
import com.summit.dp.session.domain.model.ChatInputSchema;

import java.util.List;

/**
 * 单类输入 Schema 的格式化策略：把一个 Schema 段落翻译成「喂给模型的文本 + 有序图片 +
 * 归档态 Schema」。
 *
 * <p>策略只产出一个段落，拼接、图片序号累加与落库态汇总由
 * {@link ChatInputSchemaFormatter} 统一负责。</p>
 *
 * @param <T> 本策略处理的 Schema 类型
 */
public interface InputSchemaFormatterStrategy<T extends ChatInputSchema> {

    /** 本策略处理的 Schema 类型（分发键）。 */
    Class<T> schemaType();

    /**
     * 格式化一个 Schema 段落。
     *
     * @param schema 待格式化的 Schema
     * @param ctx    本次格式化所处的位置上下文
     * @return 段落产物；评论图片只归档为会话附件引用，不回填成普通消息附件
     */
    FormattedSchemaSegment format(T schema, FormatContext ctx);

    /**
     * 格式化位置上下文。
     *
     * @param sessionId       会话标识（图片目录按它组织）
     * @param imageStartIndex 本段落第一张图片在本轮图片序列里的序号（1 起）
     * @param remainingChars  本段落模型文本还可用的字符额度（code point）：由编排器按总上限
     *                        扣掉已拼正文与段落分隔符算出，带正文的段落（技能）据此判越界
     */
    record FormatContext(long sessionId, int imageStartIndex, int remainingChars) {
    }

    /**
     * 单个 Schema 段落的格式化产物。
     *
     * @param modelText       段落模型文本
     * @param modelImages     段落图片，顺序与文本里的「第 N 张图片」严格一致
     * @param persistedSchema 归档态 Schema（草稿引用已换成会话附件引用），随消息落库与下发
     */
    record FormattedSchemaSegment(String modelText, List<Image> modelImages, ChatInputSchema persistedSchema) {

        public FormattedSchemaSegment {
            modelText = modelText == null ? "" : modelText;
            modelImages = modelImages == null ? List.of() : List.copyOf(modelImages);
        }
    }
}
