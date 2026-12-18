package com.summit.dp.workflow.application.linereview;

import cn.hutool.core.util.IdUtil;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.api.request.LineReviewRequest;
import com.summit.dp.workflow.application.chat.ChatAcceptanceVO;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 行评论送审：校验 → 落成一条代码行评论 Schema → 交给既有的聊天受理。
 *
 * <p><b>不新建执行链</b>：排队、停止、暂停、事件流、幂等键、上下文装配全部由
 * {@link ChatService#acceptCommand} 承担。行评论只是「用户消息的另一种产生方式」，
 * 另起一条执行通道会把这些能力各复制一遍，且立刻开始漂移。</p>
 *
 * <p><b>正文不在这里拼</b>：送审只送语义事实（文件路径 + 逐条行评论），渲染成模型文本由
 * {@code CodeReviewFormatterStrategy} 在 {@code RequestPreparer} 里统一完成，长度上限与
 * 图片张数也在那里跟其它入口同一次判。拼好的文本同时落库会多出一份随措辞演进的副本。</p>
 */
@Service
public class LineReviewService {

    private final LineReviewValidator validator;
    private final ChatService chatService;

    public LineReviewService(LineReviewValidator validator, ChatService chatService) {
        this.validator = validator;
        this.chatService = chatService;
    }

    public Result<ChatAcceptanceVO> review(LineReviewRequest request) {
        ValidatedLineReview review = validator.validate(request);
        CodeReviewSchema schema = new CodeReviewSchema(review.absolutePath(),
                review.comments().stream().map(LineReviewService::toSchemaItem).toList());
        return chatService.acceptCommand(new ChatCommand("", new ChatCommand.Target(review.sessionId(),
                null, null, null, null), SubmitMode.AUTO, ChatCommand.Attachments.empty(),
                List.of(schema), String.valueOf(IdUtil.getSnowflakeNextId())));
    }

    private static CodeReviewSchema.Item toSchemaItem(ValidatedLineReview.ResolvedComment comment) {
        return new CodeReviewSchema.Item(comment.start(), comment.end(), comment.code(), comment.comment());
    }
}
