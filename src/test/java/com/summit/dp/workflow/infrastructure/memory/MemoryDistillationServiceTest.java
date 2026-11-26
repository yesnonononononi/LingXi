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
                    "facts": [
                      {"text": "新增 MemoryDistillationService", "evidence": "src/MemoryDistillationService.java"}
                    ],
                    "corrections": [
                      {"text": "wiki 与用户记忆上限保持一致", "evidence": "用户原话：两个上限要一致"}
                    ],
                    "pending": []
                  },
                  "projectWikis": [
                    {
                      "wikiName": "记忆系统.md",
                      "entries": [
                        {"text": "旁路沉淀监听 ExecutionCompleteEvent",
                         "evidence": "src/MemoryDistillationListener.java"}
                      ]
                    },
                    {
                      "wikiName": "自动沉淀模块.md",
                      "entries": [
                        {"text": "使用 CompactModelClient 调用专用压缩模型",
                         "evidence": "src/CompactModelClient.java"}
                      ]
                    }
                  ],
                  "userMemories": [
                    {"text": "开启自动沉淀记忆前须先配置专用压缩模型",
                     "evidence": "用户原话：没配压缩模型就别开这个开关"}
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
        assertTrue(workBody.contains("wiki 与用户记忆上限保持一致"), workBody);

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
                        {"skip":false,"work":null,"projectWikis":[],"userMemories":[
                          {"text":"%s","evidence":"用户原话：这条要记住"}]}
                        """.formatted("跨项目用户规范一条超长的新增约束内容".repeat(2))))
                .thenReturn(Optional.of("精简后仍超三十字符但是确实比原文短得多的规则"));

        service().distill("300", 1L);

        // 1 次沉淀抽取 + 最多 1 次精简（即使仍超 30 token 也不二次精简）。
        verify(compactClient, times(2)).chat(anyString(), anyString());
        assertEquals("精简后仍超三十字符但是确实比原文短得多的规则",
                Files.readString(userMemoryFile, StandardCharsets.UTF_8));
    }

    @Test
    void dropsItemsWithoutEvidenceInsteadOfSavingHardStitchedMemory() throws Exception {
        when(compactClient.isAutoDistillEnabled()).thenReturn(true);
        when(compactClient.hasCompactModel()).thenReturn(true);
        when(sessionRepository.findById(1L)).thenReturn(Optional.of(Session.builder().id(1L).workspaceId(null).build()));
        when(executionRepository.findById("400")).thenReturn(Optional.of(executionWithCalls(3)));
        when(fileRecordManager.listRecords("400")).thenReturn(List.of());
        when(compactClient.chat(anyString(), anyString())).thenReturn(Optional.of("""
                {"skip":false,"work":null,"projectWikis":[],"userMemories":[
                  {"text":"这条有来源","evidence":"用户原话：记住它"},
                  "这条是裸字符串没有来源"]}
                """));

        service().distill("400", 1L);

        String body = Files.readString(userMemoryFile, StandardCharsets.UTF_8);
        assertTrue(body.contains("这条有来源"), body);
        assertFalse(body.contains("这条是裸字符串没有来源"), body);
        verify(compactClient, times(1)).chat(anyString(), anyString());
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
