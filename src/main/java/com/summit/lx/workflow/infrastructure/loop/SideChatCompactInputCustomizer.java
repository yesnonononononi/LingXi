package com.summit.lx.workflow.infrastructure.loop;

import com.summit.core.agent.Execution;
import com.summit.core.compact.CompactInput;
import com.summit.core.compact.CompactInputCustomizer;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionSource;
import com.summit.lx.session.domain.repo.SessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 让侧栏会话自己的压缩摘要分得清「继承来的主会话」与「本会话的活」。
 *
 * <p><b>为什么光有身份说明不够</b>：说明是普通消息，模型看得见，可摘要模型看不见边界。压缩把整段
 * 历史交给摘要模型时，它按自己的模板产出 {@code goal} / {@code pending} 等区块，没有依据区分哪段
 * 是继承来的、哪段是本会话的，于是主会话做到一半的活被写成侧栏自己的待办。摘要重建后是一条 system
 * 消息，比末尾那句「不接管」更权威，模型转头就照主会话的活干下去。</p>
 *
 * <p><b>为什么改压缩模型的输入而不是它的输出</b>：输出是框架定死的 JSON 契约，改输出等于事后猜语义；
 * 在输入端把分区规则说清，摘要模型才有依据把继承部分写成背景。</p>
 *
 * <p><b>为什么与身份说明同包</b>：边界锚点就是身份说明的首句（{@link SideChatScopeInterceptor#NOTE_OPENING}），
 * 两处必须一致，放一起才能被同一条用例钉住。</p>
 */
@Component
@RequiredArgsConstructor
public class SideChatCompactInputCustomizer implements CompactInputCustomizer {

    /**
     * 摘要模型的分区规则，追加在框架压缩提示词之后。
     *
     * <p>点名「本会话明确要求」这条豁免，与身份说明保持一致：否则用户在侧栏里明确要求继续主会话的活时，
     * 摘要会把它继续藏成背景。</p>
     */
    static final String RULES = """
            This conversation is a side panel that inherited another session's transcript.
            Every message before the note whose first line starts with "%s" came from that main session: describe it in "summary" only as background and state there that it belongs to the main session.
            Never turn the inherited work into "goal", "completed" or "unresolved", and put it into "pending" only when the user explicitly asked for it inside this side conversation.
            What the user asks for and corrects inside this side conversation keeps full weight.""".formatted(SideChatScopeInterceptor.NOTE_OPENING);

    private final SessionRepository sessions;

    @Override
    public CompactInput customize(Execution execution, CompactInput input) {
        Long sessionId = ExecutionAttributes.readLong(
                execution.getAgentRequest().runtimeParametersOrDefault().getAttributes(),
                ExecutionAttributes.SESSION_ID);
        if (sessionId == null) {
            return input;
        }
        boolean sideChat = sessions.findById(sessionId)
                .map(Session::getSource)
                .filter(SessionSource.SIDE::equals)
                .isPresent();
        return sideChat ? input.withInstructions(RULES) : input;
    }
}
