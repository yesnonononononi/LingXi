package com.summit.dp.workflow.application.linereview;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.exception.AccessDeniedException;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.shared.vo.WorkspaceVO;
import com.summit.dp.workflow.api.request.LineReviewRequest;
import com.summit.dp.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 行评论的前置校验：会话、工作目录、路径越界、行号、评论内容各自独立成拒绝理由。 */
class LineReviewValidatorTest {

    private static final long SESSION_ID = 10L;
    private static final long WORKSPACE_ID = 20L;

    @TempDir
    Path workspaceDir;

    private final SessionService sessions = mock(SessionService.class);
    private final WorkspaceService workspaces = mock(WorkspaceService.class);
    private LineReviewValidator validator;
    private String fileName;

    @BeforeEach
    void setUp() throws IOException {
        this.boundSession(SESSION_ID, WORKSPACE_ID);
        this.boundWorkspace(WORKSPACE_ID, this.workspaceDir.toString());
        this.validator = new LineReviewValidator(this.sessions, this.workspaces, new SourceLineReader());
        Path file = Files.writeString(this.workspaceDir.resolve("Demo.java"),
                "class Demo {\n    void run() {}\n}\n");
        this.fileName = file.getFileName().toString();
    }

    @Test
    void resolvesLineRangesFromDiskAndKeepsOneCommentPerRange() {
        ValidatedLineReview review = this.validator.validate(new LineReviewRequest(SESSION_ID, this.fileName,
                List.of(new LineReviewRequest.LineComment(2, 3, "  这两行收尾不对  "),
                        new LineReviewRequest.LineComment(1, null, "类名要改"),
                        new LineReviewRequest.LineComment(1, 1, "类名要改，改成 Sample"))));

        assertEquals(2, review.comments().size(), "同一区间的两条评论必须合成一条");
        ValidatedLineReview.ResolvedComment single = review.comments().get(0);
        assertEquals(1, single.start());
        assertEquals(1, single.end(), "只给起始行时结束行取同一行");
        assertEquals("类名要改，改成 Sample", single.comment(), "后写的评论覆盖先写的");
        assertEquals(List.of("class Demo {"), single.code(), "行内容取磁盘真值");

        ValidatedLineReview.ResolvedComment range = review.comments().get(1);
        assertEquals(2, range.start());
        assertEquals(3, range.end());
        assertEquals(List.of("    void run() {}", "}"), range.code(), "区间内逐行原文必须完整");
        assertEquals("这两行收尾不对", range.comment(), "评论两端空白必须裁掉");
        assertTrue(Path.of(review.absolutePath()).isAbsolute());
    }

    @Test
    void rejectsLineBeyondEndOfFile() {
        ClientException failure = assertThrows(ClientException.class, () -> this.validator.validate(
                new LineReviewRequest(SESSION_ID, this.fileName,
                        List.of(new LineReviewRequest.LineComment(9, 9, "越界")))));
        assertTrue(failure.getMessage().contains("超出文件范围"), failure.getMessage());
    }

    @Test
    void rejectsRangeEndingBeyondEndOfFile() {
        ClientException failure = assertThrows(ClientException.class, () -> this.validator.validate(
                new LineReviewRequest(SESSION_ID, this.fileName,
                        List.of(new LineReviewRequest.LineComment(2, 9, "越界")))));
        assertTrue(failure.getMessage().contains("第 9 行超出文件范围"), failure.getMessage());
    }

    @Test
    void rejectsReversedAndOversizedRanges() throws IOException {
        ClientException reversed = assertThrows(ClientException.class, () -> this.validator.validate(
                new LineReviewRequest(SESSION_ID, this.fileName,
                        List.of(new LineReviewRequest.LineComment(3, 1, "顺序反了")))));
        assertTrue(reversed.getMessage().contains("不能小于起始行"), reversed.getMessage());

        // 上限判定要在文件范围内量才有意义：拿 3 行的夹具测 201 行，先撞的是「超出文件范围」。
        Path longFile = Files.writeString(this.workspaceDir.resolve("Long.java"),
                "x\n".repeat(300));
        ClientException tooLong = assertThrows(ClientException.class, () -> this.validator.validate(
                new LineReviewRequest(SESSION_ID, longFile.getFileName().toString(),
                        List.of(new LineReviewRequest.LineComment(1, 201, "太长")))));
        assertTrue(tooLong.getMessage().contains("最多覆盖 200 行"), tooLong.getMessage());
    }

    @Test
    void rejectsRelativePathEscapingWorkspace() {
        ClientException failure = assertThrows(ClientException.class, () -> this.validator.validate(
                new LineReviewRequest(SESSION_ID, "../outside.txt", List.of(new LineReviewRequest.LineComment(1, 1, "越界")))));
        assertTrue(failure.getMessage().contains("工作目录内的文件"), failure.getMessage());
    }

    @Test
    void rejectsEmptyAndOversizedCommentSets() {
        assertThrows(ClientException.class, () -> this.validator.validate(
                new LineReviewRequest(SESSION_ID, this.fileName, List.of())));

        List<LineReviewRequest.LineComment> tooMany = new ArrayList<>();
        for (int line = 1; line <= 51; line++) {
            tooMany.add(new LineReviewRequest.LineComment(1, 1, "第 " + line + " 条"));
        }
        ClientException failure = assertThrows(ClientException.class, () -> this.validator.validate(
                new LineReviewRequest(SESSION_ID, this.fileName, tooMany)));
        assertTrue(failure.getMessage().contains("最多提交"), failure.getMessage());
    }

    @Test
    void rejectsSessionWithoutWorkspace() {
        this.boundSession(31L, null);
        ClientException failure = assertThrows(ClientException.class, () -> this.validator.validate(
                new LineReviewRequest(31L, this.fileName, List.of(new LineReviewRequest.LineComment(1, 1, "评论")))));
        assertTrue(failure.getMessage().contains("没有绑定工作目录"), failure.getMessage());
    }

    @Test
    void rejectsMissingSession() {
        when(this.sessions.findById(99L)).thenReturn(Result.success(null));
        assertThrows(AccessDeniedException.class, () -> this.validator.validate(
                new LineReviewRequest(99L, this.fileName, List.of(new LineReviewRequest.LineComment(1, 1, "评论")))));
    }

    private void boundSession(long sessionId, Long workspaceId) {
        when(this.sessions.findById(sessionId)).thenReturn(
                Result.success(SessionVO.builder().id(sessionId).workspaceId(workspaceId).build()));
    }

    private void boundWorkspace(long workspaceId, String workDir) {
        when(this.workspaces.findById(workspaceId)).thenReturn(
                Result.success(new WorkspaceVO(workspaceId, "demo", workDir, workDir)));
    }
}
