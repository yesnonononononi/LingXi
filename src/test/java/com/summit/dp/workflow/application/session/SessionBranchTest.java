package com.summit.dp.workflow.application.session;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.execution.application.service.ExecutionLocator;
import com.summit.dp.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.dp.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.dp.session.application.convert.ToolBlockStatusResolver;
import com.summit.dp.session.application.convert.TurnViewAssembler;
import com.summit.dp.session.application.port.SessionDeletionGuard;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.application.service.SessionNodeDeletion;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.session.infrastructure.context.LocalSessionContextFileStore;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionContextMapper;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.dp.session.infrastructure.persistence.repository.SessionContextRepositoryImpl;
import com.summit.dp.session.infrastructure.persistence.repository.SessionMessageRepositoryImpl;
import com.summit.dp.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.shared.support.ObjectProviderStub;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.toolcall.application.service.CardAvailabilityPolicy;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.toolcall.domain.model.ToolCallStatus;
import com.summit.dp.toolcall.domain.model.ToolCallType;
import com.summit.dp.toolcall.infrastructure.persistence.mapper.ToolCallMapper;
import com.summit.dp.toolcall.infrastructure.persistence.repository.ToolCallRepositoryImpl;
import com.summit.dp.turn.application.service.impl.ChatTurnServiceImpl;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.model.ChatTurnStatus;
import com.summit.dp.turn.infrastructure.persistence.mapper.ChatTurnMapper;
import com.summit.dp.turn.infrastructure.persistence.repository.ChatTurnRepositoryImpl;
import com.summit.dp.workflow.application.filerecord.BranchFileRecordScope;
import com.summit.dp.workflow.infrastructure.harness.LocalExecutionRepository;
import com.summit.dp.workflow.infrastructure.tools.file.record.BaselineFileStore;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.dp.workflow.infrastructure.tools.file.record.H2FileRecordStore;
import com.summit.dp.workflow.infrastructure.tools.file.record.persistence.FileRecordMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 会话分叉：深拷贝的完整性、主键与外键重映射、跨会话隔离，以及刻意不复制的东西。
 *
 * <p>为什么用真实 H2 文件库：本用例要验的恰好是「唯一索引裁决」「主键重建」「外键指向新行」
 * 这类只有真库才给得出答案的事实（{@code chat_turn.execution_id} 唯一、{@code file_record}
 * 同文件同版本唯一）。内存桩会把这些约束一起绕过去。</p>
 */
class SessionBranchTest {

    private static final long SOURCE_SESSION = 100L;
    private static final long OTHER_SESSION = 200L;
    private static final long TURN_ONE = 1001L;
    private static final long TURN_TWO = 1002L;
    private static final long TURN_AFTER_BRANCH = 1003L;
    private static final long OTHER_SESSION_TURN = 1000L;
    private static final long EXECUTION_ONE = 9001L;
    private static final long EXECUTION_TWO = 9002L;
    private static final long EXECUTION_AFTER_BRANCH = 9003L;

    private final ObjectMapper json = new ObjectMapper();

    private H2TestDatabase database;
    private Path dataDirectory;
    private SessionRepositoryImpl sessionRepository;
    private SessionMessageRepositoryImpl messageRepository;
    private ChatTurnRepositoryImpl turnRepository;
    private ToolCallRepositoryImpl toolCallRepository;
    private H2FileRecordStore fileRecordStore;
    private ModelContextService modelContextService;
    private LocalExecutionRepository executionRepository;
    private SessionAggregateService aggregate;
    private SessionBranchValidator validator;
    private SessionBranchServiceImpl branchService;

    @BeforeEach
    void setUp() throws Exception {
        database = H2TestDatabase.create("SessionBranchTest");
        dataDirectory = Files.createTempDirectory("lingxi-branch-data");
        MybatisConfiguration configuration = database.configuration(SessionMapper.class,
                SessionMessageMapper.class, ChatTurnMapper.class, ToolCallMapper.class,
                FileRecordMapper.class, ExecutionMapper.class, SessionContextMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(factory.getObject());

        sessionRepository = new SessionRepositoryImpl(sql.getMapper(SessionMapper.class));
        messageRepository = new SessionMessageRepositoryImpl(sql.getMapper(SessionMessageMapper.class),
                sql.getMapper(SessionMapper.class));
        turnRepository = new ChatTurnRepositoryImpl(sql.getMapper(ChatTurnMapper.class));
        toolCallRepository = new ToolCallRepositoryImpl(sql.getMapper(ToolCallMapper.class), json,
                mock(CardAvailabilityPolicy.class));
        fileRecordStore = new H2FileRecordStore(sql.getMapper(FileRecordMapper.class),
                new BaselineFileStore(dataDirectory.toString()));
        SessionContextRepositoryImpl contextRepository = new SessionContextRepositoryImpl(
                sql.getMapper(SessionContextMapper.class));
        modelContextService = new ModelContextService(contextRepository,
                new LocalSessionContextFileStore(dataDirectory.toString(), json), ObjectProviderStub.of(List.of()));

        executionRepository = mock(LocalExecutionRepository.class);
        // 检查点必须先建好再 stub：在 when(...) 的实参里再起一次 when 会触发 Mockito 的未完成 stub 保护。
        Execution branchPointCheckpoint = checkpointWith(List.of(
                UserMessageEntity.from("第二轮提问"),
                AiMessageEntity.builder().text("第二轮回答").build()));
        when(executionRepository.findById(String.valueOf(EXECUTION_TWO)))
                .thenReturn(Optional.of(branchPointCheckpoint));

        ExecutionLocator locator = new ExecutionLocator(new ExecutionRepositoryImpl(sql.getMapper(ExecutionMapper.class)),
                sessionRepository);
        aggregate = new SessionAggregateService(sessionRepository, messageRepository, turnRepository,
                mock(SessionDeletionGuard.class), mock(SessionNodeDeletion.class),
                mock(ApplicationEventPublisher.class));
        validator = new SessionBranchValidator(aggregate, locator);
        branchService = branchService(validator);

        insertSession(SOURCE_SESSION, "原会话", 7L);
        insertSession(OTHER_SESSION, "别人的会话", 8L);
        insertTurn(TURN_ONE, SOURCE_SESSION, EXECUTION_ONE, ChatTurnStatus.COMPLETED, 10L, 20L, 30L);
        insertTurn(TURN_TWO, SOURCE_SESSION, EXECUTION_TWO, ChatTurnStatus.COMPLETED, 40L, 50L, 90L);
        insertTurn(TURN_AFTER_BRANCH, SOURCE_SESSION, EXECUTION_AFTER_BRANCH, ChatTurnStatus.RUNNING, null, null, null);
        insertTurn(OTHER_SESSION_TURN, OTHER_SESSION, 9000L, ChatTurnStatus.COMPLETED, 1L, 1L, 2L);
        insertTurnMessages();
        insertToolCall();
        insertFileRecord();
    }

    @AfterEach
    void tearDown() throws Exception {
        database.shutdown();
        deleteQuietly(dataDirectory);
    }

    @Test
    @DisplayName("分叉复制分叉点及之前的历史，主键与外键全部重建")
    void branchesHistoryWithRebuiltIdentifiers() {
        SessionVO branch = branchService.branch(SOURCE_SESSION, TURN_TWO).getData();
        long branchSessionId = branch.getId();

        // 会话：独立根会话、名字带后缀、工作空间继承、不是草稿
        Session copiedSession = sessionRepository.findById(branchSessionId).orElseThrow();
        assertEquals(Session.ROOT_SESSION_ID, copiedSession.getRootSessionId());
        assertEquals("原会话（分叉）", copiedSession.getName());
        assertFalse(copiedSession.isNameAuto());
        assertEquals(7L, copiedSession.getWorkspaceId());
        assertNull(copiedSession.getDraftKey());

        // 轮次：只含分叉点及之前，执行不复制，来源轮次记下来
        List<ChatTurn> copiedTurns = turnRepository.findUpTo(branchSessionId, Long.MAX_VALUE);
        assertEquals(List.of(TURN_ONE, TURN_TWO),
                copiedTurns.stream().map(ChatTurn::getBranchSourceTurnId).toList());
        for (ChatTurn turn : copiedTurns) {
            assertEquals(branchSessionId, turn.getSessionId());
            assertNull(turn.getExecutionId(), "执行不随分叉复制（execution_id 上有唯一索引）");
            assertNull(turn.getCommandId());
        }
        assertEquals(30L, copiedTurns.getFirst().getTotalTokenCount());
        // 源轮次的执行归属没有被抢走：唯一索引下同一执行仍然只挂一行
        assertEquals(SOURCE_SESSION, turnRepository.findByExecutionId(EXECUTION_TWO).orElseThrow().getSessionId());

        // 消息：整组复制，turn_id 指向新轮次，工具调用 id 换新且 AI 行与 TOOL 行对得上
        List<Long> copiedTurnIds = copiedTurns.stream().map(ChatTurn::getId).toList();
        List<SessionMessage> copiedMessages = messageRepository.findByTurnIds(branchSessionId, copiedTurnIds);
        assertEquals(List.of(SessionMessageType.USER, SessionMessageType.AI, SessionMessageType.TOOL,
                        SessionMessageType.USER),
                copiedMessages.stream().map(SessionMessage::getType).toList());
        assertTrue(copiedTurnIds.containsAll(copiedMessages.stream().map(SessionMessage::getTurnId).toList()));

        SessionMessage copiedAi = copiedMessages.stream()
                .filter(message -> message.getType() == SessionMessageType.AI).findFirst().orElseThrow();
        SessionMessage copiedTool = copiedMessages.stream()
                .filter(message -> message.getType() == SessionMessageType.TOOL).findFirst().orElseThrow();
        String newToolCallId = firstToolCallId(copiedAi.getText());
        assertNotNull(newToolCallId);
        assertFalse("call_a".equals(newToolCallId), "工具调用 id 必须换新值，否则撞主键");
        assertEquals(newToolCallId, copiedTool.getText());
        assertFalse(copiedAi.getText().contains("\"call_a\""));

        // 工具卡片：新会话、新 call id、锚点指向复制出来的消息、不带执行
        List<ToolCall> copiedCalls = toolCallRepository.listByConversationId(branchSessionId);
        assertEquals(1, copiedCalls.size());
        ToolCall copiedCall = copiedCalls.getFirst();
        assertEquals(newToolCallId, copiedCall.getId());
        assertEquals(copiedAi.getId(), copiedCall.getSessionMessageId());
        assertNull(copiedCall.getExecutionId());
        assertEquals("read_file", copiedCall.getToolName());
        assertEquals(ToolCallStatus.COMPLETED, copiedCall.getStatus());

        // 文件编辑记录：diff 复制、基线不复制、归属键按轮次
        ChatTurn copiedTurnOne = copiedTurns.getFirst();
        List<FileRecord> copiedRecords = fileRecordStore.listByTurn(
                BranchFileRecordScope.executionKey(copiedTurnOne.getId()), copiedTurnOne.getId());
        assertEquals(1, copiedRecords.size());
        FileRecord copiedRecord = copiedRecords.getFirst();
        assertEquals("-old\n+new", copiedRecord.diff());
        assertNull(copiedRecord.baseline());
        assertEquals("a.txt", copiedRecord.filePath());
        assertTrue(copiedRecord.segmentStart());

        // 模型上下文：取分叉点检查点里的消息，不是父会话的当前上下文
        List<Message> copiedContext = modelContextService.find(branchSessionId).orElseThrow();
        assertEquals(2, copiedContext.size());
        assertEquals("第二轮提问", copiedContext.getFirst().text());
    }

    @Test
    @DisplayName("分叉点属于别的会话时拒绝，不复制任何东西")
    void rejectsTurnFromAnotherSession() {
        ClientException failure = assertThrows(ClientException.class,
                () -> branchService.branch(SOURCE_SESSION, OTHER_SESSION_TURN));
        assertEquals("分叉轮次不属于该会话", failure.getMessage());
        assertEquals(2, sessionRepository.findAllIds().size());
    }

    @Test
    @DisplayName("会话仍有未结束的执行时拒绝分叉")
    void rejectsRunningExecution() {
        ExecutionLocator running = mock(ExecutionLocator.class);
        when(running.activeExecutionIds(SOURCE_SESSION)).thenReturn(List.of("e-1"));
        SessionBranchValidator guarded = new SessionBranchValidator(aggregate, running);

        ClientException failure = assertThrows(ClientException.class,
                () -> branchService(guarded).branch(SOURCE_SESSION, TURN_TWO));
        assertEquals("会话仍有未结束的执行，请先停止或恢复后再分叉", failure.getMessage());
        assertEquals(2, sessionRepository.findAllIds().size());
    }

    @Test
    @DisplayName("未终结的轮次在副本里落成已取消，不冒充可恢复")
    void copiesUnfinishedTurnAsCancelled() {
        SessionVO branch = branchService.branch(SOURCE_SESSION, TURN_AFTER_BRANCH).getData();

        List<ChatTurn> copiedTurns = turnRepository.findUpTo(branch.getId(), Long.MAX_VALUE);
        assertEquals(3, copiedTurns.size());
        ChatTurn lastCopied = copiedTurns.getLast();
        assertEquals(TURN_AFTER_BRANCH, lastCopied.getBranchSourceTurnId());
        assertEquals(ChatTurnStatus.CANCELLED, lastCopied.getStatus());
        assertNotNull(lastCopied.getCompletedAt());
    }

    private SessionBranchServiceImpl branchService(SessionBranchValidator branchValidator) {
        SessionBranchHistoryReader reader = new SessionBranchHistoryReader(new ChatTurnServiceImpl(turnRepository),
                messageRepository, toolCallRepository, fileRecordStore, executionRepository,
                new TurnViewAssembler(json, mock(ToolBlockStatusResolver.class)));
        SessionBranchAssembler assembler = new SessionBranchAssembler(json);
        SessionBranchWriter writer = new SessionBranchWriter(sessionRepository, turnRepository, messageRepository,
                toolCallRepository, fileRecordStore, modelContextService);
        SessionService sessionService = mock(SessionService.class);
        when(sessionService.findById(anyLong()))
                .thenAnswer(invocation -> Result.success(SessionVO.builder()
                        .id(invocation.getArgument(0)).build()));
        return new SessionBranchServiceImpl(branchValidator, reader, assembler, writer, sessionService);
    }

    private void insertSession(long id, String name, long workspaceId) {
        sessionRepository.saveAndReturnId(Session.builder()
                .id(id)
                .rootSessionId(Session.ROOT_SESSION_ID)
                .name(name)
                .workspaceId(workspaceId)
                .createTime(Instant.now())
                .build());
    }

    private void insertTurn(long id, long sessionId, long executionId, ChatTurnStatus status,
                            Long inputTokens, Long outputTokens, Long totalTokens) {
        turnRepository.save(ChatTurn.builder()
                .id(id)
                .sessionId(sessionId)
                .executionId(executionId)
                .status(status)
                .modelName("gpt-4o")
                .modelProvider("openai")
                .inputTokenCount(inputTokens)
                .outputTokenCount(outputTokens)
                .totalTokenCount(totalTokens)
                .startedAt(Instant.now())
                .completedAt(status.isTerminal() ? Instant.now() : null)
                .createdAt(Instant.now())
                .build(), sessionId);
    }

    private void insertTurnMessages() {
        messageRepository.appendAll(SOURCE_SESSION, SOURCE_SESSION, List.of(
                message(TURN_ONE, SessionMessageType.USER, "第一轮提问"),
                message(TURN_ONE, SessionMessageType.AI, """
                        {"text":"我来读文件","thinking":null,"toolCalls":[
                        {"id":"call_a","name":"read_file","requestIndex":0,"arguments":"{}"}],
                        "attributes":{},"images":[],"type":"AI"}"""),
                message(TURN_ONE, SessionMessageType.TOOL, "call_a"),
                message(TURN_TWO, SessionMessageType.USER, "第二轮提问"),
                message(TURN_AFTER_BRANCH, SessionMessageType.USER, "分叉点之后的提问")));
    }

    private SessionMessage message(long turnId, SessionMessageType type, String text) {
        return SessionMessage.builder()
                .id(IdUtil.getSnowflakeNextId())
                .sessionId(SOURCE_SESSION)
                .turnId(turnId)
                .type(type)
                .text(text)
                .createTime(Instant.now())
                .build();
    }

    private void insertToolCall() {
        long aiMessageId = messageRepository.findByTurnIds(SOURCE_SESSION, List.of(TURN_ONE)).stream()
                .filter(message -> message.getType() == SessionMessageType.AI)
                .findFirst().orElseThrow().getId();
        toolCallRepository.save(ToolCall.builder()
                .id("call_a")
                .conversationId(SOURCE_SESSION)
                .sessionMessageId(aiMessageId)
                .executionId(EXECUTION_ONE)
                .toolName("read_file")
                .type(ToolCallType.EXECUTE)
                .status(ToolCallStatus.COMPLETED)
                .rawOutput("{\"outcome\":\"ok\"}")
                .createdAt(Instant.now())
                .build());
    }

    private void insertFileRecord() {
        fileRecordStore.put(FileRecord.builder()
                .executionId(String.valueOf(EXECUTION_ONE))
                .turnId(String.valueOf(TURN_ONE))
                .filePath("a.txt")
                .baseline("old")
                .diff("-old\n+new")
                .plusLines(1)
                .minusLines(1)
                .createAt(Instant.now())
                .contentDigest("digest-1")
                .segmentStart(true)
                .build());
    }

    /** 分叉点那次执行的检查点：两条消息，用来验证上下文取自检查点而不是父会话。 */
    private Execution checkpointWith(List<Message> messages) {
        Execution execution = mock(Execution.class);
        when(execution.getMessages()).thenReturn(messages);
        return execution;
    }

    private String firstToolCallId(String aiText) {
        try {
            JsonNode root = json.readTree(aiText);
            return root.path("toolCalls").path(0).path("id").asText(null);
        } catch (Exception failure) {
            throw new IllegalStateException("AI 行正文不是合法 JSON: " + aiText, failure);
        }
    }

    private static void deleteQuietly(Path directory) throws Exception {
        if (directory == null || !Files.exists(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
