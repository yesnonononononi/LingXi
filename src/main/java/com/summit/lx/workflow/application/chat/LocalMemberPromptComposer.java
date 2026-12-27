package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.ToolSpec;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.application.port.ToolCatalog;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 本地成员子执行（委派出来的 {@code SYSTEM} / {@code CUSTOM} 子代理）的系统提示词拼装：
 * 角色话术（人设 + 委派职责 / 团队名单）→ 项目记忆，全部是跨委派恒定的内容。
 *
 * <p>团队为空表示「通用子代理」：它没有队友也没有主理人，走独任执行者话术，
 * 否则会收到一份「你是团队成员、主理人 agentId 未提供」的自相矛盾说明。</p>
 *
 * <p>刻意不带渲染语法段与委派上下文：前者是给用户的正文契约，只在本链路根执行侧下发；
 * 后者每次委派都不同，而框架把系统消息当<b>稳定前缀</b>——复用子会话时一旦内容变了就如实
 * 替换并宣布前缀失效（{@code SYSTEM_PROMPT_REPLACED}），放进来等于每次委派都把整段前缀打穿。</p>
 */
@Component
public class LocalMemberPromptComposer implements SystemPromptComposer<LocalMemberPromptComposer.Request> {

    /** 具备工作区写入、记忆写入或终端执行能力的工具集合，用于判定静态只读代理边界。 */
    private static final Set<String> WRITABLE_TOOLS = Set.of(
            ToolCatalog.WRITE_FILE,
            ToolCatalog.EDIT_FILE,
            ToolCatalog.DELETE_FILE,
            ToolCatalog.WRITE_WIKI,
            ToolCatalog.EDIT_WIKI,
            ToolCatalog.WRITE_USER_MEMORY,
            ToolCatalog.EXECUTE_COMMAND,
            ToolCatalog.MANAGE_COMMAND
    );

    /**
     * 一次委派的提示词输入。
     *
     * @param agent         被委派的 Agent（人设取其 {@code prompt}）
     * @param team          所在团队，{@code null} 表示通用子代理
     * @param rootSessionId 协作根会话 id（主理人所在会话），用于发信定位
     * @param workspace     工作区，决定记忆段；无工作区时为 {@code null}
     * @param toolSpec      本轮真实工具权限，决定成员话术取可写版还是只读版
     */
    public record Request(AgentVO agent, TeamVO team, Long rootSessionId,
                          WorkspaceSpec workspace, ToolSpec toolSpec) {
    }

    private final ProjectMemoryPrompt projectMemoryPrompt;

    public LocalMemberPromptComposer(ProjectMemoryPrompt projectMemoryPrompt) {
        this.projectMemoryPrompt = projectMemoryPrompt;
    }

    @Override
    public String compose(Request request) {
        boolean writable = isWritable(request.toolSpec());
        String rolePrompt;
        if (request.team() == null) {
            rolePrompt = TeamPromptComposer.soloWorkerPrompt(request.agent().getPrompt(), request.rootSessionId(), writable);
        } else {
            rolePrompt = TeamPromptComposer.memberPrompt(request.agent().getPrompt(),
                    new TeamPromptComposer.TeamContext(request.team().getAgents(), request.agent().getId(),
                            request.rootSessionId(), request.team().getDescription()), writable);
        }
        String memoryPrompt = projectMemoryPrompt.load(request.workspace(), request.toolSpec());
        return memoryPrompt.isEmpty() ? rolePrompt : rolePrompt + "\n" + memoryPrompt;
    }

    /**
     * 本轮是否具备写能力：判据是「白名单点名 **且** 未被黑名单禁用」，而不是裸查 whiteList ——
     * 只读档（Plan 语义 → READ_ONLY_REVIEW）只把写工具塞进黑名单，静态清单里仍在，
     * 只看清单会把只读会话误判成可写。
     *
     * <p>{@code toolSpec} 由 {@code ToolListProcessor#processSpec} 产出，恒非空：
     * 这里不再把「传入 null」解释成「能力全开」——那正是一条静默越权的后门。</p>
     */
    private static boolean isWritable(ToolSpec toolSpec) {
        return WRITABLE_TOOLS.stream().anyMatch(toolSpec::grants);
    }
}
