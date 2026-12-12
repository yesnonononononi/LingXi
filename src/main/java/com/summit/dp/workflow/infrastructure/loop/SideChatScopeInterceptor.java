package com.summit.dp.workflow.infrastructure.loop;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 告知模型「你在侧栏聊天里运行」。
 *
 * <p><b>为什么需要这条</b>：侧栏继承主会话的上下文，模型的视野里就是一段「做到一半的任务」——
 * 没人告诉它这是背景资料，它就会顺着往下干：继续主会话未完成的步骤、改同一批文件、更新主会话的
 * 清单与目标。那正是「并行抢主会话任务」的现场。</p>
 *
 * <p><b>为什么放在 {@code onBeforeModelInvoke}</b>：这个钩子在本轮预算检查与模型请求构造之前执行，
 * 注入的说明当轮就能被模型看到；放在收尾阶段注入第一轮就漏了。</p>
 *
 * <p><b>为什么每轮都检查</b>：上下文压缩与剪枝会按摘要重建整份上下文，注入过的说明随之消失。
 * 判据是「上下文里还有没有这段正文」——没有就补一次，有就零成本返回。</p>
 *
 * <p><b>为什么是用户消息而不是系统消息</b>：部分厂商的接口不接受中途出现的系统消息，注入系统消息
 * 会让这些渠道直接报错；同时改写已有首条系统消息会让提示前缀缓存整段失效。以用户消息追加、
 * 并打上 {@code pendingCompaction} 标记，既能让框架把它认成「合成发言」而不是真实用户请求，
 * 也能在后续压缩里正常回收。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SideChatScopeInterceptor implements LoopInterceptor {

    /**
     * 说明正文的首句，也是压缩链路上「继承片段 / 本会话内容」的分界标记。
     *
     * <p>用户给定、逐字不改；{@code SideChatCompactInputCustomizer} 拿它当锚点，所以两处必须一致。</p>
     */
    static final String NOTE_OPENING = "当前是用户创建的侧栏对话";

    /**
     * 侧栏身份说明正文，注入与去重判定用同一份文本。
     *
     * <p>第一行是用户给定的原话，逐字不改。后面三条是给它撑住的前提：
     * 下一行把「用户明确要求」说成可执行的豁免，不让模型拿「上下文属于主会话」推掉本会话的活；
     * 再一条点名继承上下文里的压缩摘要与待办（{@code pending task} / {@code Continue the work} 是
     * 主会话压缩器写在 system 消息里的原文）归主会话，否则模型会把步骤级待办当自己的任务；
     * 最后一条把自己被压缩的情况排除在外，否则侧栏自己压缩后也会被前一条锁死。</p>
     */
    static final String SCOPE_NOTE = """
            当前是用户创建的侧栏对话, 上下文继承自主会话, 目的为在不打断主会话工作的情况下, 回答/解决用户的需求, 用户不明确要求下, 准确通过上下文识别当前主会话在做什么, 遵循不插手, 不接管的前提进行其它工作
            - 用户在本会话里明确要求的事照做，不要以「上下文属于主会话」为由推掉。
            - 继承上下文里的压缩摘要与待办（pending task、Continue the work 之类）属于主会话：用户没有明确要求时不要执行它，也不要替它更新清单与目标。
            - 本会话自己被压缩后产生的摘要照常执行，不受上一条限制。""";

    private final SessionRepository sessions;

    /** 排在最前：身份说明要出现在本轮其它注入之前，别被别的内容挤到后面。 */
    @Override
    public int order() {
        return -800;
    }

    @Override
    public InterceptorResult onBeforeModelInvoke(LoopContext context) {
        if (context == null || context.getLoopMessages() == null) {
            return InterceptorResult.NONE;
        }
        Execution execution = context.getLoopMessages().getExecution();
        if (execution == null || execution.getAgentRequest() == null) {
            return InterceptorResult.NONE;
        }
        // 零 IO 快速路径：已注入过（绝大多数轮次与绝大多数会话都走这里）。
        if (present(execution)) {
            return InterceptorResult.NONE;
        }
        Long sessionId = ExecutionAttributes.readLong(
                execution.getAgentRequest().runtimeParametersOrDefault().getAttributes(),
                ExecutionAttributes.SESSION_ID);
        if (sessionId == null) {
            return InterceptorResult.NONE;
        }
        Session session = sessions.findById(sessionId).orElse(null);
        if (session == null || session.getSource() != SessionSource.SIDE) {
            return InterceptorResult.NONE;
        }
        context.appendMessage(List.of(UserMessageEntity.from(SCOPE_NOTE).markPendingCompaction()));
        log.info("[侧栏] 注入侧栏身份说明 execution={} session={}", execution.getId(), sessionId);
        return InterceptorResult.NONE;
    }

    /** 只发工具调用的助手消息没有正文，{@code text()} 返回 null，必须按「不含」处理。 */
    private static boolean present(Execution execution) {
        List<Message> messages = execution.getMessages();
        return messages != null && messages.stream()
                .map(Message::text)
                .anyMatch(value -> value != null && value.contains(SCOPE_NOTE));
    }
}
