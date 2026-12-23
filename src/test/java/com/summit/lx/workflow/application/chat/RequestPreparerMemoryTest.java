package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.AgentRequest;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.message.ContextSectionKind;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.mcp.McpToolScope;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.lx.mcp.application.service.McpService;
import com.summit.lx.session.domain.model.SkillSchema;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.skill.application.service.RequiredSkillPreloader;
import com.summit.lx.skill.application.service.SkillBlockRenderer;
import com.summit.lx.skill.application.service.SkillQueryService;
import com.summit.lx.skill.application.vo.SkillDetailVO;
import com.summit.lx.shared.utils.TokenEstimatorTestSupport;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.infrastructure.memory.AgentsMdLoader;
import com.summit.runtime.conversation.ContextChangeDiscover;
import com.summit.runtime.conversation.ContextDynamicAssembler;
import com.summit.runtime.conversation.section.ContextSectionRegistry;
import com.summit.runtime.conversation.section.ContextSectionSources;
import com.summit.sandbox.windows.WindowsWorkspaceSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 「记忆正文要真正进 ContextSpec.memory」的装配契约。
 *
 * <p>框架只渲染 {@code ContextSpec.memory}，业务侧漏掉那一行 {@code .memory(...)}
 * 编译照样通过、请求照样成功，只是模型再也看不到项目公约 —— 没人会报错，
 * 所以只能靠这条用例守。</p>
 */
class RequestPreparerMemoryTest {

    private static final long SESSION_ID = 500L;
    private static final String EXECUTION_ID = "2105000000000000001";

    private final McpService mcpService = mock(McpService.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);

    @Test
    @DisplayName("多个 MemoryLoader 的正文按注册顺序进入 ContextSpec.memory")
    void loaderBodiesLandInContextSpecMemory(@TempDir Path project) {
        when(mcpService.currentConfig()).thenReturn(null);
        WorkspaceSpec workspace = new WindowsWorkspaceSpec(project.toString());
        AtomicReference<WorkspaceSpec> seen = new AtomicReference<>();
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .mcpService(mcpService)
                .sessionRepository(sessionRepository)
                .memoryLoaders(List.of(
                        spec -> {
                            seen.set(spec);
                            return List.of("第一段");
                        },
                        spec -> List.of("第二段")))
                .build();

        AgentRequest request = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context(workspace));

        assertEquals(List.of("第一段", "第二段"), request.getContextSpec().getMemory());
        assertEquals(workspace, seen.get(), "记忆来源必须拿到本轮工作区，否则读不到项目文件");
    }

    @Test
    @DisplayName("AgentsMdLoader 读到的项目公约经 RequestPreparer 落到 ContextSpec.memory")
    void agentsMdReachesContextSpecMemory(@TempDir Path project) throws IOException {
        when(mcpService.currentConfig()).thenReturn(null);
        Files.writeString(project.resolve("AGENTS.md"), "禁止打补丁式开发\n", StandardCharsets.UTF_8);
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .mcpService(mcpService)
                .sessionRepository(sessionRepository)
                .memoryLoaders(List.of(new AgentsMdLoader(TokenEstimatorTestSupport.charCount(), 3000)))
                .build();

        AgentRequest request = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context(new WindowsWorkspaceSpec(project.toString())));

        List<String> memory = new ArrayList<>(request.getContextSpec().getMemory());
        assertEquals(1, memory.size());
        assertTrue(memory.get(0).contains("禁止打补丁式开发"), memory.get(0));
    }

    @Test
    @DisplayName("未绑定工作区时不产生记忆段")
    void noWorkspaceMeansNoMemory() {
        when(mcpService.currentConfig()).thenReturn(null);
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .mcpService(mcpService)
                .sessionRepository(sessionRepository)
                .memoryLoaders(List.of(new AgentsMdLoader(TokenEstimatorTestSupport.charCount(), 3000)))
                .build();

        AgentRequest request = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context(null));

        assertEquals(List.of(), request.getContextSpec().getMemory());
    }

    @Test
    @DisplayName("同会话历史已有 MEMORY 动态块时冻结沿用，压缩清空后才重新加载最新记忆")
    void freezesMemoryWithinSessionAndReloadsAfterCompaction(@TempDir Path project) {
        when(mcpService.currentConfig()).thenReturn(null);
        WorkspaceSpec workspace = new WindowsWorkspaceSpec(project.toString());
        AtomicInteger loads = new AtomicInteger();
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .mcpService(mcpService)
                .sessionRepository(sessionRepository)
                .memoryLoaders(List.of(
                        spec -> List.of("第一段 v" + loads.incrementAndGet()),
                        spec -> List.of("第二段 wiki 列表")))
                .build();

        // 首轮：无历史，加载最新记忆并由框架渲染为动态块。
        List<Message> history = new ArrayList<>();
        history.add(UserMessageEntity.from("首轮问题"));
        AgentRequest first = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context(workspace, history));
        UserMessageEntity dynamicBlock = ContextDynamicAssembler.assemble(
                first.getContextSpec(), McpToolScope.EMPTY, List.of(),
                first.getWorkspaceOptions(), first.getToolSpec());
        assertEquals(1, loads.get());

        // 第 2 轮：历史已有动态 MEMORY 块，底层记忆即便变更也不重读，框架 diff 不产生新 MEMORY 块。
        List<Message> turn2History = new ArrayList<>();
        turn2History.add(dynamicBlock);
        turn2History.add(UserMessageEntity.from("首轮问题"));
        turn2History.add(UserMessageEntity.from("第二轮问题"));
        AgentRequest second = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context(workspace, turn2History));
        assertEquals(1, loads.get(), "会话内已有 MEMORY 块时不得再次触发 loader 读盘");
        ContextChangeDiscover.Layout layout = ContextChangeDiscover.layout(
                turn2History,
                new ContextSectionSources(second.getContextSpec(), McpToolScope.EMPTY, List.of(),
                        second.getWorkspaceOptions(), second.getToolSpec(), null),
                ContextSectionRegistry.defaults());
        assertFalse(layout.insert(), "复用历史 MEMORY 后框架不得判定 MEMORY 变更并重插块: " + layout.changedKindByLocation());
        assertFalse(layout.changedKindByLocation().containsKey(ContextSectionKind.MEMORY));

        // 上下文压缩后（历史中已无动态 MEMORY 块）：下一轮重新加载最新记忆。
        List<Message> compactedHistory = List.of(UserMessageEntity.from("压缩摘要后的新问题"));
        AgentRequest afterCompact = preparer.buildRequest(new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of(), false), context(workspace, compactedHistory));
        assertEquals(2, loads.get());
        assertEquals(List.of("第一段 v2", "第二段 wiki 列表"), afterCompact.getContextSpec().getMemory());
    }

    @Test
    @DisplayName("历史已有 SKILL_BODY 时，后续轮次手选同名技能不清空预置段，避免框架判定变更并重插")
    void keepsPreloadedSkillBodyStableWhenUserSelectsSameSkillLater() {
        when(mcpService.currentConfig()).thenReturn(null);
        SkillQueryService skillQueryService = mock(SkillQueryService.class);
        when(skillQueryService.enabled()).thenReturn(true);
        when(skillQueryService.skillDetail("alpha")).thenReturn(
                new SkillDetailVO("alpha", "a", "/skills/alpha/SKILL.md", "alpha body"));
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .mcpService(mcpService)
                .sessionRepository(sessionRepository)
                .requiredSkillPreloader(new RequiredSkillPreloader(skillQueryService, new SkillBlockRenderer()))
                .build();
        RequestPreparer.ExecutorProfile profile =
                new RequestPreparer.ExecutorProfile("test", "prompt", List.of(), List.of("alpha"), false);

        // 首轮手选了同名技能：去重不重复喂。
        RuntimeContext firstSelected = RuntimeContextTestSupport.withCommitArtifacts(
                context(null, List.of(UserMessageEntity.from("首轮"))),
                List.of(), List.of(new SkillSchema("alpha")));
        assertEquals(List.of(), preparer.buildRequest(profile, firstSelected).getContextSpec().getSkillBodies());

        // 历史里已有 SKILL_BODY 段后，本轮再手选同名技能也保持 SKILL_BODY 稳定。
        AgentRequest seeded = preparer.buildRequest(profile, context(null, List.of(UserMessageEntity.from("首轮"))));
        assertEquals(1, seeded.getContextSpec().getSkillBodies().size());
        UserMessageEntity dynamicBlock = ContextDynamicAssembler.assemble(
                seeded.getContextSpec(), McpToolScope.EMPTY, List.of(),
                seeded.getWorkspaceOptions(), seeded.getToolSpec());
        List<Message> turn2History = List.of(dynamicBlock, UserMessageEntity.from("首轮"), UserMessageEntity.from("二轮"));
        RuntimeContext turn2Selected = RuntimeContextTestSupport.withCommitArtifacts(
                context(null, turn2History), List.of(), List.of(new SkillSchema("alpha")));

        AgentRequest second = preparer.buildRequest(profile, turn2Selected);

        assertEquals(seeded.getContextSpec().getSkillBodies(), second.getContextSpec().getSkillBodies());
        ContextChangeDiscover.Layout layout = ContextChangeDiscover.layout(
                turn2History,
                new ContextSectionSources(second.getContextSpec(), McpToolScope.EMPTY, List.of(),
                        second.getWorkspaceOptions(), second.getToolSpec(), null),
                ContextSectionRegistry.defaults());
        assertFalse(layout.changedKindByLocation().containsKey(ContextSectionKind.SKILL_BODY),
                "历史已有 SKILL_BODY 时不得因手选同名技能而清空并触发 diff: " + layout.changedKindByLocation());
    }

    private RuntimeContext context(WorkspaceSpec workspace) {
        return context(workspace, List.of());
    }

    private RuntimeContext context(WorkspaceSpec workspace, List<Message> messages) {
        ExecutionContext executionContext = ExecutionContext.root(SESSION_ID, EXECUTION_ID, null, null,
                AgentPermissionMode.FULL_ACCESS);
        return RuntimeContextTestSupport.beforeAdmission(executionContext, null, null, SessionVO.builder().id(SESSION_ID).build(),
                messages, workspace,
                TextModelConfig.builder().baseUrl("https://example.invalid").apiKey("k").modelName("m").build(),
                AgentPermissionMode.FULL_ACCESS, false, null, false);
    }
}
