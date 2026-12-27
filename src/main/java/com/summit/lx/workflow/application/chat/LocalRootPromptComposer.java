package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.ToolSpec;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.lx.personalization.application.vo.PersonalizationVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * 本地根执行（{@code AgentKind.SYSTEM} / {@code CUSTOM} 作会话执行体）的系统提示词拼装：
 * 全局规则 → 产品事实段 → 用户偏好 → 角色话术 → 项目记忆。
 *
 * <p>产品事实段（渲染语法 / 产品文档 / 后端构建环境 / 随包 Python）紧跟全局规则：它们讲的都是
 * 「平台怎么用、环境什么样」，排在用户偏好之前，用户改自己的偏好时不会碰掉这些说明。</p>
 */
@Component
public class LocalRootPromptComposer implements SystemPromptComposer<LocalRootPromptComposer.Request> {

    /**
     * 一次根执行的提示词输入。
     *
     * @param agentPrompt     本次生效的角色话术（人设 + 团队/委派职责，由执行体解析方拼好）
     * @param personalization 用户个性化偏好，未设置时为 {@code null}
     * @param workspace       工作区，决定记忆段；无工作区时为 {@code null}
     * @param toolSpec        本轮真实工具权限，决定记忆规则段取可写版还是只读版
     */
    public record Request(String agentPrompt, PersonalizationVO personalization,
                          WorkspaceSpec workspace, ToolSpec toolSpec) {
    }

    private final String globalPrompt;
    private final ProjectMemoryPrompt projectMemoryPrompt;
    private final ProductPromptSections productPromptSections;

    /** 记忆段为空、产品事实段取默认组合：单测与不关心这两段的调用方直接用。 */
    public LocalRootPromptComposer(String globalPrompt) {
        this(globalPrompt, (workspace, toolSpec) -> "", ProductPromptSections.defaults());
    }

    /** 记忆段可替换、产品事实段取默认组合。 */
    public LocalRootPromptComposer(String globalPrompt, ProjectMemoryPrompt projectMemoryPrompt) {
        this(globalPrompt, projectMemoryPrompt, ProductPromptSections.defaults());
    }

    @Autowired
    public LocalRootPromptComposer(@Value("${lingxi.system-prompt:}") String globalPrompt,
                                   ProjectMemoryPrompt projectMemoryPrompt,
                                   ProductPromptSections productPromptSections) {
        this.globalPrompt = globalPrompt == null ? "" : globalPrompt.trim();
        this.projectMemoryPrompt = projectMemoryPrompt;
        this.productPromptSections = productPromptSections;
    }

    @Override
    public String compose(Request request) {
        String memorySection = projectMemoryPrompt.load(request.workspace(), request.toolSpec());
        return String.join("\n\n", Stream.of(globalPrompt, productPromptSections.load(),
                        customPrompt(request.personalization()),
                        Objects.toString(request.agentPrompt(), "").trim(), memorySection)
                .filter(section -> !section.isEmpty()).toList());
    }

    private String customPrompt(PersonalizationVO personalization) {
        if (personalization == null) return "";
        List<String> sections = new ArrayList<>();

        String name = Objects.toString(personalization.getCommonAgentName(), "").trim();
        if (!name.isEmpty()) sections.add("## Assistant Name\nWhen communicating with the user, use the user-specified assistant name:\n" + name);

        String title = Objects.toString(personalization.getTitle(), "").trim();
        if (!title.isEmpty()) sections.add("## User Title\nWhen addressing the user, use the following form of address:\n" + title);

        String style = Objects.toString(personalization.getReplyStyle(), "").trim();
        if (!style.isEmpty()) sections.add("## Reply Style\n" + style);

        String instruction = Objects.toString(personalization.getCustomInstruction(), "").trim();
        if (!instruction.isEmpty()) sections.add("## User Preferences and Custom Instructions\n" + instruction);

        return sections.isEmpty() ? "" : "# User Personalization Preferences\n\n" + String.join("\n\n", sections);
    }
}
