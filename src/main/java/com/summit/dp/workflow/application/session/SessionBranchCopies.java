package com.summit.dp.workflow.application.session;

import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;

import java.util.List;

/**
 * 会话分叉的「成品」：主键与外键都已重建，可直接批量落库。
 *
 * <p>为什么不是边查边写：库内写入必须收在一个短事务里，而主键重映射（轮次 → 消息 → 工具卡片）
 * 需要在写入前全部算完；分开做会让「算到一半发现引用对不上」变成一次半成品落库。</p>
 */
public record SessionBranchCopies(Session session,
                                  List<ChatTurn> turns,
                                  List<SessionMessage> messages,
                                  List<ToolCall> toolCalls,
                                  List<FileRecord> fileRecords) {
}
