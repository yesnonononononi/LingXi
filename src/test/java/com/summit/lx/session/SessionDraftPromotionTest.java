package com.summit.lx.session;

import com.summit.core.agent.Image;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.execution.application.service.ExecutionQueryService;
import com.summit.lx.session.application.command.SessionCommand;
import com.summit.lx.session.application.port.SessionDraftStore;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionMessageQueryService;
import com.summit.lx.session.application.service.TurnViewService;
import com.summit.lx.session.application.service.impl.SessionServiceImpl;
import com.summit.lx.session.domain.model.SessionNameRules;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.turn.application.convert.ChatTurnConverter;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RequestPreparerTestSupport;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 草稿会话转正的 H2 真库回归：首条消息之后 {@code draftKey} **必须**是 NULL。
 *
 * <p>守护的是 P0 缺陷「草稿标记永久清不掉」：清标记曾与改名绑在同一个条件里，
 * 于是「用户改过名」与「纯图片提问」两条路径都会把 {@code draftKey} 留在库里，
 * 同一工作空间再点「新会话」就永远拿回那条已经聊过的会话。</p>
 *
 * <p>所以每个场景都同时断言两件事：会话行的 {@code draftKey} 已清、以及
 * <b>再调一次 {@code ensureDraft} 拿到的是新会话</b> —— 后者才是这个缺陷真正的验收标准。</p>
 */
class SessionDraftPromotionTest {

    private static final String EXECUTION_ID = "900001";
    private static final long TURN_ID = 777L;
    private static final String DEFAULT_NAME = "新会话";
    /** 长于命名上限的提问：用来验证「按上限的 code point 截断」。 */
    private static final String LONG_INPUT =
            "帮我把这个模块的草稿标记彻底清掉并且补上回归用例同时确认改名之后草稿键是否被清空以及标题截断的边界是否严格按码点计算而不是按字符计算";
    /** 上面这句的前 {@link SessionNameRules#NAME_MAX_CODE_POINTS} 个 code point。 */
    private static final String LONG_INPUT_HEAD = firstCodePoints(LONG_INPUT, SessionNameRules.NAME_MAX_CODE_POINTS);

    @TempDir
    Path workspaceRoot;
    private String workspaceId;
    private String draftKey;
    private H2TestDatabase database;
    private SessionMapper sessionMapper;
    private SessionServiceImpl sessions;
    private RequestPreparer preparer;
    private ChatTurnService turns;

    @BeforeEach
    void setup() throws Exception {
        workspaceId = createWorkspace("ws-21");
        draftKey = com.summit.lx.workspace.application.policy.WorkspaceDirResolver.draftKeyForDir(workspaceId);
        database = H2TestDatabase.create("SessionDraftPromotionTest");
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(database.sessionFactory(SessionMapper.class));
        sessionMapper = sql.getMapper(SessionMapper.class);

        SessionRepositoryImpl repository = new SessionRepositoryImpl(sessionMapper);
        SessionAggregateService aggregate = new SessionAggregateService(repository, null, null, null, null,
                mock(ApplicationEventPublisher.class));
        ExecutionQueryService executions = mock(ExecutionQueryService.class);
        when(executions.latestStatesBySession(any())).thenReturn(Map.of());
        sessions = new SessionServiceImpl(aggregate, repository,
                mock(SessionMessageQueryService.class), executions, mock(TeamService.class),
                RequestPreparerTestSupport.defaultAgentRepository(), mock(ChatTurnService.class),
                new ChatTurnConverter(), mock(TurnViewService.class),
                mock(com.summit.lx.session.application.service.SessionExternalAgentResolver.class));

        turns = mock(ChatTurnService.class);
        when(turns.acceptTurn(anyLong(), anyLong(), any(), anyLong(), any(), any(), any())).thenReturn(TURN_ID);
        preparer = RequestPreparerTestSupport.builder()
                .sessionService(sessions)
                .sessionRepository(repository)
                .chatTurnService(turns)
                .sessionDraftStore(mock(SessionDraftStore.class))
                .build();
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    /** 宿主目录必须是后端视角的绝对路径且真实存在：写死的 /tmp 在 Windows 上不算绝对路径。 */
    private String createWorkspace(String name) {
        try {
            return Files.createDirectories(workspaceRoot.resolve(name)).toRealPath().toString();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    @Test
    @DisplayName("带文字的首条消息：按提问前 50 个 code point 改名，draftKey 清空")
    void firstMessageWithTextRenamesDraftAndClearsKey() {
        long sessionId = newDraft();

        preparer.commitUserMessage(context(sessionId, LONG_INPUT));

        SessionPO row = sessionMapper.selectById(sessionId);
        assertEquals(SessionNameRules.NAME_MAX_CODE_POINTS,
                LONG_INPUT_HEAD.codePointCount(0, LONG_INPUT_HEAD.length()), "夹具头部应正好取满命名上限");
        assertTrue(LONG_INPUT.codePointCount(0, LONG_INPUT.length()) > SessionNameRules.NAME_MAX_CODE_POINTS,
                "夹具提问必须长于截断长度");
        assertEquals(LONG_INPUT_HEAD, row.getName());
        assertNull(row.getDraftKey(), "首条消息落库后草稿键必须清空");
        assertTrue(row.getNameAuto(), "自动改名不改 name_auto");
    }

    @Test
    @DisplayName("用户改过名：保留用户名字，但 draftKey 必须清空（缺陷场景 A）")
    void renamedDraftStillReleasesKeyOnFirstMessage() {
        long sessionId = newDraft();
        sessions.update(new SessionCommand(sessionId, "研究项目"));
        assertEquals("研究项目", sessionMapper.selectById(sessionId).getName());

        preparer.commitUserMessage(context(sessionId, LONG_INPUT));

        SessionPO row = sessionMapper.selectById(sessionId);
        assertEquals("研究项目", row.getName(), "用户显式改名不得被首条消息覆盖");
        assertNull(row.getDraftKey(), "即便不改名，首条消息也必须把草稿键清掉");

        long nextDraftId = newDraft();
        assertNotEquals(sessionId, nextDraftId, "同一工作空间的「新会话」必须是另一条会话");
        assertEquals(draftKey, sessionMapper.selectById(nextDraftId).getDraftKey());
    }

    @Test
    @DisplayName("纯图片提问（无正文）：按图片张数命名，draftKey 必须清空（缺陷场景 B）")
    void imageOnlyFirstMessageStillReleasesKey() {
        long singleImage = newDraft();

        preparer.commitUserMessage(context(singleImage, "", 1));

        SessionPO row = sessionMapper.selectById(singleImage);
        assertEquals("[图片]", row.getName(), "纯图片也要能起名，否则侧栏攒一堆同名「新会话」分不清");
        assertNull(row.getDraftKey(), "纯图片提问同样意味着首条消息已落库，草稿键必须清掉");

        long multiImage = newDraft();
        assertNotEquals(singleImage, multiImage, "同一工作空间的「新会话」必须是另一条会话");

        preparer.commitUserMessage(context(multiImage, "", 3));

        assertEquals("[图片] x3", sessionMapper.selectById(multiImage).getName(), "多张图要带上张数");
        assertNull(sessionMapper.selectById(multiImage).getDraftKey());

        long nextDraftId = newDraft();
        assertNotEquals(multiImage, nextDraftId, "同一工作空间的「新会话」必须是另一条会话");
        assertEquals(draftKey, sessionMapper.selectById(nextDraftId).getDraftKey());
    }

    @Test
    @DisplayName("转正后再发消息：不再改名、也不重复动 draftKey（幂等）")
    void laterTurnsDoNotTouchName() {
        long sessionId = newDraft();
        preparer.commitUserMessage(context(sessionId, LONG_INPUT));
        String firstName = sessionMapper.selectById(sessionId).getName();

        preparer.commitUserMessage(context(sessionId, "第二轮提问内容完全不同的一段话"));

        assertEquals(firstName, sessionMapper.selectById(sessionId).getName(), "非首轮不得改名");
        assertNull(sessionMapper.selectById(sessionId).getDraftKey());
    }

    /** 取前 count 个 code point：与 {@link SessionNameRules} 同口径，避免在夹具里再写一份截断逻辑。 */
    private static String firstCodePoints(String text, int count) {
        if (text.codePointCount(0, text.length()) <= count) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, count));
    }

    /** 预建一个草稿会话，并断言它确实带着草稿键（夹具自检，避免用例在错的前提下变绿）。 */
    private long newDraft() {
        Long sessionId = sessions.ensureDraft(DEFAULT_NAME, workspaceId, null).getData().getId();
        assertEquals(draftKey, sessionMapper.selectById(sessionId).getDraftKey(), "预建的会话必须是草稿");
        return sessionId;
    }

    /** 组装一次受理所需的运行时上下文：只填 commitUserMessage 真正会读的字段。 */
    private RuntimeContext context(long sessionId, String userText) {
        return context(sessionId, userText, 0);
    }

    /** 同上，附带 N 张图片（纯图片提问的场景）。 */
    private RuntimeContext context(long sessionId, String userText, int imageCount) {
        List<Image> images = new ArrayList<>();
        for (int index = 0; index < imageCount; index++) {
            images.add(Image.from("Zm9v"));
        }
        return new RuntimeContext(
                ExecutionContext.root(sessionId, EXECUTION_ID, workspaceId, null, AgentPermissionMode.DEFAULT),
                new RuntimeContext.AgentSelection(null, null),
                RuntimeContext.SessionBinding.beforeAdmission(sessions.findById(sessionId).getData(), null),
                new RuntimeContext.RunProfile(null, false, AgentPermissionMode.DEFAULT, false),
                new RuntimeContext.ContextPayload(List.of(), UserMessageEntity.from(userText, images), null, List.of()));
    }
}
