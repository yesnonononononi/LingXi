package com.summit.lx.workflow.infrastructure.tools.memory;

import com.summit.core.agent.ToolSpec;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.chat.LocalMemberPromptComposer;
import com.summit.lx.workflow.application.chat.LocalRootPromptComposer;
import com.summit.lx.workflow.application.chat.DevEnvironmentPrompt;
import com.summit.lx.workflow.application.chat.ProductDocsPrompt;
import com.summit.lx.workflow.application.chat.RenderSyntaxPrompt;
import com.summit.lx.workspace.application.convert.LingXiWorkspaceSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 提示词侧只发规则、不发目录。
 *
 * <p>目录搬去 {@code ContextSpec.memory}（见 {@link MemoryWikiIndexLoaderTest}）：
 * 同一个事实两处都写，改一处忘一处就会变成「规则说 30 条、目录给 50 条」。</p>
 */
class MemoryWikiPromptTest {

    /** 产品能力段：渲染语法 + 产品文档，顺序由 LocalRootPromptComposer 定稿。 */
    private static final String PRODUCT_SECTIONS =
            RenderSyntaxPrompt.SECTION + "\n\n" + ProductDocsPrompt.SECTION + "\n\n" + DevEnvironmentPrompt.SECTION;


    @TempDir
    Path project;

    @Test
    @DisplayName("根提示词只拼规则段，不夹带目录 JSON")
    void rootPromptCarriesRulesOnly() throws Exception {
        Files.createDirectories(project.resolve("wiki"));
        Files.writeString(project.resolve("wiki/module.md"), "模块正文");

        String prompt = builder().compose(new LocalRootPromptComposer.Request("角色规则", null, spec(project), writableSpec()));

        assertTrue(prompt.startsWith("固定全局规则\n\n" + PRODUCT_SECTIONS + "\n\n角色规则\n\n"), prompt);
        assertTrue(prompt.contains("## Three-Tier Memory and Project Wiki"), prompt);
        assertTrue(prompt.contains("三层记忆规则"), prompt);
        assertFalse(prompt.contains("module.md"), "目录已搬到 memory，系统提示词里不能再出现: " + prompt);
        assertFalse(prompt.contains("模块正文"), prompt);
    }

    @Test
    @DisplayName("未指定项目时整段记忆规则不下发，避免诱导模型调用必然被拒的 wiki 工具")
    void unselectedProjectCarriesNoWikiRules() {
        String prompt = builder().compose(new LocalRootPromptComposer.Request("角色规则", null, null, writableSpec()));

        // 项目 wiki 与工作记忆都不存在：规则段整段丢弃，只剩全局规则、产品段与角色职责。
        assertEquals("固定全局规则\n\n" + PRODUCT_SECTIONS + "\n\n角色规则", prompt);
        assertFalse(prompt.contains("三层记忆"), prompt);
        assertFalse(prompt.contains("write_wiki"), prompt);
    }

    @Test
    @DisplayName("成员提示词同样只带规则，不改变原有结构")
    void memberPromptCarriesRulesWithoutCatalog() {
        AgentVO member = new AgentVO();
        member.setId(6L);
        member.setPrompt("成员职责");

        String prompt = new LocalMemberPromptComposer(new MemoryWikiPromptLoader("三层记忆规则"))
                .compose(new LocalMemberPromptComposer.Request(member, null, null, spec(project), writableSpec()));

        assertTrue(prompt.startsWith("成员职责"), prompt);
        assertTrue(prompt.contains("三层记忆规则"), prompt);
        assertFalse(prompt.contains("\"total\""), prompt);
    }

    @Test
    @DisplayName("记忆提示词闸门：只读记忆工具集不注入写 wiki 指导，无记忆工具不注入，含写工具保持原规则")
    void gatesMemoryInstructionsByToolSpec() {
        MemoryWikiPromptLoader loader = new MemoryWikiPromptLoader("请优先使用 write_wiki 更新模块.md");
        WorkspaceSpec workspace = spec(project);

        String readOnly = loader.load(workspace, ToolSpec.builder()
                .toolList(List.of(ToolCatalog.READ_FILE, ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI))
                .build());
        assertTrue(readOnly.contains("Read-Only"), readOnly);
        assertTrue(readOnly.contains("do not attempt to write"), readOnly);
        assertFalse(readOnly.contains("请优先使用 write_wiki 更新"), readOnly);

        String noMemory = loader.load(workspace, ToolSpec.builder()
                .toolList(List.of(ToolCatalog.READ_FILE))
                .build());
        assertEquals("", noMemory);

        String writable = loader.load(workspace, ToolSpec.builder()
                .toolList(List.of(ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI, ToolCatalog.WRITE_WIKI))
                .build());
        assertTrue(writable.contains("请优先使用 write_wiki 更新模块.md"), writable);

        // 只读档（Plan 语义）：写工具仍在静态清单里，只被黑名单点名 —— 不得下发写入规范。
        String planGated = loader.load(workspace, ToolSpec.builder()
                .toolList(List.of(ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI, ToolCatalog.WRITE_WIKI))
                .forbiddenTools(List.of(ToolCatalog.WRITE_WIKI))
                .build());
        assertTrue(planGated.contains("Read-Only"), planGated);
        assertFalse(planGated.contains("请优先使用 write_wiki 更新"), planGated);
    }

    @Test
    @DisplayName("记忆段是提示词尾部唯一随能力档变化的部分，前缀逐字稳定")
    void memorySectionIsTheOnlyTierDependentTail() {
        String prefix = "固定全局规则\n\n" + PRODUCT_SECTIONS + "\n\n角色规则\n\n";
        ToolSpec readOnlySpec = ToolSpec.builder()
                .toolList(List.of(ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI, ToolCatalog.WRITE_WIKI))
                .forbiddenTools(List.of(ToolCatalog.WRITE_WIKI))
                .build();

        String writable = builder().compose(new LocalRootPromptComposer.Request("角色规则", null, spec(project), writableSpec()));
        String readOnly = builder().compose(new LocalRootPromptComposer.Request("角色规则", null, spec(project), readOnlySpec));

        // 前缀是前缀缓存的锚点：无论本轮能不能写，它都必须逐字相同，只允许尾部记忆段换内容。
        assertTrue(writable.startsWith(prefix), writable);
        assertTrue(readOnly.startsWith(prefix), readOnly);
        assertTrue(readOnly.substring(prefix.length()).startsWith("## Three-Tier Memory and Project Wiki (Read-Only)"), readOnly);

        // 同一档位重复构建必须逐字相等：记忆段里放进任何「当时」的东西（时间戳、目录、文件列表），
        // 同一会话的下一轮就会整体换掉系统提示词，前缀缓存白建。
        assertEquals(writable, builder().compose(new LocalRootPromptComposer.Request("角色规则", null, spec(project), writableSpec())));
    }

    private LocalRootPromptComposer builder() {
        return new LocalRootPromptComposer("固定全局规则", new MemoryWikiPromptLoader("三层记忆规则"));
    }

    private WorkspaceSpec spec(Path root) {
        return new LingXiWorkspaceSpec("local", root.toString(), Map.of());
    }

    /** 可写档：这些用例验证的是记忆段拼装，不是权限裁剪（权限裁剪见下方闸门用例）。 */
    private ToolSpec writableSpec() {
        return ToolSpec.builder()
                .toolList(List.of(ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI, ToolCatalog.WRITE_WIKI))
                .build();
    }
}