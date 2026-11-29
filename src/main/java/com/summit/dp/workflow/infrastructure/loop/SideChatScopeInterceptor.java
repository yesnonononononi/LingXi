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

    /** 侧栏身份说明正文；判定去重与注入用同一份文本。 */
    static final String SCOPE_NOTE = """
            你在「侧栏聊天」中运行：这是用户从主会话开出的旁路会话，与主会话并行存在。
            - 继承来的上下文只是背景资料，不代表你接手了其中的工作。
            - 不要继续主会话里未完成的任务，不要为它改文件、跑命令、更新清单或目标。
            - 只回答用户在本面板提出的问题；需要引用主会话内容时，按只读资料使用。""";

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
