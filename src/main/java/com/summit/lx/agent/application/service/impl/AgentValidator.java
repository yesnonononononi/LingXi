package com.summit.lx.agent.application.service.impl;

import com.summit.lx.agent.application.command.AgentBatchDeleteCommand;
import com.summit.lx.agent.application.command.AgentBatchModelCommand;
import com.summit.lx.agent.application.command.AgentCommand;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.model.domain.ModelNoFoundException;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.skill.application.service.SkillQueryService;
import com.summit.lx.skill.application.vo.SkillVO;
import com.summit.lx.tools.application.port.ToolCatalog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Agent 新增/更新的业务校验。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AgentValidator {

    private final ModelService modelService;
    private final ToolCatalog toolCatalog;
    private final SkillQueryService skillQueryService;

    /** @return null 表示校验通过，否则为错误提示 */
    public String validateForCreate(AgentCommand command) {
        if (command == null) return "新增参数不能为空";

        String nameError = checkName(command.getName());
        if (nameError != null) return nameError;

        String descriptionError = checkDescription(command.getDescription());
        if (descriptionError != null) return descriptionError;

        String avatarError = checkAvatar(command.getAvatar());
        if (avatarError != null) return avatarError;

        String promptError = checkPrompt(command.getPrompt());
        if (promptError != null) return promptError;

        String modelError = checkModelBinding(command);
        if (modelError != null) return modelError;

        String permissionError = checkPermissionBinding(command);
        if (permissionError != null) return permissionError;

        String toolsError = checkTools(command.getToolList());
        if (toolsError != null) return toolsError;
        return checkRequireSkills(command.getRequireSkills());
    }

    /** 更新只校验本次传入的字段，未传入（null）的字段视为不修改。 */
    public String validateForUpdate(AgentCommand command) {
        if (command == null) return "更新参数不能为空";
        if (command.getId() == null) return "id不能为空";

        if (command.getName() != null) {
            String nameError = checkName(command.getName());
            if (nameError != null) return nameError;
        }
        if (command.getDescription() != null) {
            String descriptionError = checkDescription(command.getDescription());
            if (descriptionError != null) return descriptionError;
        }
        if (command.getAvatar() != null) {
            String avatarError = checkAvatar(command.getAvatar());
            if (avatarError != null) return avatarError;
        }
        if (command.getPrompt() != null) {
            String promptError = checkPrompt(command.getPrompt());
            if (promptError != null) return promptError;
        }
        if (Boolean.FALSE.equals(command.getFollowDefaultModel()) && command.getModelId() == null) {
            // 取消跟随却不给模型：清掉跟随位会留下既无模型又不跟随的故障态。
            return Agent.MODEL_REQUIRED_MESSAGE;
        }
        if (!Boolean.TRUE.equals(command.getFollowDefaultModel()) && command.getModelId() != null) {
            String modelError = checkModel(command.getModelId());
            if (modelError != null) return modelError;
        }
        if (Boolean.FALSE.equals(command.getFollowDefaultPermission()) && command.getPermissionMode() == null) {
            // 取消跟随却不给档位：清掉跟随位会留下既无档位又不跟随的故障态。
            return Agent.PERMISSION_MODE_REQUIRED_MESSAGE;
        }
        if (!Boolean.TRUE.equals(command.getFollowDefaultPermission()) && command.getPermissionMode() != null) {
            String permissionError = checkPermissionMode(command.getPermissionMode());
            if (permissionError != null) return permissionError;
        }
        if (command.getToolList() != null) {
            String toolsError = checkTools(command.getToolList());
            if (toolsError != null) return toolsError;
        }
        if (command.getRequireSkills() != null) {
            String skillsError = checkRequireSkills(command.getRequireSkills());
            if (skillsError != null) return skillsError;
        }
        return null;
    }

    private String checkName(String name) {
        if (name == null || name.isBlank()) return "Agent名称不能为空";
        if (name.trim().length() > Agent.NAME_MAX_LENGTH)
            return "Agent名称长度不能超过" + Agent.NAME_MAX_LENGTH;
        return null;
    }

    private String checkDescription(String description) {
        if (description != null && description.length() > Agent.DESCRIPTION_MAX_LENGTH)
            return "Agent描述长度不能超过" + Agent.DESCRIPTION_MAX_LENGTH;
        return null;
    }

    /** 头像可空，传了就只查长度（内容本身是 Emoji 或 URL，不做格式强校验）。 */
    private String checkAvatar(String avatar) {
        if (avatar != null && avatar.length() > Agent.AVATAR_MAX_LENGTH)
            return "Agent头像长度不能超过" + Agent.AVATAR_MAX_LENGTH;
        return null;
    }

    private String checkPrompt(String prompt) {
        if (prompt == null || prompt.isBlank()) return "提示词不能为空";
        if (prompt.trim().length() > Agent.PROMPT_MAX_LENGTH)
            return "提示词长度不能超过" + Agent.PROMPT_MAX_LENGTH;
        return null;
    }

    /** 批量改模型只关心「选了谁」与「换成哪个模型」，不碰其余字段。 */
    public String validateForBatchChangeModel(AgentBatchModelCommand command) {
        if (command == null) return "批量设置参数不能为空";
        if (command.getIds() == null || command.getIds().isEmpty()) return "请先选择要设置模型的智能体";
        if (command.getIds().stream().anyMatch(Objects::isNull)) return "智能体标识不能为空";
        // 批量改模型不接受「跟随默认」：清空不是这一次操作想做的事。
        if (command.getModelId() == null || command.getModelId() <= 0) return "请先选择要设置的模型";
        return checkModel(command.getModelId());
    }

    /** 批量删除只看「删谁」：空选与空标识在入口拒掉，查不到的标识由应用层对账后整体失败。 */
    public String validateForBatchDelete(AgentBatchDeleteCommand command) {
        if (command == null) return "批量删除参数不能为空";
        if (command.getIds() == null || command.getIds().isEmpty()) return "请先选择要删除的智能体";
        if (command.getIds().stream().anyMatch(Objects::isNull)) return "智能体标识不能为空";
        return null;
    }

    /** 根据权限来源校验：跟随默认档位或绑定具体档位二选一。 */
    private String checkPermissionBinding(AgentCommand command) {
        if (Boolean.TRUE.equals(command.getFollowDefaultPermission())) return null;
        return checkPermissionMode(command.getPermissionMode());
    }

    /** 绑定具体档位：必须给出且必须是四档之一；跟随默认档位只能靠显式开关，不靠留空。 */
    private String checkPermissionMode(String raw) {
        if (raw == null || raw.isBlank()) return Agent.PERMISSION_MODE_REQUIRED_MESSAGE;
        try {
            AgentPermissionMode.parseStrict(raw);
        } catch (IllegalArgumentException invalid) {
            return invalid.getMessage();
        }
        return null;
    }

    /** 根据模型绑定校验：跟随默认模型或绑定具体模型二选一。 */
    private String checkModelBinding(AgentCommand command) {
        if (Boolean.TRUE.equals(command.getFollowDefaultModel())) return null;
        return checkModel(command.getModelId());
    }

    /** 绑定具体模型：必须给出且必须是已注册的文本模型；跟随默认模型只能靠显式开关，不靠留空。 */
    private String checkModel(Long modelId) {
        if (modelId == null || modelId <= 0) return Agent.MODEL_REQUIRED_MESSAGE;
        try {
            ModelConfigVO model = modelService.findById(modelId).getData();
            if (model == null) return "指定的模型不存在: " + modelId;
            if (model.getCapability() != ModelCapability.CHAT) {
                return "智能体基座请选择用途为文本的模型；生图与语音模型请在其它模型配置中选择";
            }
        } catch (ModelNoFoundException e) {
            return "指定的模型不存在: " + modelId;
        }
        return null;
    }

    /**
     * 预置技能必须能在当前技能目录里点名到。
     *
     * <p>存在性属入口校验、结构不变量属领域方法，两边都要：技能缺失时这条记录一执行就短路报错，
     * 在这里先挡住，用户当场就知道是哪一条配错了。「未启用技能目录」单独说 —— 它与「技能不存在」
     * 是两件事，混成一句会让人去重装技能。</p>
     */
    private String checkRequireSkills(List<String> requireSkills) {
        if (requireSkills == null || requireSkills.isEmpty()) return null;
        if (requireSkills.size() > Agent.REQUIRED_SKILL_MAX_SIZE)
            return "预置技能数量不能超过" + Agent.REQUIRED_SKILL_MAX_SIZE;
        for (String skill : requireSkills) {
            if (skill == null || skill.isBlank()) return "技能名称不能为空";
        }
        if (!skillQueryService.enabled())
            return "当前未启用技能目录，无法配置预置技能：请先到 设置 → 智能体 → 技能 配置技能目录";
        Set<String> available = skillQueryService.listSkills().stream()
                .map(SkillVO::name).collect(Collectors.toSet());
        Set<String> seen = new HashSet<>();
        for (String skill : requireSkills) {
            String name = skill.trim();
            if (!seen.add(name)) return "预置技能不允许重复: " + name;
            if (!available.contains(name)) return "预置技能不存在: " + name;
        }
        return null;
    }

    /** 工具必须已注册，且不允许出现指挥者专属的委派工具 */
    private String checkTools(List<String> toolList) {
        if (toolList == null || toolList.isEmpty()) return null;
        if (toolList.size() > Agent.TOOL_MAX_SIZE)
            return "工具数量不能超过" + Agent.TOOL_MAX_SIZE;

        Set<String> registered = toolCatalog.names();
        Set<String> seen = new HashSet<>();
        for (String tool : toolList) {
            if (tool == null || tool.isBlank()) return "工具名称不能为空";
            String name = tool.trim();
            if (!seen.add(name)) return "工具不允许重复: " + name;
            if (toolCatalog.isCommanderTool(name))
                return "工具 " + name + " 是指挥者专属的协作工具，不允许配置在 Agent 上，团队协作开始时会自动授予指挥者";
            if (!registered.contains(name)) return "工具不存在: " + name;
        }
        return null;
    }
}
