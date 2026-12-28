package com.summit.lx.workflow.application.session;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
import com.summit.lx.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.lx.session.InMemorySessionAttachmentStore;
import com.summit.lx.session.application.convert.ToolBlockStatusResolver;
import com.summit.lx.session.application.convert.TurnViewAssembler;
import com.summit.lx.session.application.port.SessionAttachmentStore;
import com.summit.lx.session.application.port.SessionExecutionGuard;
import com.summit.lx.session.application.port.SessionContextInflightStore;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionNodeDeletion;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.session.domain.model.MessageAttachment;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.session.infrastructure.context.LocalSessionContextFileStore;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionContextMapper;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.lx.session.infrastructure.persistence.repository.SessionContextRepositoryImpl;
import com.summit.lx.session.infrastructure.persistence.repository.SessionMessageRepositoryImpl;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.shared.support.ObjectProviderStub;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.shared.vo.block.TurnFileChangeVO;
import com.summit.lx.toolcall.application.service.CardAvailabilityPolicy;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallStatus;
import com.summit.lx.toolcall.domain.model.ToolCallType;
import com.summit.lx.toolcall.infrastructure.persistence.mapper.ToolCallMapper;
import com.summit.lx.toolcall.infrastructure.persistence.repository.ToolCallRepositoryImpl;
import com.summit.lx.turn.application.service.impl.ChatTurnServiceImpl;
import com.summit.lx.turn.domain.model.ChatTurn;
import com.summit.lx.turn.domain.model.ChatTurnStatus;
import com.summit.lx.turn.infrastructure.persistence.mapper.ChatTurnMapper;
import com.summit.lx.turn.infrastructure.persistence.repository.ChatTurnRepositoryImpl;
import com.summit.lx.workflow.application.filerecord.BranchFileRecordScope;
import com.summit.lx.workflow.application.filerecord.FileEditSceneScope;
import com.summit.lx.workflow.application.filerecord.TurnFileEditSummaryService;
import com.summit.lx.workflow.infrastructure.harness.LocalExecutionRepository;
import com.summit.lx.workflow.infrastructure.tools.file.edit.EditDiffer;
import com.summit.lx.workflow.infrastructure.tools.file.record.*;
import com.summit.lx.workflow.infrastructure.tools.file.record.persistence.FileRecordMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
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
    private static final long TURN_LAST = 1004L;
    private static final long OTHER_SESSION_TURN = 1000L;
    private static final long EXECUTION_ONE = 9001L;
    private static final long EXECUTION_TWO = 9002L;
    private static final long EXECUTION_AFTER_BRANCH = 9003L;
    private static final long EXECUTION_LAST = 9004L;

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
                new LocalSessionContextFileStore(dataDirectory.toString(), json),
                ObjectProviderStub.of(List.of()), mock(SessionContextInflightStore.class));

        executionRepository = mock(LocalExecutionRepository.class);
        // 检查点必须先建好再 stub：在 when(...) 的实参里再起一次 when 会触发 Mockito 的未完成 stub 保护。
        Execution branchPointCheckpoint = checkpointWith(List.of(
                UserMessageEntity.from("第二轮提问"),
                AiMessageEntity.builder().text("第二轮回答").build()));
        when(executionRepository.findById(String.valueOf(EXECUTION_TWO)))
                .thenReturn(Optional.of(branchPointCheckpoint));

        aggregate = new SessionAggregateService(sessionRepository, messageRepository, turnRepository,
                mock(SessionExecutionGuard.class), mock(SessionNodeDeletion.class),
                mock(ApplicationEventPublisher.class));
        validator = new SessionBranchValidator(aggregate, new ChatTurnServiceImpl(turnRepository),
                mock(com.summit.lx.session.application.service.SessionExternalAgentResolver.class));
        branchService = branchService(validator);

        insertSession(SOURCE_SESSION, "原会话", 7L);
        insertSession(OTHER_SESSION, "别人的会话", 8L);
        insertTurn(TURN_ONE, SOURCE_SESSION, EXECUTION_ONE, ChatTurnStatus.COMPLETED, 10L, 20L, 30L);
        insertTurn(TURN_TWO, SOURCE_SESSION, EXECUTION_TWO, ChatTurnStatus.COMPLETED, 40L, 50L, 90L);
        insertTurn(TURN_AFTER_BRANCH, SOURCE_SESSION, EXECUTION_AFTER_BRANCH, ChatTurnStatus.RUNNING, null, null, null);
        insertTurn(TURN_LAST, SOURCE_SESSION, EXECUTION_LAST, ChatTurnStatus.COMPLETED, 60L, 70L, 130L);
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
        assertEquals("/ws-7", copiedSession.getCwd());
        assertNull(copiedSession.getDraftKey());
        // 侧栏分叉标识的判据：写死来源会话，不靠名字后缀
        assertEquals(SOURCE_SESSION, copiedSession.getBranchSourceSessionId());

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

        // 文件编辑记录：diff 与基线正文一并复制到独立归属目录，清理源执行不影响分叉，按分叉轮次回收可清干净
        ChatTurn copiedTurnOne = copiedTurns.getFirst();
        List<FileRecord> copiedRecords = fileRecordStore.listByTurn(
                BranchFileRecordScope.executionKey(copiedTurnOne.getId()), copiedTurnOne.getId());
        assertEquals(1, copiedRecords.size());
        FileRecord copiedRecord = copiedRecords.getFirst();
        assertEquals("-old\n+new", copiedRecord.diff());
        assertEquals("old", copiedRecord.baseline());
        assertFalse(copiedRecord.baselineMissing());
        assertEquals("a.txt", copiedRecord.filePath());
        assertTrue(copiedRecord.segmentStart());
        assertNotNull(copiedRecord.rolledBackAt(), "分叉记录必须保留回滚标记");

        fileRecordStore.clearByExecutionId(String.valueOf(EXECUTION_ONE));
        List<FileRecord> afterSourceCleared = fileRecordStore.listByTurn(
                BranchFileRecordScope.executionKey(copiedTurnOne.getId()), copiedTurnOne.getId());
        assertEquals("old", afterSourceCleared.getFirst().baseline(), "源执行回收不能影响分叉记录的基线");

        // 删除分叉会话时，分叉轮次派生的文件记录与基线目录必须能一起被回收
        int deletedBranchRecords = fileRecordStore.deleteByBranchTurnIds(copiedTurnIds);
        assertEquals(1, deletedBranchRecords);
        assertTrue(fileRecordStore.listByTurn(
                BranchFileRecordScope.executionKey(copiedTurnOne.getId()), copiedTurnOne.getId()).isEmpty());
        assertFalse(Files.exists(dataDirectory.resolve("file-records")
                .resolve(BranchFileRecordScope.executionKey(copiedTurnOne.getId()))));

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
    @DisplayName("分叉点这一轮还没结束时拒绝，不复制半轮历史")
    void rejectsUnfinishedTurn() {
        ClientException failure = assertThrows(ClientException.class,
                () -> branchService.branch(SOURCE_SESSION, TURN_AFTER_BRANCH));
        assertEquals("这一轮还没有结束，等它完成后才能分叉", failure.getMessage());
        assertEquals(2, sessionRepository.findAllIds().size());
    }

    @Test
    @DisplayName("复制范围内残留的未终结轮次落成已取消，不冒充可恢复")
    void dirtyUnfinishedTurnCopiedAsCancelled() {
        // 分叉点本身已终结，但更早的一轮停在 RUNNING（异常中断没被投影成终态）：
        // 这种脏数据不能带进副本，否则新会话里会挂着一个永远补不上的「进行中」。
        SessionVO branch = branchService.branch(SOURCE_SESSION, TURN_LAST).getData();

        List<ChatTurn> copiedTurns = turnRepository.findUpTo(branch.getId(), Long.MAX_VALUE);
        ChatTurn dirty = copiedTurns.stream()
                .filter(turn -> turn.getBranchSourceTurnId() != null
                        && turn.getBranchSourceTurnId() == TURN_AFTER_BRANCH)
                .findFirst().orElseThrow();
        assertEquals(ChatTurnStatus.CANCELLED, dirty.getStatus());
        assertNotNull(dirty.getCompletedAt());
    }

    @Test
    @DisplayName("从最后一轮分叉取当前模型上下文，含 /compact 压缩结果")
    void lastTurnTakesCurrentModelContext() {
        // /compact 只重写 session_context，不回写旧执行检查点：检查点里的仍是压缩前的旧对话。
        modelContextService.replace(SOURCE_SESSION, List.of(UserMessageEntity.from("压缩后的对话摘要")));
        // 检查点先建好再 stub：在 when(...) 的实参里再起一次 when 会触发 Mockito 的未完成 stub 保护。
        Execution staleCheckpoint = checkpointWith(List.of(
                UserMessageEntity.from("压缩前的旧提问"),
                AiMessageEntity.builder().text("压缩前的旧回答").build()));
        when(executionRepository.findById(String.valueOf(EXECUTION_LAST)))
                .thenReturn(Optional.of(staleCheckpoint));

        SessionVO branch = branchService.branch(SOURCE_SESSION, TURN_LAST).getData();

        List<Message> copiedContext = modelContextService.find(branch.getId()).orElseThrow();
        assertEquals(1, copiedContext.size());
        assertEquals("压缩后的对话摘要", copiedContext.getFirst().text());
    }

    @Test
    @DisplayName("分叉点检查点文件已被回收时降级为空上下文，不让整个分叉失败")
    void missingCheckpointFileDegradesToEmptyContext() {
        when(executionRepository.findById(String.valueOf(EXECUTION_TWO)))
                .thenThrow(new IllegalStateException("执行检查点文件不存在: executionId=9002"));

        SessionVO branch = branchService.branch(SOURCE_SESSION, TURN_TWO).getData();

        // 触发过的历史仍然完整，只是新会话从零上下文起跑。
        assertEquals(2, turnRepository.findUpTo(branch.getId(), Long.MAX_VALUE).size());
        assertTrue(modelContextService.find(branch.getId()).isEmpty());
    }

    @Test
    @DisplayName("二次分叉：继承轮次的文件记录与上下文都不丢")
    void secondaryBranchKeepsFileRecordsAndContext() {
        SessionVO first = branchService.branch(SOURCE_SESSION, TURN_TWO).getData();
        List<ChatTurn> firstTurns = turnRepository.findUpTo(first.getId(), Long.MAX_VALUE);
        long branchLastTurnId = firstTurns.getLast().getId();

        SessionVO second = branchService.branch(first.getId(), branchLastTurnId).getData();

        // 文件记录：继承来的轮次没有执行，归属键必须走轮次派生，否则这里一条都读不到。
        List<ChatTurn> secondTurns = turnRepository.findUpTo(second.getId(), Long.MAX_VALUE);
        ChatTurn copiedFirst = secondTurns.getFirst();
        List<FileRecord> copiedRecords = fileRecordStore.listByTurn(
                BranchFileRecordScope.executionKey(copiedFirst.getId()), copiedFirst.getId());
        assertEquals(1, copiedRecords.size());
        assertEquals("-old\n+new", copiedRecords.getFirst().diff());
        assertEquals("old", copiedRecords.getFirst().baseline());

        // 上下文：分叉会话的最后一轮同样没有执行，只能从它自己的 session_context 取。
        List<Message> copiedContext = modelContextService.find(second.getId()).orElseThrow();
        assertEquals(2, copiedContext.size());
        assertEquals("第二轮提问", copiedContext.getFirst().text());
    }

    @Test
    @DisplayName("历史里残留的非终态工具卡片在副本里收口为已取消，不留僵尸卡片")
    void normalizesUnfinishedToolCalls() {
        SessionVO branch = branchService.branch(SOURCE_SESSION, TURN_LAST).getData();

        List<ToolCall> copiedCalls = toolCallRepository.listByConversationId(branch.getId());
        ToolCall copiedPending = copiedCalls.stream()
                .filter(call -> "edit_file".equals(call.getToolName()))
                .findFirst().orElseThrow();
        assertEquals(ToolCallStatus.COMPLETED, copiedPending.getStatus());
        assertTrue(copiedPending.getRawOutput().contains("CANCELLED"), copiedPending.getRawOutput());
        // 已经收尾的卡片保留原结论，不被改写
        ToolCall copiedDone = copiedCalls.stream()
                .filter(call -> "read_file".equals(call.getToolName()))
                .findFirst().orElseThrow();
        assertEquals("{\"outcome\":\"ok\"}", copiedDone.getRawOutput());
    }

    @Test
    @DisplayName("分叉后文件差异可正常重建且零 WARN 告警")
    void branchedTurnRebuildsNetFileChangesWithoutWarnings() throws Exception {
        EditDiffer differ = new EditDiffer();
        String before = "line1\nline2\n";
        String after = "line1\nline2\nline3\n";
        DiffResult diff = differ.diff("real.txt", before, after);
        fileRecordStore.put(FileRecord.builder()
                .executionId(String.valueOf(EXECUTION_TWO))
                .turnId(String.valueOf(TURN_TWO))
                .filePath("real.txt")
                .baseline(before)
                .diff(diff.unifiedDiff())
                .plusLines(diff.plusLines())
                .minusLines(diff.minusLines())
                .createAt(Instant.now())
                .contentDigest(ContentDigest.compute(after))
                .segmentStart(true)
                .build());

        SessionVO branch = branchService.branch(SOURCE_SESSION, TURN_TWO).getData();
        ChatTurn copiedTurnTwo = turnRepository.findUpTo(branch.getId(), Long.MAX_VALUE).getLast();
        TurnFileEditSummaryService summaryService = new TurnFileEditSummaryService(
                new DefaultFileRecordManager(fileRecordStore), turnRepository,
                mock(FileEditSceneScope.class), differ, path -> true);

        Logger logger = (Logger) LoggerFactory.getLogger(TurnFileEditSummaryService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        List<TurnFileChangeVO> changes;
        try {
            changes = summaryService.summarize(copiedTurnTwo.getId());
        } finally {
            logger.detachAppender(appender);
        }

        List<String> warns = appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
        assertEquals(List.of(), warns, "分叉保留基线后不能再触发差异重建失败告警");
        assertEquals(1, changes.size());
        TurnFileChangeVO change = changes.getFirst();
        assertEquals("real.txt", change.filePath());
        assertEquals(1, change.plusLines());
        assertEquals(0, change.minusLines());
        assertFalse(change.created());
        assertTrue(change.diffAvailable());
        assertTrue(summaryService.diffOf(change.executionId(), change.recordId()).unifiedDiff().contains("+line3"));
    }

    @Test
    @DisplayName("落库失败时回收事务外预写的分叉基线目录，不留孤儿文件")
    void failedWriteDiscardsStagedBranchBaselines() throws Exception {
        SessionBranchHistoryReader reader = new SessionBranchHistoryReader(new ChatTurnServiceImpl(turnRepository),
                messageRepository, toolCallRepository, fileRecordStore, executionRepository, modelContextService,
                new TurnViewAssembler(json, mock(ToolBlockStatusResolver.class)));
        SessionBranchWriter failingWriter = mock(SessionBranchWriter.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("模拟落库失败"))
                .when(failingWriter).write(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        SessionBranchServiceImpl failingService = new SessionBranchServiceImpl(validator, reader,
                new SessionBranchAssembler(json), failingWriter, modelContextService,
                mock(SessionService.class), fileRecordStore, mock(SessionAttachmentStore.class));

        assertThrows(IllegalStateException.class, () -> failingService.branch(SOURCE_SESSION, TURN_TWO));

        Path fileRecordsRoot = dataDirectory.resolve("file-records");
        List<Path> branchDirs;
        try (Stream<Path> entries = Files.list(fileRecordsRoot)) {
            branchDirs = entries.filter(p -> p.getFileName().toString().startsWith("branch-turn-")).toList();
        }
        assertEquals(List.of(), branchDirs, "落库失败后预写的分叉基线目录必须清理干净");
    }

    @Test
    @DisplayName("分叉会话时同步复制消息携带的图片与文件附件到新会话目录")
    void branchCopiesReferencedSessionAttachments() {
        InMemorySessionAttachmentStore attachmentStore = new InMemorySessionAttachmentStore();
        var storedImg = attachmentStore.store(SOURCE_SESSION,
                com.summit.lx.shared.utils.UploadRules.requireSupportedImage("image/png"),
                "shot.png", new byte[]{1, 2, 3});
        messageRepository.appendAll(SOURCE_SESSION, SOURCE_SESSION, List.of(
                SessionMessage.builder()
                        .id(IdUtil.getSnowflakeNextId())
                        .sessionId(SOURCE_SESSION)
                        .turnId(TURN_ONE)
                        .type(SessionMessageType.USER)
                        .text("{\"text\":\"附图\"}")
                        .attachments(List.of(MessageAttachment.fromStored(storedImg, null)))
                        .createTime(Instant.now())
                        .build()));

        SessionBranchServiceImpl service = branchService(validator, attachmentStore);
        Result<SessionVO> branched = service.branch(SOURCE_SESSION, TURN_TWO);

        long branchSessionId = branched.getData().getId();
        assertTrue(attachmentStore.has(branchSessionId, storedImg.id()),
                "分叉后新会话必须能独立读取继承下来的图片/文件附件");
    }

    @Test
    @DisplayName("外部 ACP 会话禁止中段分叉，末轮分叉走原生 session/fork")
    void externalSessionOnlyBranchesFromLatestTurnViaNativeFork() {
        com.summit.lx.session.application.service.SessionExternalAgentResolver resolver =
                mock(com.summit.lx.session.application.service.SessionExternalAgentResolver.class);
        com.summit.lx.acp.application.port.AcpClient acpClient =
                mock(com.summit.lx.acp.application.port.AcpClient.class);
        com.summit.lx.acp.domain.AcpRemoteSessionRepository remoteSessions =
                mock(com.summit.lx.acp.domain.AcpRemoteSessionRepository.class);
        com.summit.lx.acp.domain.AcpPeer peer = com.summit.lx.acp.domain.AcpPeer.builder()
                .peerKey("codex").name("Codex").command("npx").build();

        when(resolver.isExternalSession(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        when(resolver.resolveExternalPeer(org.mockito.ArgumentMatchers.any())).thenReturn(Optional.of(peer));
        when(acpClient.forkSession(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new com.summit.lx.acp.application.port.AcpClient.ForkOutcome("remote-forked", "/ws-7"));

        SessionBranchValidator externalValidator = new SessionBranchValidator(
                aggregate, new ChatTurnServiceImpl(turnRepository), resolver);
        SessionBranchServiceImpl service = branchService(externalValidator);
        service.configureExternalFork(resolver, acpClient, remoteSessions);

        // 中段轮次（TURN_TWO 不是最新轮 TURN_LAST）必须拒绝
        ClientException midRejected = assertThrows(ClientException.class,
                () -> service.branch(SOURCE_SESSION, TURN_TWO));
        assertEquals("外部 ACP 会话仅支持从最新一轮分叉", midRejected.getMessage());
        org.mockito.Mockito.verifyNoInteractions(acpClient);

        // 最新轮（TURN_LAST）调用原生 session/fork
        Result<SessionVO> forked = service.branch(SOURCE_SESSION, TURN_LAST);
        assertNotNull(forked.getData());
        org.mockito.Mockito.verify(acpClient).forkSession(org.mockito.ArgumentMatchers.argThat(cmd ->
                cmd.sourceSessionId() == SOURCE_SESSION
                        && cmd.targetSessionId() == forked.getData().getId()
                        && "codex".equals(cmd.peer().getPeerKey())));
    }

    private SessionBranchServiceImpl branchService(SessionBranchValidator branchValidator) {
        return branchService(branchValidator, mock(SessionAttachmentStore.class));
    }

    private SessionBranchServiceImpl branchService(SessionBranchValidator branchValidator,
                                                   SessionAttachmentStore attachmentStore) {
        SessionBranchHistoryReader reader = new SessionBranchHistoryReader(new ChatTurnServiceImpl(turnRepository),
                messageRepository, toolCallRepository, fileRecordStore, executionRepository, modelContextService,
                new TurnViewAssembler(json, mock(ToolBlockStatusResolver.class)));
        SessionBranchAssembler assembler = new SessionBranchAssembler(json);
        SessionBranchWriter writer = new SessionBranchWriter(sessionRepository, turnRepository, messageRepository,
                toolCallRepository, fileRecordStore, modelContextService);
        SessionService sessionService = mock(SessionService.class);
        when(sessionService.findById(anyLong()))
                .thenAnswer(invocation -> Result.success(SessionVO.builder()
                        .id(invocation.getArgument(0)).build()));
        return new SessionBranchServiceImpl(branchValidator, reader, assembler, writer, modelContextService,
                sessionService, fileRecordStore, attachmentStore);
    }

    private void insertSession(long id, String name, long workspaceId) {
        sessionRepository.saveAndReturnId(Session.builder()
                .id(id)
                .rootSessionId(Session.ROOT_SESSION_ID)
                .name(name)
                .cwd("/ws-" + workspaceId)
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
                message(TURN_AFTER_BRANCH, SessionMessageType.USER, "分叉点之后的提问"),
                message(TURN_LAST, SessionMessageType.USER, "最后一轮提问"),
                message(TURN_LAST, SessionMessageType.AI, """
                        {"text":"我来写文件","thinking":null,"toolCalls":[
                        {"id":"call_pending","name":"edit_file","requestIndex":0,"arguments":"{}"}],
                        "attributes":{},"images":[],"type":"AI"}"""),
                message(TURN_LAST, SessionMessageType.TOOL, "call_pending")));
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
        insertUnfinishedToolCall();
    }

    /** 历史里残留的非终态卡片：正常路径早该收尾，落库却停在中途 —— 分叉必须把它收口。 */
    private void insertUnfinishedToolCall() {
        long aiMessageId = messageRepository.findByTurnIds(SOURCE_SESSION, List.of(TURN_LAST)).stream()
                .filter(message -> message.getType() == SessionMessageType.AI)
                .findFirst().orElseThrow().getId();
        toolCallRepository.save(ToolCall.builder()
                .id("call_pending")
                .conversationId(SOURCE_SESSION)
                .sessionMessageId(aiMessageId)
                .executionId(EXECUTION_LAST)
                .toolName("edit_file")
                .type(ToolCallType.EXECUTE)
                .status(ToolCallStatus.PREPARING)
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
                .rolledBackAt(Instant.now())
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
