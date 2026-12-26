package com.summit.lx.workflow.infrastructure.tools.sub_agent;

import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.Serializable;
import java.util.Map;
import java.util.Objects;

/**
 * 子代理工具共用的身份解析：把工具执行上下文翻译成根会话、团队与父工作空间。
 *
 * <p>委派（{@code call_sub_agent}）与窥探（{@code peek_teammate_state}）必须得到同一份答案 ——
 * 两处各写一份解析，迟早一处认「子执行带 ROOT_SESSION_ID」、另一处认 {@code SESSION_ID}，
 * 表现为同一个会话里两个工具看到的根不一致。</p>
 *
 * <p>约定：只按执行属性解析、不查库（唯一例外是父工作空间要从会话行取）；解析不出来返回
 * {@code null}，由调用方翻译成回执文案，不抛异常让框架兜成一句 {@code Tool execution error}。</p>
 */
@Component
@RequiredArgsConstructor
public class SubAgentToolScope {

    private final SessionRepository sessionRepository;

    /** 父会话绑定的工作目录：子执行在 workDir 落空时回落到它，避免静默放行无工作目录的子执行。 */
    public String resolveParentCwd(Long rootSessionId) {
        if (rootSessionId == null) {
            return null;
        }
        return sessionRepository.findById(rootSessionId)
                .map(Session::getCwd)
                .orElse(null);
    }

    /** 目标 Agent 是否在当前团队名单里；不包含时给出可直接回给模型的中文提示。 */
    public ToolExecuteResult validateMembership(Long agentId, TeamVO team) {
        boolean memberExists = team.getAgents() != null && team.getAgents().stream()
                .anyMatch(agent -> agent != null && Objects.equals(agent.getId(), agentId));
        return memberExists ? null : ToolExecuteResult.err("Specified team does not contain agent: " + agentId);
    }

    /**
     * 委派目标的资格判定：团队模式看名单，通用模式看「可委派」标记，两种模式都拒绝委派给自己；
     * 只读父执行还额外要求目标本身也是只读访问（见 {@link #validateReadOnlyDelegation}）。
     *
     * <p>三条来源各自有权威：团队会话以团队名单为准（成员不必标记通用），非团队会话以
     * {@code agent.delegatable} 为准。目录已经按标记过滤过，入口这一层再校验一次不是冗余 ——
     * 模型完全可以猜一个未标记的 id，只靠提示词约束等于没约束。</p>
     */
    public ToolExecuteResult validateDelegationTarget(AgentVO agent, TeamVO team, ToolExecution toolExecution) {
        Long agentId = agent == null ? null : agent.getId();
        if (agentId == null) {
            return ToolExecuteResult.err("Target agent for delegation is not specified");
        }
        if (Objects.equals(agentId, resolveCallerAgentId(toolExecution))) {
            return ToolExecuteResult.err("Cannot delegate a task to yourself");
        }
        ToolExecuteResult readOnlyGate = validateReadOnlyDelegation(agent, toolExecution);
        if (readOnlyGate != null) {
            return readOnlyGate;
        }
        if (team != null) {
            return validateMembership(agentId, team);
        }
        return Boolean.TRUE.equals(agent.getDelegatable())
                ? null
                : ToolExecuteResult.err("Specified agent is not marked as a general-purpose sub-agent and cannot be delegated to: " + agentId);
    }

    /**
     * 只读父执行的委派门禁：只读档只能派给「会以只读档执行」的本地 Agent。
     *
     * <p>不设这道门禁的话，只读档只要委派一个可写的子 Agent 就等于绕过了本轮只读 ——
     * 沙箱与工具集都是子 Agent 自己的。未自定义档位（跟随默认档位）的目标继承父执行的生效档位，
     * 父级此刻是只读，因此它同样会以只读档执行，不算绕过。</p>
     */
    private ToolExecuteResult validateReadOnlyDelegation(AgentVO agent, ToolExecution toolExecution) {
        if (callerPermissionMode(toolExecution) != AgentPermissionMode.READ_ONLY_REVIEW) {
            return null;
        }
        if (agent.isExternal()) {
            return ToolExecuteResult.err("Cannot delegate to an external ACP agent while running in Read-Only mode: "
                    + "remote permissions are not enforced locally and read-only safety cannot be guaranteed; use a read-only local agent instead");
        }
        AgentPermissionMode targetMode = AgentPermissionMode.ownMode(agent.getPermissionMode(),
                agent.getFollowDefaultPermission());
        if (targetMode == null || targetMode == AgentPermissionMode.READ_ONLY_REVIEW) {
            return null;
        }
        return ToolExecuteResult.err("Current execution is in Read-Only mode and can only delegate to read-only agents; "
                + "\"" + agent.getName() + "\" is not read-only; switch to a writable permission mode before delegating");
    }

    /**
     * 调用方（父执行）的生效档位：随 AgentRequest attributes 流动，框架序列化进执行快照，
     * 挂起恢复后原样回来，不重新查库。
     */
    public AgentPermissionMode callerPermissionMode(ToolExecution toolExecution) {
        return AgentPermissionMode.from(toolExecution == null ? null : toolExecution.getAttributes());
    }

    /** 调用方 Agent 身份：根执行与子执行的 {@code AGENT_ID} 都由请求准备阶段写入。 */
    public Long resolveCallerAgentId(ToolExecution toolExecution) {
        Map<String, Object> attributes = toolExecution == null ? null : toolExecution.getAttributes();
        return ExecutionAttributes.readLong(attributes, ExecutionAttributes.AGENT_ID);
    }

    /**
     * 团队 ID：随 AgentRequest attributes 流动（框架序列化进执行快照，恢复后原样回来），
     * {@code readLong} 兼容快照 JSON 往返后的 String / 数值形态。
     */
    public Long resolveTeamId(ToolExecution toolExecution) {
        Map<String, Object> attributes = toolExecution == null ? null : toolExecution.getAttributes();
        return ExecutionAttributes.readLong(attributes, ExecutionAttributes.TEAM_ID);
    }

    /** 是否子执行：子执行带 {@code ROOT_SESSION_ID}，带它即为队员，不是指挥者。 */
    public boolean isSubExecution(ToolExecution toolExecution) {
        Map<String, Object> attributes = toolExecution == null ? null : toolExecution.getAttributes();
        return ExecutionAttributes.readLong(attributes, ExecutionAttributes.ROOT_SESSION_ID) != null;
    }

    /** 协作根会话 id：子执行带 {@code ROOT_SESSION_ID}，根执行回落自身 {@code SESSION_ID}。 */
    public Long resolveRootSessionId(ToolExecution toolExecution) {
        Map<String, Object> attributes = toolExecution == null ? null : toolExecution.getAttributes();
        Long root = ExecutionAttributes.readLong(attributes, ExecutionAttributes.ROOT_SESSION_ID);
        if (root != null) {
            return root;
        }
        return resolveSessionId(toolExecution);
    }

    /** 当前工具调用所属会话的数值 ID；非数字（无法归属）时返回 {@code null}。 */
    public Long resolveSessionId(ToolExecution toolExecution) {
        Serializable sessionId = toolExecution == null ? null : ExecutionIdentity.sessionId(toolExecution);
        if (sessionId == null) {
            return null;
        }
        try {
            return Long.valueOf(sessionId.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
