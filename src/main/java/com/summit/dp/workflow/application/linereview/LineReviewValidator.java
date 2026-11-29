package com.summit.dp.workflow.application.linereview;

import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.exception.AccessDeniedException;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.shared.vo.WorkspaceVO;
import com.summit.dp.workflow.api.request.LineReviewRequest;
import com.summit.dp.workspace.application.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 行评论的唯一前置校验入口。
 *
 * <p>校验只做两件事：把客户端给的「会话 + 路径 + 行区间」落成服务端可核对的事实，
 * 以及在它不可能成立时给出能直接展示的拒绝理由。校验完的产物里不再有任何客户端原文
 * （行内容已换成磁盘上的当前行）。</p>
 *
 * <p>顺序是先解析目录再解析文件：路径的合法性依附于会话工作目录，顺序反了会把
 * 「没有工作目录」误报成「文件不存在」。</p>
 */
@Component
public class LineReviewValidator {

    /** 一次送审的评论条数上限：再多就不是「几行有问题」，而该让 agent 通读整个文件了。 */
    private static final int MAX_COMMENTS = 50;

    /** 单条评论覆盖的行数上限：一条评论摊开成几千行，模型要在里面找重点，等于没给锚点。 */
    private static final int MAX_COMMENT_LINES = 200;

    /** 单条评论长度上限，按 codePoint 计 —— 与输入框正文上限同一个计数口径。 */
    private static final int MAX_COMMENT_CHARS = 2000;

    private final SessionService sessions;
    private final WorkspaceService workspaces;
    private final SourceLineReader sourceLines;

    public LineReviewValidator(SessionService sessions, WorkspaceService workspaces,
                               SourceLineReader sourceLines) {
        this.sessions = sessions;
        this.workspaces = workspaces;
        this.sourceLines = sourceLines;
    }

    public ValidatedLineReview validate(LineReviewRequest request) {
        if (request == null || request.sessionId() == null) {
            throw new ClientException("缺少会话标识");
        }
        Path file = sourceLines.resolve(workDirOf(request.sessionId()), request.path());
        List<String> lines = sourceLines.readLines(file);
        return new ValidatedLineReview(request.sessionId(), file.toString(), comments(request.comments(), lines));
    }

    /** 会话 → 工作空间 → 工作目录；任何一环断了都没有可锚定的代码位置。 */
    private String workDirOf(long sessionId) {
        SessionVO session = sessions.findById(sessionId).getData();
        if (session == null) {
            throw new AccessDeniedException("会话不存在: " + sessionId);
        }
        if (session.getWorkspaceId() == null) {
            throw new ClientException("该会话没有绑定工作目录，无法定位代码");
        }
        WorkspaceVO workspace = workspaces.findById(session.getWorkspaceId()).getData();
        if (workspace == null || workspace.workDir() == null || workspace.workDir().isBlank()) {
            throw new ClientException("工作目录不存在，无法定位代码");
        }
        return workspace.workDir();
    }

    /** 行区间去重后按起始行升序落定：同一段写了两条评论，后写的覆盖先写的，粒度就是一段一条。 */
    private static List<ValidatedLineReview.ResolvedComment> comments(
            List<LineReviewRequest.LineComment> raw, List<String> lines) {
        if (raw == null || raw.isEmpty()) {
            throw new ClientException("至少要有一条行评论");
        }
        if (raw.size() > MAX_COMMENTS) {
            throw new ClientException("一次最多提交 " + MAX_COMMENTS + " 条行评论");
        }
        Map<String, ValidatedLineReview.ResolvedComment> byRange = new LinkedHashMap<>();
        for (LineReviewRequest.LineComment comment : raw) {
            int start = requireStart(comment, lines.size());
            int end = requireEnd(comment, start, lines.size());
            byRange.put(start + "-" + end, new ValidatedLineReview.ResolvedComment(
                    start, end, lines.subList(start - 1, end), requireText(comment)));
        }
        return byRange.values().stream()
                .sorted(Comparator.comparingInt(ValidatedLineReview.ResolvedComment::start)
                        .thenComparingInt(ValidatedLineReview.ResolvedComment::end))
                .toList();
    }

    private static int requireStart(LineReviewRequest.LineComment comment, int lineCount) {
        Integer start = comment == null ? null : comment.start();
        if (start == null || start < 1) {
            throw new ClientException("评论的起始行必须从 1 开始");
        }
        if (start > lineCount) {
            throw new ClientException("第 " + start + " 行超出文件范围（共 " + lineCount + " 行）");
        }
        return start;
    }

    /**
     * 结束行：缺省视为单行（{@code start == end}），否则必须落在起始行之后、文件范围之内。
     *
     * <p>区间顺序反了不做静默交换 —— 前端只可能在算错边界时送出来，纠正它等于替调用方
     * 掩盖一个它自己看不见的 bug。</p>
     */
    private static int requireEnd(LineReviewRequest.LineComment comment, int start, int lineCount) {
        Integer end = comment == null || comment.end() == null ? start : comment.end();
        if (end < start) {
            throw new ClientException("评论的结束行不能小于起始行（第 " + start + " 行）");
        }
        if (end > lineCount) {
            throw new ClientException("第 " + end + " 行超出文件范围（共 " + lineCount + " 行）");
        }
        if (end - start + 1 > MAX_COMMENT_LINES) {
            throw new ClientException("单条评论最多覆盖 " + MAX_COMMENT_LINES + " 行");
        }
        return end;
    }

    private static String requireText(LineReviewRequest.LineComment comment) {
        String text = comment == null || comment.comment() == null ? "" : comment.comment().trim();
        if (text.isEmpty()) {
            throw new ClientException("评论内容不能为空");
        }
        if (text.codePointCount(0, text.length()) > MAX_COMMENT_CHARS) {
            throw new ClientException("单条评论不能超过 " + MAX_COMMENT_CHARS + " 个字符");
        }
        return text;
    }
}
