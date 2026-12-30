package com.summit.lx.team.application.service.impl;

import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.team.application.command.TeamAgentCommand;
import com.summit.lx.team.application.command.TeamCommand;
import com.summit.lx.team.domain.model.Team;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Team 新增/更新的业务校验。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class TeamValidator {

    private final AgentService agentService;

    /** 团队规模上限的来源：设置页的 teamSize（已含 yaml 缺省），这里不再自己读配置项。 */
    private final SettingsProvider settingsProvider;

    /** 外部 ACP 节点探测能力查询（可选注入，兼容轻量单测直接 new TeamValidator）。 */
    @Autowired(required = false)
    private AcpPeerRegistryService acpPeerRegistryService;


    /** 当前生效的团队规模上限：设置页的 teamSize（含 yaml 缺省）；域模型与校验器共用同一口径。 */
    public int resolveMaxMemberSize() {
        return settingsProvider.current()
                .map(SettingsView::teamSize)
                .orElse(Team.MAX_MEMBER_SIZE);
    }

    /** @return null 表示校验通过，否则为错误提示 */
    public String validateForCreate(TeamCommand command) {
        if (command == null) return "新增参数不能为空";

        String nameError = checkName(command.getName());
        if (nameError != null) return nameError;

        String descError = checkDescription(command.getDescription());
        if (descError != null) return descError;

        String rulesError = checkRules(command.getRules());
        if (rulesError != null) return rulesError;

        String avatarError = checkAvatar(command.getAvatar());
        if (avatarError != null) return avatarError;

        return checkMembers(command.getCommanderAgentId(), command.getTeamAgents());
    }

    /** @return null 表示校验通过，否则为错误提示 */
    public String validateForUpdate(TeamCommand command) {
        if (command == null) return "更新参数不能为空";
        if (command.getId() == null) return "id不能为空";

        if (command.getName() != null) {
            String nameError = checkName(command.getName());
            if (nameError != null) return nameError;
        }
        if (command.getDescription() != null) {
            String descError = checkDescription(command.getDescription());
            if (descError != null) return descError;
        }
        if (command.getRules() != null) {
            String rulesError = checkRules(command.getRules());
            if (rulesError != null) return rulesError;
        }
        if (command.getAvatar() != null) {
            String avatarError = checkAvatar(command.getAvatar());
            if (avatarError != null) return avatarError;
        }
        if (command.getCommanderAgentId() != null || command.getTeamAgents() != null) {
            return checkMembers(command.getCommanderAgentId(), command.getTeamAgents());
        }
        return null;
    }

    private String checkName(String name) {
        if (name == null || name.isBlank()) return "团队名称不能为空";
        if (name.trim().length() > Team.NAME_MAX_LENGTH)
            return "团队名称长度不能超过" + Team.NAME_MAX_LENGTH;
        return null;
    }

    private String checkDescription(String description) {
        if (description != null && description.trim().length() > Team.MAX_DESCRIPTION_LENGTH) {
            return "团队描述长度不能超过" + Team.MAX_DESCRIPTION_LENGTH;
        }
        return null;
    }

    private String checkRules(String rules) {
        if (rules != null && rules.trim().length() > Team.MAX_RULES_LENGTH) {
            return "团队规则长度不能超过" + Team.MAX_RULES_LENGTH;
        }
        return null;
    }

    /** 头像可空，传了就只查长度（内容本身是 Emoji 或 URL，不做格式强校验）。 */
    private String checkAvatar(String avatar) {
        if (avatar != null && avatar.length() > Team.MAX_AVATAR_LENGTH) {
            return "团队头像长度不能超过" + Team.MAX_AVATAR_LENGTH;
        }
        return null;
    }

    /** 校验团队组成：指挥者必填且属于成员、成员数量受容量限制、成员 Agent 必须存在且可用、责任分工不超长、除指挥者外任何成员都不允许持有委派工具。 */
    private String checkMembers(Long commanderAgentId, List<TeamAgentCommand> teamAgents) {
        if (commanderAgentId == null) return "团队必须指定指挥者 Agent";
        if (teamAgents == null || teamAgents.isEmpty()) return "团队必须指定成员 Agent";

        String responsibilityError = checkResponsibilities(teamAgents);
        if (responsibilityError != null) return responsibilityError;

        List<Long> agentIds = teamAgents.stream().filter(Objects::nonNull)
                .map(TeamAgentCommand::getAgentId).toList();
        List<Long> distinct = agentIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.size() != agentIds.size()) return "团队成员不允许重复";
        if (distinct.isEmpty()) return "团队必须指定成员 Agent";
        int maxMemberSize = resolveMaxMemberSize();
        if (distinct.size() > maxMemberSize)
            return "团队成员数量不能超过 " + maxMemberSize + " 个，当前 " + distinct.size() + " 个";
        if (!distinct.contains(commanderAgentId)) return "指挥者必须属于团队成员";

        List<AgentVO> agents = agentService.queryIn(distinct).getData();
        if (agents == null) agents = List.of();
        Map<Long, AgentVO> found = agents.stream()
                .filter(agent -> agent != null && agent.getId() != null)
                .collect(Collectors.toMap(AgentVO::getId, Function.identity(), (a, b) -> a));

        List<Long> missing = distinct.stream().filter(id -> !found.containsKey(id)).toList();
        if (!missing.isEmpty()) return "以下 Agent 不存在: " + missing;

        for (Long id : distinct) {
            AgentVO agent = found.get(id);
            String nameError = checkAgentEnabled(agent);
            if (nameError != null) return nameError;
            if (id.equals(commanderAgentId)) {
                if (agent.isExternal()) {
                    if (acpPeerRegistryService == null
                            || !acpPeerRegistryService.supportsMcpHttp(agent.getExternalPeerKey())) {
                        return "外部智能体「" + agent.getName()
                                + "」尚未通过 HTTP MCP 能力探测，暂不支持作为团队指挥者；请先在「外部连接」中测试连接";
                    }
                }
                continue;
            }
            String delegationError = checkNoDelegationTool(agent);
            if (delegationError != null) return delegationError;
        }
        return null;
    }

    /** 责任分工长度与 {@code Team.MAX_RESPONSIBILITY_LENGTH} 对齐；空白视为未填。 */
    private String checkResponsibilities(List<TeamAgentCommand> teamAgents) {
        for (TeamAgentCommand agent : teamAgents) {
            String responsibility = agent == null ? null : agent.getResponsibility();
            if (responsibility != null && responsibility.trim().length() > Team.MAX_RESPONSIBILITY_LENGTH) {
                return "成员责任分工长度不能超过 " + Team.MAX_RESPONSIBILITY_LENGTH;
            }
        }
        return null;
    }

    private String checkAgentEnabled(AgentVO agent) {
        if (agent.getStatus() != null && agent.getStatus() != Agent.STATUS_ENABLED)
            return "Agent[" + agent.getId() + "] 已禁用，不能加入团队";
        return null;
    }

    private String checkNoDelegationTool(AgentVO agent) {
        List<String> toolList = agent.getToolList();
        if (toolList == null) return null;
        for (String tool : toolList) {
            if (tool != null && ToolCatalog.CALL_SUB_AGENT.equals(tool.trim()))
                return "Agent[" + agent.getId() + ":" + agent.getName() + "] 不允许持有委派工具 "
                        + ToolCatalog.CALL_SUB_AGENT + "，该工具仅属于指挥者";
        }
        return null;
    }
}
