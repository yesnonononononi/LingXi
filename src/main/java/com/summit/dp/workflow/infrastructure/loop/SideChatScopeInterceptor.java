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
     * 侧栏身份说明正文；判定去重与注入用同一份文本。
     *
     * <p><b>措辞口径</b>：要卡住的是「替主会话推进它的任务」，不是「侧栏什么都不能干」。写成
     * 「不要改文件、不要跑命令」会被模型读成整个面板只读，连用户自己交代的活也推掉。现在的表述把
     * 默认权限说清楚：本会话该做的事照做，动工作区与主会话工作产物需要用户明确授权。</p>
     *
     * <p><b>任务来源唯一</b>：继承上下文里那串「做到一半的活」是主会话正在推进的工作，最容易诱发模型
     * 自动认领待办。所以必须点名「工作在主会话进行」与「只做最新一条用户消息」，否则模型会把背景资料
     * 当成交给它的任务清单。</p>
     */
    static final String SCOPE_NOTE = """
            你在「侧栏聊天」中运行：这是用户从主会话开出的旁路会话，与主会话并行存在，
            所有正在进行的工作都在主会话里由它自己推进。
            - 继承来的上下文是主会话的工作记录，只是背景资料：不要接着往下做、不要替它补完步骤，
              也不要更新它的清单与目标——那不是交给你的活。
            - 你的任务只有一个来源：本会话里用户最新发给你的那条消息。本会话自己的对话历史照常参考，
              但继承上下文里的未完成待办一律不算你的任务。
            - 本面板里用户交代的事照做：你有和主会话一样的读写与执行能力，不是只能旁观的只读角色。
            - 工作区与主会话的工作产物默认属于主会话：未经用户明确授权，不要改文件、不要执行有副作用的命令，
              先说明打算怎么做并等用户确认，授权后再动手。
            - 动手前留意主会话可能正在处理同一批文件，改动落在同一份工作区，别覆盖它已有的成果。""";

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
