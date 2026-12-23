package com.summit.lx.workflow.infrastructure.memory;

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
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.shared.vo.block.ToolRequests;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.user_configs.domain.model.BypassFeature;
import com.summit.lx.workflow.application.turn.TurnBodyAnchorRecorder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 长任务自然收尾时的项目 wiki 轻提醒：跟随 {@code autoMemoryDistill} 开关，
 * 仅当根会话绑定工作区、本轮工具调用达到阈值且尚未使用过 {@code write_wiki} 时触发一次。
 *
 * <p>前置拦截一切子会话（委派执行、邮件唤醒及直连/恢复的子会话）：子会话收尾后再追加 wiki 提醒轮次，
 * 会把子会话原始结论覆盖成新轮次的汇总回复。同时明确允许主模型无新知识时直接收口，不强迫凑数。</p>
 *
 * <p><b>当前未装配</b>：提醒链路整体失效，等待重新设计。类保留以便复用其判定实现，
 * 但不再有 {@code @Component}，因此不会进入 {@code LoopInterceptor} 集合。</p>
 */
@Slf4j
@RequiredArgsConstructor
public class WikiUpdateReminderInterceptor implements LoopInterceptor {

    static final String REMINDER_MARKER = "<!-- lingxi:wiki-update-reminder -->";

    private static final String REMINDER_TEMPLATE =
            "This turn involved many tool calls. If you uncovered module responsibilities, architectural constraints, key entry points, or pitfalls worth keeping across sessions, "
                    + "concisely update the module wiki with `write_wiki` or patch a section in place with `edit_wiki` (if a single wiki exceeds the limit, compact it in one pass under %d tokens (low-watermark target) or split by subdomain); "
                    + "if this was routine implementation or local adjustment with no new long-term knowledge, simply wrap up without padding.\n"
                    + REMINDER_MARKER;

    private final CompactModelClient compactModelClient;
    private final MemorySettings settings;
    private final SessionRepository sessionRepository;
    private final TurnBodyAnchorRecorder bodyAnchorRecorder;
    /** 单篇 wiki 上限可被用户在设置里改，提醒文案的目标值必须读同一处，否则与写入回执对不上。 */
    private final SettingsProvider settingsProvider;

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
        if (!compactModelClient.isActive(BypassFeature.MEMORY_DISTILL)) {
            return InterceptorResult.NONE;
        }
        AgentRequest request = execution.getAgentRequest();
        Map<String, Object> attributes = request.runtimeParametersOrDefault().getAttributes();
        Long sessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.SESSION_ID);
        if (isNotRootSession(request, attributes, sessionId)) {
            return InterceptorResult.NONE;
        }
        if (ExecutionAttributes.readString(attributes, ExecutionAttributes.CWD) == null) {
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
            if (message instanceof AiMessageEntity ai) {
                for (ToolCallRequest call : ToolRequests.of(ai)) {
                    if (call == null) {
                        continue;
                    }
                    if (isWikiWriteTool(call.name())) {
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

        // 提醒续跑出的回复不是回答用户提问：先把本轮正文锚在即将收尾的这条响应上，
        // 否则它的 responseId 更大，会在终态快照里抢走正文位、把结论挤进过程区。
        bodyAnchorRecorder.lock(context);
        context.appendMessage(List.of(UserMessageEntity.from(reminderText()).markPendingCompaction()));
        log.info("[记忆沉淀] step=wiki-remind exec={} session={} toolCalls={} threshold={}",
                execution.getId(), sessionId, toolCallCount, threshold);
        return InterceptorResult.of(LoopResult.continueLoop(), false);
    }

    /**
     * 判定当前执行是否属于非根会话：先用零 IO 的运行属性与事件元数据快速拦截，
     * 再查一次会话仓储兜底（防止直连/恢复的子会话未携带 {@code ROOT_EXECUTION_ID}）。
     */
    private boolean isNotRootSession(AgentRequest request, Map<String, Object> attributes, Long sessionId) {
        if (sessionId == null) {
            return true;
        }
        if (ExecutionAttributes.readLong(attributes, ExecutionAttributes.ROOT_EXECUTION_ID) != null) {
            return true;
        }
        Long attrRootSessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.ROOT_SESSION_ID);
        if (attrRootSessionId != null && !Objects.equals(sessionId, attrRootSessionId)) {
            return true;
        }
        Long metaRootSessionId = ExecutionEventMetadata.parseRootSessionId(
                request.runtimeParametersOrDefault().getEventMetaData());
        if (metaRootSessionId != null && !Objects.equals(sessionId, metaRootSessionId)) {
            return true;
        }
        Session session = sessionRepository.findById(sessionId).orElse(null);
        return session == null || session.isSubSession();
    }

    private String reminderText() {
        int wikiMaxTokens = settingsProvider.current().map(SettingsView::wikiMaxTokens)
                .orElseGet(settings::effectiveWikiMaxTokens);
        return REMINDER_TEMPLATE.formatted(settings.compactTargetTokens(wikiMaxTokens));
    }

    /** 具备任一 wiki 写入能力即可提醒：整篇用 {@code write_wiki}，局部用 {@code edit_wiki}。 */
    private boolean canWriteWiki(AgentRequest request) {
        var spec = request.toolSpecOrDefault();
        List<String> tools = spec.getToolList();
        List<String> forbidden = spec.getForbiddenTools();
        for (String tool : List.of(ToolCatalog.WRITE_WIKI, ToolCatalog.EDIT_WIKI)) {
            if (tools != null && tools.contains(tool) && (forbidden == null || !forbidden.contains(tool))) {
                return true;
            }
        }
        return false;
    }

    /** 两个 wiki 写工具任一用过即算「本轮已写过」：改完一段还被劝一次，比不提醒更烦。 */
    private boolean isWikiWriteTool(String toolName) {
        return ToolCatalog.WRITE_WIKI.equals(toolName) || ToolCatalog.EDIT_WIKI.equals(toolName);
    }
}
