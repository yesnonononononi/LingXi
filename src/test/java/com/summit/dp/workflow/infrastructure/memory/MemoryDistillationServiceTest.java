package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.SystemMessageEntity;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.utils.TokenEstimatorTestSupport;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecordManager;
import com.summit.dp.workflow.infrastructure.tools.memory.MemoryWikiIndexCache;
import com.summit.dp.workflow.infrastructure.tools.memory.MemoryWikiManager;
import com.summit.dp.workspace.domain.model.Workspace;
import com.summit.dp.workspace.domain.repository.WorkspaceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class MemoryDistillationServiceTest {

    @TempDir
    Path tempDir;

    private Path projectDir;
    private Path userMemoryFile;
    private CompactModelClient compactClient;
    private ExecutionRepository executionRepository;
    private FileRecordManager fileRecordManager;
    private SessionRepository sessionRepository;
    private WorkspaceRepository workspaceRepository;
    private MemorySettings settings;

    @BeforeEach
    void setUp() throws Exception {
        projectDir = Files.createDirectories(tempDir.resolve("project"));
        userMemoryFile = tempDir.resolve("user/memory.md");
        Files.createDirectories(userMemoryFile.getParent());
        Files.writeString(userMemoryFile, "- 已有偏好：回复使用中文\n", StandardCharsets.UTF_8);

        compactClient = mock(CompactModelClient.class);
        executionRepository = mock(ExecutionRepository.class);
        fileRecordManager = mock(FileRecordManager.class);
        sessionRepository = mock(SessionRepository.class);
        workspaceRepository = mock(WorkspaceRepository.class);

        settings = new MemorySettings();
        settings.getUser().setLocation(userMemoryFile.toString());
        settings.getUser().setMaxTokens(3000);
        settings.getWiki().setMaxTokens(3000);
        settings.getDistill().setMinToolCalls(3);
    }

    @Test
    void skipsWhenDisabledOrCompactModelMissingOrThresholdNotMet() {
        assertEquals(20, new MemorySettings().getDistill().getMinToolCalls());
        MemoryDistillationService service = service();

        when(compactClient.isAutoDistillEnabled()).thenReturn(false);
        service.distill("100", 1L);
        verifyNoInteractions(executionRepository);

        when(compactClient.isAutoDistillEnabled()).thenReturn(true);
        when(compactClient.hasCompactModel()).thenReturn(false);
        service.distill("100", 1L);
        verifyNoInteractions(executionRepository);

        when(compactClient.hasCompactModel()).thenReturn(true);
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(Session.builder().id(1L).workspaceId(2L).build()));
        when(workspaceRepository.findById(2L)).thenReturn(Optional.of(new Workspace(2L, "proj", projectDir.toString())));
        when(executionRepository.findById("100")).thenReturn(Optional.of(executionWithCalls(1)));
        when(fileRecordManager.listRecords("100")).thenReturn(List.of());

        service.distill("100", 1L);
        verify(compactClient, never()).chat(anyString(), anyString());
    }

    @Test
    void distillsCheckpointContextIntoWorkNewAndExistingWikiAndUserMemory() throws Exception {
        Path existingWiki = Files.createDirectories(projectDir.resolve(".lingxi/memory/wiki"));
        Files.writeString(existingWiki.resolve("记忆系统.md"), "# 记忆系统\n\n- 已有规则", StandardCharsets.UTF_8);

        when(compactClient.isAutoDistillEnabled()).thenReturn(true);
        when(compactClient.hasCompactModel()).thenReturn(true);
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(Session.builder().id(1L).workspaceId(2L).build()));
        when(workspaceRepository.findById(2L)).thenReturn(Optional.of(new Workspace(2L, "proj", projectDir.toString())));
        when(executionRepository.findById("200")).thenReturn(Optional.of(executionWithCalls(1)));
        when(fileRecordManager.listRecords("200")).thenReturn(List.of(
                FileRecord.builder().filePath("src/MemoryDistillationService.java").build()));

        when(compactClient.chat(anyString(), anyString())).thenReturn(Optional.of("""
                ```json
                {
                  "skip": false,
                  "work": {
                    "title": "自动记忆沉淀落地",
                    "facts": ["新增 MemoryDistillationService"],
                    "pending": []
                  },
                  "projectWikis": [
                    { "wikiName": "记忆系统.md", "entries": ["旁路沉淀监听 ExecutionCompleteEvent"] },
                    { "wikiName": "自动沉淀模块.md", "entries": ["使用 CompactModelClient 调用专用压缩模型"] }
                  ],
                  "userMemories": [
                    "开启自动沉淀记忆前须先配置专用压缩模型"
                  ]
                }
                ```
                """));

        service().distill("200", 1L);

        ArgumentCaptor<String> systemPrompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> userInput = ArgumentCaptor.forClass(String.class);
        verify(compactClient).chat(systemPrompt.capture(), userInput.capture());
        assertTrue(systemPrompt.getValue().contains("JSON 输出模板示例"));
        assertTrue(userInput.getValue().contains("src/MemoryDistillationService.java"));
        assertTrue(userInput.getValue().contains("已有偏好：回复使用中文"));
        assertTrue(userInput.getValue().contains("记忆系统.md"));
        assertTrue(userInput.getValue().contains("占用：约"), userInput.getValue());
        assertTrue(userInput.getValue().contains("- 记忆系统.md：记忆系统"), userInput.getValue());

        Path workFile = projectDir.resolve(".lingxi/memory/work/" + LocalDate.now() + ".md");
        String workBody = Files.readString(workFile, StandardCharsets.UTF_8);
        assertTrue(workBody.contains("自动记忆沉淀落地（执行 200）"), workBody);
        assertTrue(workBody.contains("新增 MemoryDistillationService"), workBody);

        String updatedWiki = Files.readString(existingWiki.resolve("记忆系统.md"), StandardCharsets.UTF_8);
        assertTrue(updatedWiki.contains("旁路沉淀监听 ExecutionCompleteEvent"), updatedWiki);

        String createdWiki = Files.readString(existingWiki.resolve("自动沉淀模块.md"), StandardCharsets.UTF_8);
        assertTrue(createdWiki.contains("# 自动沉淀模块"), createdWiki);
        assertTrue(createdWiki.contains("使用 CompactModelClient 调用专用压缩模型"), createdWiki);

        String userBody = Files.readString(userMemoryFile, StandardCharsets.UTF_8);
        assertTrue(userBody.contains("开启自动沉淀记忆前须先配置专用压缩模型"), userBody);
    }

    @Test
    void overLimitDistilledUserMemoryTriggersCompactionOnceAndGivesUpIfStillOverLimit() throws Exception {
        settings.getUser().setMaxTokens(30);
        when(compactClient.isAutoDistillEnabled()).thenReturn(true);
        when(compactClient.hasCompactModel()).thenReturn(true);
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(Session.builder().id(1L).workspaceId(null).build()));
        when(executionRepository.findById("300")).thenReturn(Optional.of(executionWithCalls(3)));
        when(fileRecordManager.listRecords("300")).thenReturn(List.of());

        when(compactClient.chat(anyString(), anyString()))
                .thenReturn(Optional.of("""
                        {"skip":false,"work":null,"projectWikis":[],"userMemories":["%s"]}
                        """.formatted("跨项目用户规范一条超长的新增约束内容".repeat(2))))
                .thenReturn(Optional.of("精简后仍超三十字符但是确实比原文短得多的规则"));

        service().distill("300", 1L);

        // 1 次沉淀抽取 + 最多 1 次精简（即使仍超 30 token 也不二次精简）。
        verify(compactClient, times(2)).chat(anyString(), anyString());
        assertEquals("精简后仍超三十字符但是确实比原文短得多的规则",
                Files.readString(userMemoryFile, StandardCharsets.UTF_8));
    }

    @Test
    void truncatesOverLimitUserMemoryBeforeSendingItToTheModel() throws Exception {
        Files.writeString(userMemoryFile,
                "- 规则一：回复中文\n- 规则二：不改他人产物\n- 规则三：提交用 -F\n- 规则四：本条应被截断\n",
                StandardCharsets.UTF_8);
        settings.getUser().setMaxTokens(20);
        when(compactClient.isAutoDistillEnabled()).thenReturn(true);
        when(compactClient.hasCompactModel()).thenReturn(true);
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(Session.builder().id(1L).workspaceId(null).build()));
        when(executionRepository.findById("500")).thenReturn(Optional.of(executionWithCalls(3)));
        when(fileRecordManager.listRecords("500")).thenReturn(List.of());
        when(compactClient.chat(anyString(), anyString())).thenReturn(Optional.of("{\"skip\":true}"));

        service().distill("500", 1L);

        ArgumentCaptor<String> userInput = ArgumentCaptor.forClass(String.class);
        verify(compactClient).chat(anyString(), userInput.capture());
        String input = userInput.getValue();
        assertTrue(input.contains("- 规则一：回复中文"), input);
        assertFalse(input.contains("规则四"), input);
        assertTrue(input.contains("已截断"), input);
        // 截断只影响输入体积，占用刻度仍按真实全文汇报，模型据此判断已超预算。
        assertTrue(input.contains("上限 20"), input);
        assertTrue(input.contains("剩余 0"), input);
    }

    @Test
    void slicesToCurrentTurnSoPreviousTurnMessagesAndToolCallsDoNotRetrigger() {
        when(compactClient.isAutoDistillEnabled()).thenReturn(true);
        when(compactClient.hasCompactModel()).thenReturn(true);
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(Session.builder().id(1L).workspaceId(null).build()));

        List<ToolCallRequest> oldCalls = java.util.stream.IntStream.range(0, 5)
                .mapToObj(i -> new ToolCallRequest("old-" + i, "read_file", i, "{\"path\":\"old.java\"}"))
                .toList();
        Execution multiTurn = Execution.builder()
                .id("exec-multi")
                .agentRequest(AgentRequest.builder().build())
                .messages(List.of(
                        SystemMessageEntity.builder().text("system").build(),
                        UserMessageEntity.from("前一轮旧问题：不要被重抽"),
                        AiMessageEntity.builder().text("").toolCalls(oldCalls).build(),
                        ToolMessageEntity.builder().id("old-0").name("read_file").toolOutput("旧工具输出").build(),
                        AiMessageEntity.builder().text("前一轮旧回答").toolCalls(List.of()).build(),
                        UserMessageEntity.from("本轮新问题：只看这一轮"),
                        AiMessageEntity.builder().text("").toolCalls(List.of(
                                new ToolCallRequest("new-0", "read_file", 0, "{\"path\":\"new.java\"}"))).build(),
                        ToolMessageEntity.builder().id("new-0").name("read_file").toolOutput("新工具输出").build(),
                        AiMessageEntity.builder().text("本轮新回答").toolCalls(List.of()).build()))
                .build();
        when(executionRepository.findById("600")).thenReturn(Optional.of(multiTurn));
        when(fileRecordManager.listRecords("600")).thenReturn(List.of());

        // 前一轮有 5 次工具调用，但本轮仅 1 次，未达到阈值 3 时应跳过。
        service().distill("600", 1L);
        verify(compactClient, never()).chat(anyString(), anyString());

        // 有文件编辑放行后，送入模型的对话切片仅包含本轮消息，不含前一轮旧文本。
        when(fileRecordManager.listRecords("600")).thenReturn(List.of(
                FileRecord.builder().filePath("src/NewFile.java").build()));
        when(compactClient.chat(anyString(), anyString())).thenReturn(Optional.of("{\"skip\":true}"));
        service().distill("600", 1L);

        ArgumentCaptor<String> userInput = ArgumentCaptor.forClass(String.class);
        verify(compactClient).chat(anyString(), userInput.capture());
        assertTrue(userInput.getValue().contains("本轮新问题：只看这一轮"), userInput.getValue());
        assertFalse(userInput.getValue().contains("前一轮旧问题"), userInput.getValue());
    }

    @Test
    void expandsAutoDistilledBulletsInOutlineAndDeduplicatesExistingEntries() throws Exception {
        Path wikiDir = Files.createDirectories(projectDir.resolve(".lingxi/memory/wiki"));
        Path specWiki = wikiDir.resolve("后端规范.md");
        String initialWiki = """
                # 后端规范

                ## 分层约定
                - 应用层不直接依赖 PO

                ## 自动沉淀（2026-11-27）
                - 禁止在非仓储层硬编码 SQL
                """;
        Files.writeString(specWiki, initialWiki, StandardCharsets.UTF_8);
        String initialUserMemory = Files.readString(userMemoryFile, StandardCharsets.UTF_8);

        when(compactClient.isAutoDistillEnabled()).thenReturn(true);
        when(compactClient.hasCompactModel()).thenReturn(true);
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(Session.builder().id(1L).workspaceId(2L).build()));
        when(workspaceRepository.findById(2L)).thenReturn(Optional.of(new Workspace(2L, "proj", projectDir.toString())));
        when(executionRepository.findById("700")).thenReturn(Optional.of(executionWithCalls(3)));
        when(fileRecordManager.listRecords("700")).thenReturn(List.of());
        when(compactClient.chat(anyString(), anyString())).thenReturn(Optional.of("""
                {
                  "skip": false,
                  "work": null,
                  "projectWikis": [
                    { "wikiName": "后端规范.md", "entries": ["禁止在非仓储层硬编码 SQL。"] }
                  ],
                  "userMemories": [
                    "已有偏好：回复使用中文"
                  ]
                }
                """));

        service().distill("700", 1L);

        ArgumentCaptor<String> userInput = ArgumentCaptor.forClass(String.class);
        verify(compactClient).chat(anyString(), userInput.capture());
        String outlineInput = userInput.getValue();
        assertTrue(outlineInput.contains("后端规范.md：分层约定 | 近期沉淀：禁止在非仓储层硬编码 SQL"), outlineInput);
        assertFalse(outlineInput.contains("自动沉淀（2026-11-27）"), outlineInput);

        assertEquals(initialWiki, Files.readString(specWiki, StandardCharsets.UTF_8));
        assertEquals(initialUserMemory, Files.readString(userMemoryFile, StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    private MemoryDistillationService service() {
        UserMemoryStore userMemoryStore = new UserMemoryStore(settings);
        MemoryCompactionService compaction = new MemoryCompactionService(
                compactClient, TokenEstimatorTestSupport.charCount(), settings);
        MemoryWikiIndexCache cache = new MemoryWikiIndexCache();
        ObjectProvider<MemoryWikiManager> wikiManagers = mock(ObjectProvider.class);
        when(wikiManagers.getObject()).thenAnswer(inv -> new MemoryWikiManager(
                settings.getWiki().getRelativeLocation(), cache, settings.effectiveWikiMaxTokens()));
        ExecutionContextExtractor extractor = new ExecutionContextExtractor(executionRepository, fileRecordManager);
        MemoryDistillationContextLoader contextLoader = new MemoryDistillationContextLoader(
                extractor, sessionRepository, workspaceRepository);
        MemoryDistillationWriter writer = new MemoryDistillationWriter(userMemoryStore, wikiManagers, compaction, settings);
        return new MemoryDistillationService(compactClient, contextLoader, writer, settings);
    }

    private Execution executionWithCalls(int toolCallCount) {
        List<ToolCallRequest> calls = java.util.stream.IntStream.range(0, toolCallCount)
                .mapToObj(i -> new ToolCallRequest("c" + i, "read_file", i, "{\"path\":\"a.java\"}"))
                .toList();
        return Execution.builder()
                .id("exec")
                .agentRequest(AgentRequest.builder().build())
                .messages(List.of(
                        SystemMessageEntity.builder().text("system").build(),
                        UserMessageEntity.from("请优化记忆系统，并记住上限必须一致"),
                        AiMessageEntity.builder().text("").toolCalls(calls).build(),
                        ToolMessageEntity.builder().id("c0").name("read_file").toolOutput("内容").build(),
                        AiMessageEntity.builder().text("已完成优化").toolCalls(List.of()).build()))
                .build();
    }
}
