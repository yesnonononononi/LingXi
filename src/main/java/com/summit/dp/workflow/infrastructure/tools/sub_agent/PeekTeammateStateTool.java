package com.summit.dp.workflow.infrastructure.tools.sub_agent;

import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.execution.ExecutionAttributes;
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

import java.util.Map;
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
        `最近状态`: the target state of the last turn, it cannot be considered unable to continue working now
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
        if (isSubExecution(toolExecution)) {
            return ToolExecuteResult.err("只有指挥者可以查看队员状态，队员之间互不可见");
        }

        Long subSessionId = parseSubSessionId(toolExecution.getArgs());
        if (subSessionId == null) {
            return ToolExecuteResult.err("查看队员状态需要 subSessionId 参数（子会话 id）");
        }
        Long rootSessionId = toolScope.resolveRootSessionId(toolExecution);
        if (rootSessionId == null) {
            return ToolExecuteResult.err("未确定当前会话，无法查看队员状态");
        }
        if (rootSessionId.equals(subSessionId)) {
            return ToolExecuteResult.err("subSessionId " + subSessionId + " 是主理人自身，窥探只用于队员子会话");
        }

        try {
            Session subSession = sessionRepository.findById(subSessionId).orElse(null);
            if (subSession == null || !rootSessionId.equals(subSession.ownerRootSessionId())) {
                return ToolExecuteResult.success("本会话内没有子会话 " + subSessionId + "：它可能尚未被委派，或不属于当前协作会话");
            }
            SessionVO vo = sessionService.findById(subSessionId).getData();

            return ToolExecuteResult.success(String.format("""
                    子会话: %s (%d) \n
                    当前状态: %s \n
                    最近状态: %s \n
                    会话创建时间: %s
                    """, subSession.getName(), subSessionId, vo.getRunStatus(),
                    Objects.requireNonNullElse(vo.getLastOutcome(), "未知"), vo.getCreateTime()));

        } catch (ClientException e) {
            // 服务层查不到是抛 ClientException（不是返回 null），这里翻译成工具回执文案。
            return ToolExecuteResult.err(e.getMessage());
        }
    }

    /** 子执行才带 {@code ROOT_SESSION_ID}；带它即为队员，不是指挥者。 */
    private static boolean isSubExecution(ToolExecution toolExecution) {
        Map<String, Object> attributes = toolExecution == null ? null : toolExecution.getAttributes();
        return ExecutionAttributes.readLong(attributes, ExecutionAttributes.ROOT_SESSION_ID) != null;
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
