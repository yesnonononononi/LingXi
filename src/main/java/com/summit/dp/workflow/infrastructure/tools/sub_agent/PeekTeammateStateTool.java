package com.summit.dp.workflow.infrastructure.tools.sub_agent;

import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.arguments.PeekTeammateStateArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 只读地查看某个子会话在本协作会话里的运行状态，<b>固定给指挥者</b>（队员之间互不可见）。
 *
 * <p>目标只按 {@code subSessionId} 定位：同根同 Agent 可以有多路并行子会话，按 Agent 定位只能看到最新一路。</p>
 *
 * <p>它<b>不唤醒</b>任何执行：目标从未被委派时只回一句「没有该子会话」，绝不顺手派生一个子会话
 * ——「看一眼」不能变成真的产生一条会话。唤醒只有 {@code call_sub_agent} 一条路。</p>
 */
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.PEEK_TEAMMATE_STATE,
    name = ToolCatalog.PEEK_TEAMMATE_STATE,
    executor = PeekTeammateStateTool.class,
    description = """
        Read one sub-session's current run state in this collaboration session. Commander only: members cannot see each other.
        Returns RUNNING / SUSPENDED / IDLE plus the last outcome, or reports that the sub-session does not exist.
        This is read-only observation: it never wakes, resumes or delegates. Use call_sub_agent to give a teammate work.
        `Last outcome`: the target state of the last turn, which does not mean it cannot continue working now
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "subSessionId", value = @Value(
                type = ValueType.INTEGER,
                description = "Sub-session id from its call_sub_agent receipt or from a mail it sent you."))
        },
        required = {"subSessionId"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = false,
    maxOutput = 2_000,
    timeout = 10_000L)
public class PeekTeammateStateTool implements ToolExecutor {

    private final SessionService sessionService;
    private final SessionRepository sessionRepository;
    /** 身份解析唯一实现：与委派工具共用，两个工具看到的根会话必须一致。 */
    private final SubAgentToolScope toolScope;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        // 固定给指挥者：子执行同样带 TEAM_ID，光靠工具名单拦截挡不住配置绕过，执行层再挡一次。
        if (toolScope.isSubExecution(toolExecution)) {
            return ToolExecuteResult.err("Only the commander can inspect teammate state; teammates cannot see each other");
        }

        Long subSessionId = parseSubSessionId(toolExecution.getArgs());
        if (subSessionId == null) {
            return ToolExecuteResult.err("subSessionId is required to inspect teammate state");
        }
        Long rootSessionId = toolScope.resolveRootSessionId(toolExecution);
        if (rootSessionId == null) {
            return ToolExecuteResult.err("Cannot determine current session to inspect teammate state");
        }
        if (rootSessionId.equals(subSessionId)) {
            return ToolExecuteResult.err("subSessionId " + subSessionId + " is the commander itself; peek_teammate_state only inspects teammate sub-sessions");
        }

        try {
            Session subSession = sessionRepository.findById(subSessionId).orElse(null);
            if (subSession == null || !rootSessionId.equals(subSession.ownerRootSessionId())) {
                return ToolExecuteResult.success("Sub-session " + subSessionId + " does not exist in this session: it may not have been delegated yet or does not belong to this collaboration session");
            }
            SessionVO vo = sessionService.findById(subSessionId).getData();

            return ToolExecuteResult.success(String.format("""
                    Sub-session: %s (%d) \n
                    Current status: %s \n
                    Last outcome: %s \n
                    Created at: %s
                    """, subSession.getName(), subSessionId, vo.getRunStatus(),
                    Objects.requireNonNullElse(vo.getLastOutcome(), "unknown"), vo.getCreateTime()));

        } catch (ClientException e) {
            // 服务层查不到是抛 ClientException（不是返回 null），这里翻译成工具回执文案。
            return ToolExecuteResult.err(e.getMessage());
        }
    }

    /** 参数是模型下发的原始 JSON，不是裸数字。 */
    private Long parseSubSessionId(String args) {
        if (args == null || args.isBlank()) {
            return null;
        }
        try {
            return ToolArgumentReader.read(args, PeekTeammateStateArgument.class).getSubSessionId();
        } catch (Exception e) {
            return null;
        }
    }
}
