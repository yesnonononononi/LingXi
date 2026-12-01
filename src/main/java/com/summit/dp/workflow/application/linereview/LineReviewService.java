package com.summit.dp.workflow.application.linereview;

import cn.hutool.core.util.IdUtil;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.workflow.api.request.LineReviewRequest;
import com.summit.dp.workflow.application.chat.ChatAcceptanceVO;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.application.chat.ChatService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 行评论送审：校验 → 渲染成一条用户消息 → 交给既有的聊天受理。
 *
 * <p><b>不新建执行链</b>：排队、停止、暂停、事件流、幂等键、上下文装配全部由
 * {@link ChatService#acceptCommand} 承担。行评论只是「用户消息的另一种产生方式」，
 * 另起一条执行通道会把这些能力各复制一遍，且立刻开始漂移。</p>
 */
@Service
public class LineReviewService {

    private final LineReviewValidator validator;
    private final ChatInputRules chatInputRules;
    private final ChatService chatService;

    public LineReviewService(LineReviewValidator validator, ChatInputRules chatInputRules,
                             ChatService chatService) {
        this.validator = validator;
        this.chatInputRules = chatInputRules;
        this.chatService = chatService;
    }

    public Result<ChatAcceptanceVO> review(LineReviewRequest request) {
        ValidatedLineReview review = validator.validate(request);
        String prompt = LineReviewPrompt.render(review);
        // 渲染后的正文才是真正下发给模型的输入，长度上限只能在这里判。
        chatInputRules.check(prompt);
        return chatService.acceptCommand(new ChatCommand(prompt, review.sessionId(),
                null, null, null, null, SubmitMode.AUTO, List.of(), List.of(),
                String.valueOf(IdUtil.getSnowflakeNextId())));
    }
}
