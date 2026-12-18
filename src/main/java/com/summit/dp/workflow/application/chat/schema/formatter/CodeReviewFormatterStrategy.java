package com.summit.dp.workflow.application.chat.schema.formatter;

import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.workflow.application.linereview.LineReviewPrompt;
import com.summit.dp.workflow.application.linereview.ValidatedLineReview;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 代码行评论的格式化策略：复用 {@link LineReviewPrompt} 的渲染规则，产出与改造前一致的
 * 模型文本。
 *
 * <p>渲染规则只有一份：行评论送审入口与新消息入口都走 {@code LineReviewPrompt}，
 * 措辞演进时不会出现「行评论送审说一套、重发说另一套」。</p>
 */
@Component
public class CodeReviewFormatterStrategy implements InputSchemaFormatterStrategy<CodeReviewSchema> {

    @Override
    public Class<CodeReviewSchema> schemaType() {
        return CodeReviewSchema.class;
    }

    @Override
    public FormattedSchemaSegment format(CodeReviewSchema schema, FormatContext ctx) {
        // 渲染规则以校验产物为入参：Schema 与它对位，转换只是把字段搬过去。
        ValidatedLineReview review = new ValidatedLineReview(ctx.sessionId(), schema.absolutePath(),
                schema.items().stream().map(CodeReviewFormatterStrategy::toResolvedComment).toList());
        return new FormattedSchemaSegment(LineReviewPrompt.render(review), List.of(), schema);
    }

    private static ValidatedLineReview.ResolvedComment toResolvedComment(CodeReviewSchema.Item item) {
        return new ValidatedLineReview.ResolvedComment(item.start(), item.end(), item.code(), item.comment());
    }
}
