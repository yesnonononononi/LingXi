package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.core.runtime.loop.LoopResult;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.tools.application.port.ToolCatalog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 长任务自然收尾时的项目 wiki 轻提醒：跟随 {@code autoMemoryDistill} 开关，
 * 仅当根会话绑定工作区、本轮工具调用超过阈值且尚未使用过 {@code write_wiki} 时触发一次。
 *
 * <p>明确允许主模型无新知识时直接收口，不强迫凑数，也不改写历史消息前缀。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WikiUpdateReminderInterceptor implements LoopInterceptor {

    static final String REMINDER_MARKER = "<!-- lingxi:wiki-update-reminder -->";

    private static final String REMINDER_TEMPLATE =
            "本轮工具调用较多。如有值得跨会话保留的模块职责、架构约束、关键入口或踩坑结论，"
                    + "请用 `write_wiki` 精炼补充（增量可直接 `APPEND`，单篇超限时请一次精简至 %d token 以内（低水位目标）或按子域拆分）；"
                    + "若仅为常规实现或局部调整、无新长期知识，直接结束回复即可，不要凑数。\n"
                    + REMINDER_MARKER;

    private final CompactModelClient compactModelClient;
    private final MemorySettings settings;

    /** 排在清单提醒（-600）之后、目标验收（-100）之前，仅作为尽力而为的轻提醒。 */
    @Override
    public int order() {
        return -500;
    }

    @Override
    public boolean catchErr() {
        return true;
    }

    @Override
    public InterceptorResult onBeforeComplete(LoopContext context) {
        if (context == null || context.getLoopMessages() == null) {
            return InterceptorResult.NONE;
        }
        Execution execution = context.getLoopMessages().getExecution();
        if (execution == null || execution.getAgentRequest() == null) {
            return InterceptorResult.NONE;
        }
        if (context.getSignal() != null && context.getSignal().isCancelRequired()) {
            return InterceptorResult.NONE;
        }
        if (!compactModelClient.isAutoDistillEnabled()) {
            return InterceptorResult.NONE;
        }
        AgentRequest request = execution.getAgentRequest();
        Map<String, Object> attributes = request.runtimeParametersOrDefault().getAttributes();
        Long sessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.SESSION_ID);
        Long rootSessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.ROOT_SESSION_ID);
        if (rootSessionId != null && !Objects.equals(sessionId, rootSessionId)) {
            return InterceptorResult.NONE;
        }
        if (ExecutionAttributes.readLong(attributes, ExecutionAttributes.WORKSPACE_ID) == null) {
            return InterceptorResult.NONE;
        }
        if (!canWriteWiki(request)) {
            return InterceptorResult.NONE;
        }

        List<Message> turnMessages = ExecutionContextExtractor.sliceCurrentTurn(execution.getMessages());
        int toolCallCount = 0;
        for (Message message : turnMessages) {
            if (message instanceof UserMessageEntity user
                    && user.text() != null && user.text().contains(REMINDER_MARKER)) {
                return InterceptorResult.NONE;
            }
            if (message instanceof AiMessageEntity ai && ai.getToolCalls() != null) {
                for (ToolCallRequest call : ai.getToolCalls()) {
                    if (call == null) {
                        continue;
                    }
                    if (ToolCatalog.WRITE_WIKI.equals(call.name())) {
                        return InterceptorResult.NONE;
                    }
                    toolCallCount++;
                }
            }
        }

        int threshold = settings.getDistill().getMinToolCalls();
        // 与沉淀门禁同口径（≥ 阈值）：同一配置两处判断必须一致，否则恰好达标的轮次会沉淀却不提醒。
        if (toolCallCount < threshold) {
            return InterceptorResult.NONE;
        }

        context.appendMessage(List.of(UserMessageEntity.from(reminderText()).markPendingCompaction()));
        log.info("[记忆沉淀] step=wiki-remind exec={} session={} toolCalls={} threshold={}",
                execution.getId(), sessionId, toolCallCount, threshold);
        return InterceptorResult.of(LoopResult.continueLoop(), false);
    }

    private String reminderText() {
        return REMINDER_TEMPLATE.formatted(settings.compactTargetTokens(settings.effectiveWikiMaxTokens()));
    }

    private boolean canWriteWiki(AgentRequest request) {
        var spec = request.toolSpecOrDefault();
        List<String> tools = spec.getToolList();
        List<String> forbidden = spec.getForbiddenTools();
        return tools != null && tools.contains(ToolCatalog.WRITE_WIKI)
                && (forbidden == null || !forbidden.contains(ToolCatalog.WRITE_WIKI));
    }
}
