package com.summit.dp.workflow.application.turn;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 内部收尾类注入的「正文锚点」记录器：把「本轮正文归属」这条流程事实记到轮次上。
 *
 * <p><b>为什么需要它</b>：正文归属靠结构推断（无工具请求 + 本轮收尾响应 + 轮次完成），
 * 而 wiki 沉淀轻提醒这类注入会在同一轮次里追加一条合成用户消息并续跑一轮，
 * 模型多出的那条回复 responseId 更大，于是抢走正文位、把真正的结论挤进过程区。
 * 合成消息只活在运行时上下文（{@code attrs.COMPACT}），从不落库，视图层无从区分 ——
 * 所以由注入方顺手把边界写成轮次事实。</p>
 *
 * <p><b>语义分界（改动前必读）</b>：只有「模型本来已经给出结论、注入只为做一件后台小事」
 * 的提醒才锁锚点（当前仅 wiki 沉淀轻提醒）。要求模型继续干活的注入
 * （清单提醒、目标缺口、目标锚点）后面那条回复才是用户要的结论，
 * 对它们锁锚点等于把「我还没做完」钉成最终正文，<b>禁止调用本类</b>。</p>
 */
@Component
@RequiredArgsConstructor
public class TurnBodyAnchorRecorder {

    private final ChatTurnRepository chatTurnRepository;

    /**
     * 把当前轮次的正文锚到「此刻即将收尾的这条模型响应」上。
     *
     * <p>框架在 {@code onBeforeComplete} 之前已提交本轮，因此这里的响应身份一定能与
     * 已落库的 AI 行对上。</p>
     *
     * <p>锚点只服务展示判定，前提不成立就跳过，不抛异常、不阻断提醒：
     * 缺轮次身份（旧检查点没有 {@code turnId}）、没有响应、或这条响应没有任何可见内容
     * （无文本也无图片 —— 锚一条空响应会让整轮连正文块都没有，比不锚更糟）。</p>
     */
    public void lock(LoopContext context) {
        if (context == null || context.getLoopMessages() == null) {
            return;
        }
        AnchorTarget target = new AnchorTarget(context.getLoopMessages().getExecution(),
                context.getLoopMessages().getResponse());
        if (!target.anchorable()) {
            return;
        }
        chatTurnRepository.lockBodyAnchor(target.turnId(), target.responseId());
    }

    /**
     * 一次锚定所需的两个身份（轮次 + 模型响应）及其可锚定判断。
     *
     * <p>收敛成一个载体而不是串一串局部变量：两个都是可空的长字符串，
     * 同型参数挨着传容易把「谁的 id」搞反。</p>
     */
    private record AnchorTarget(Execution execution, ChatResponseEntity response) {

        Long turnId() {
            if (execution == null) {
                return null;
            }
            AgentRequest request = execution.getAgentRequest();
            return request == null ? null
                    : ExecutionEventMetadata.turnId(request.runtimeParametersOrDefault().getEventMetaData());
        }

        String responseId() {
            return response == null ? null : response.getResponseId();
        }

        /** 轮次身份、响应身份、可见内容三者齐备才可锚定。 */
        boolean anchorable() {
            String id = responseId();
            return turnId() != null && id != null && !id.isBlank()
                    && hasVisibleContent(response == null ? null : response.getAiMessageEntity());
        }

        /** 与正文块同一条口径：有文本或有图片才成块。 */
        private static boolean hasVisibleContent(AiMessageEntity message) {
            if (message == null) {
                return false;
            }
            String text = message.text();
            List<?> images = message.getImages();
            return (text != null && !text.isBlank()) || (images != null && !images.isEmpty());
        }
    }
}
