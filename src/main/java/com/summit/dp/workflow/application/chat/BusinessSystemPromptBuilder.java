package com.summit.dp.workflow.application.chat;

import com.summit.core.agent.ToolSpec;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.personalization.application.vo.PersonalizationVO;
import com.summit.dp.team.application.vo.TeamVO;
import com.summit.dp.tools.application.port.ToolCatalog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/** 业务提示词在请求创建前定稿，避免执行快照与实际模型请求使用不同内容。 */
@Component
public class BusinessSystemPromptBuilder {

    /** 具备工作区写入、记忆写入或终端执行能力的工具集合，用于判定静态只读代理边界。 */
    private static final Set<String> WRITABLE_TOOLS = Set.of(
            ToolCatalog.WRITE_FILE,
            ToolCatalog.EDIT_FILE,
            ToolCatalog.DELETE_FILE,
            ToolCatalog.WRITE_WIKI,
            ToolCatalog.WRITE_USER_MEMORY,
            ToolCatalog.EXECUTE_COMMAND,
            ToolCatalog.MANAGE_COMMAND
    );

    private final String globalPrompt;
    private final ProjectMemoryPrompt projectMemoryPrompt;
    private final ProductPromptSections productPromptSections;

    public BusinessSystemPromptBuilder(String globalPrompt) {
        this(globalPrompt, workspace -> "", ProductPromptSections.defaults());
    }

    /** 记忆段可替换、产品事实段取默认组合：委派链路只关心成员提示词，不需要装配这些段。 */
    public BusinessSystemPromptBuilder(String globalPrompt, ProjectMemoryPrompt projectMemoryPrompt) {
        this(globalPrompt, projectMemoryPrompt, ProductPromptSections.defaults());
    }

    @Autowired
    public BusinessSystemPromptBuilder(@Value("${lingxi.system-prompt:}") String globalPrompt,
                                       ProjectMemoryPrompt projectMemoryPrompt,
                                       ProductPromptSections productPromptSections) {
        this.globalPrompt = globalPrompt == null ? "" : globalPrompt.trim();
        this.projectMemoryPrompt = projectMemoryPrompt;
        this.productPromptSections = productPromptSections;
    }

    /** 空段不产生分隔符，未配置偏好时保持原有提示词。 */
    public String buildRootPrompt(String agentPrompt) {
        return buildRootPrompt(agentPrompt, null);
    }

    /** 偏好置于默认规则与团队职责之间，最终内容随本次请求定稿。 */
    public String buildRootPrompt(String agentPrompt, PersonalizationVO personalization) {
        return buildRootPrompt(agentPrompt, personalization, null);
    }

    /**
     * 根提示词：全局规则 → 产品事实段 → 用户偏好 → 角色职责 → 项目记忆。
     *
     * <p>产品事实段（渲染语法 / 产品文档 / 后端构建环境）紧跟全局规则：它们讲的都是
     * 「平台怎么用、环境什么样」，排在用户偏好之前，用户改自己的偏好时不会碰掉这些说明。</p>
     */
    public String buildRootPrompt(String agentPrompt, PersonalizationVO personalization, WorkspaceSpec workspace) {
        return buildRoot(agentPrompt, personalization, projectMemoryPrompt.load(workspace));
    }

    /** 按本轮静态工具清单裁剪根提示词中的记忆规则段；不新增同名重载，保持单类重载受控。 */
    public String buildRootPromptForTools(String agentPrompt, PersonalizationVO personalization,
                                          WorkspaceSpec workspace, ToolSpec toolSpec) {
        return buildRoot(agentPrompt, personalization, projectMemoryPrompt.load(workspace, toolSpec));
    }

    private String buildRoot(String agentPrompt, PersonalizationVO personalization, String memorySection) {
        return String.join("\n\n", Stream.of(globalPrompt, productPromptSections.load(),
                        customPrompt(personalization), Objects.toString(agentPrompt, "").trim(), memorySection)
                .filter(section -> !section.isEmpty()).toList());
    }

    public String customPrompt(PersonalizationVO personalization) {
        if (personalization == null) return "";
        List<String> sections = new ArrayList<>();

        String name = Objects.toString(personalization.getCommonAgentName(), "").trim();
        if (!name.isEmpty()) sections.add("## 助手名字\n与用户交流时，使用用户指定的助手名字：\n" + name);

        String title = Objects.toString(personalization.getTitle(), "").trim();
        if (!title.isEmpty()) sections.add("## 用户称呼\n称呼用户时，使用以下称呼：\n" + title);

        String style = Objects.toString(personalization.getReplyStyle(), "").trim();
        if (!style.isEmpty()) sections.add("## 回复风格\n" + style);

        String instruction = Objects.toString(personalization.getCustomInstruction(), "").trim();
        if (!instruction.isEmpty()) sections.add("## 用户偏好与自定义指令\n" + instruction);

        return sections.isEmpty() ? "" : "# 用户个性化偏好\n\n" + String.join("\n\n", sections);
    }

    /** 子委派沿用成员职责，不额外继承根执行的全局规则。 */
    public String buildMemberPrompt(AgentVO agent, TeamVO team) {
        return buildMemberPrompt(agent, team, null);
    }

    /**
     * 成员提示词：职责与名单 → 项目记忆，全部是跨委派恒定的内容。
     *
     * <p>团队为空表示「通用子代理」：它没有队友也没有主理人，走独任执行者话术，
     * 否则会收到一份「你是团队成员、主理人 agentId 未提供」的自相矛盾说明。</p>
     *
     * <p>刻意不带渲染语法段与委派上下文：前者是给用户的正文契约；后者每次委派都不同，
     * 而框架把系统消息当<b>稳定前缀</b>——复用子会话时一旦内容变了就如实替换并宣布前缀失效
     * （{@code SYSTEM_PROMPT_REPLACED}），放进来等于每次委派都把整段前缀打穿。</p>
     */
    public String buildMemberPrompt(AgentVO agent, TeamVO team, WorkspaceSpec workspace) {
        return buildMemberPrompt(agent, team, workspace, null);
    }

    /**
     * 按静态能力裁剪的成员提示词：只读成员不再收到写工作目录与 {@code write_wiki} 要求，
     * 保持跨委派静态稳定且不越权诱导。
     */
    public String buildMemberPrompt(AgentVO agent, TeamVO team, WorkspaceSpec workspace, ToolSpec toolSpec) {
        boolean writable = isWritable(toolSpec);
        String rolePrompt = team == null
                ? TeamPromptComposer.soloWorkerPrompt(agent.getPrompt(), writable)
                : (writable
                        ? TeamPromptComposer.memberPrompt(agent.getPrompt(), team.getAgents(), agent.getId(),
                                team.getCommanderAgentId(), team.getDescription())
                        : TeamPromptComposer.memberReadOnlyPrompt(agent.getPrompt(), team.getAgents(), agent.getId(),
                                team.getCommanderAgentId(), team.getDescription()));
        String memoryPrompt = projectMemoryPrompt.load(workspace, toolSpec);
        return memoryPrompt.isEmpty() ? rolePrompt : rolePrompt + "\n" + memoryPrompt;
    }

    /**
     * 本轮是否具备写能力：判据是「白名单点名 **且** 未被黑名单禁用」，而不是裸查 whiteList ——
     * 只读档（Plan 语义 → READ_ONLY_REVIEW）只把写工具塞进黑名单，静态清单里仍在，
     * 只看清单会把只读会话误判成可写。
     */
    private static boolean isWritable(ToolSpec toolSpec) {
        if (toolSpec == null) {
            return true;
        }
        return WRITABLE_TOOLS.stream().anyMatch(toolSpec::grants);
    }
}
