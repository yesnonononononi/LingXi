package com.summit.dp.workflow.infrastructure.tools.memory;

import com.summit.core.agent.ToolSpec;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.application.chat.ProjectMemoryPrompt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 三层记忆的使用规则。
 *
 * <p>只发规则不发目录：目录是随项目变化的事实，由 {@link MemoryWikiIndexLoader}
 * 放进 {@code ContextSpec.memory}，两处各管一件事，避免同一份目录被注入两遍。</p>
 */
@Component
public class MemoryWikiPromptLoader implements ProjectMemoryPrompt {

    private static final Set<String> READ_TOOLS = Set.of(ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI);
    private static final Set<String> WRITE_TOOLS = Set.of(
            ToolCatalog.WRITE_WIKI, ToolCatalog.EDIT_WIKI, ToolCatalog.WRITE_USER_MEMORY);

    private final String instructions;

    public MemoryWikiPromptLoader(@Value("${lingxi.memory.instructions:}") String instructions) {
        this.instructions = instructions;
    }

    @Override
    public String load(WorkspaceSpec workspace, ToolSpec toolSpec) {
        // 未绑定工作区时项目 wiki 与工作记忆都不存在：规则段整段不下发，而不是只把结尾那句改成
        // 「跳过」。留着正文会让模型一边读到写 wiki 的规范，一边被每个 wiki 工具拒绝。
        // 用户级记忆不受影响，它由 ContextSpec.memory 单独注入。
        if (workspace == null) {
            return "";
        }
        boolean canRead = grantsAny(toolSpec, READ_TOOLS);
        boolean canWrite = grantsAny(toolSpec, WRITE_TOOLS);
        if (!canRead && !canWrite) {
            return "";
        }
        if (canWrite) {
            return "## 三层记忆与项目 wiki\n" + instructions + "\n\n";
        }
        // 只读代理仅具备检索与查阅能力：禁止下发 write_wiki 写入规范，避免诱导其反复尝试写操作。
        String readOnlyHeader = """
                ## 三层记忆与项目 wiki（只读）
                1. 你当前仅具备项目 wiki 只读查阅权限（可使用 `search_wiki` 按关键词检索模块，`load_memory` 按 `wikiName` 及 `startLine`/`endLine` 分段读取正文）。
                2. 你当前不具备 `write_wiki` / `edit_wiki` / `write_user_memory` 写入权限，禁止尝试写入、修改记忆或项目 wiki。
                3. 若任务要求更新或合并 wiki，请在最终回复中整理结构化正文或合并稿，交由主理人写入。

                """;
        return readOnlyHeader;
    }

    /**
     * 本轮是否真正可用其中任一工具：判据必须走 {@link ToolSpec#grants(String)}（白名单点名且未被
     * 黑名单禁用）。只读档只把写工具塞进黑名单，静态清单里仍在，裸查 {@code getToolList()}
     * 会把只读会话误判成可写并继续下发写入规范。
     */
    private static boolean grantsAny(ToolSpec toolSpec, Set<String> targets) {
        return targets.stream().anyMatch(toolSpec::grants);
    }
}