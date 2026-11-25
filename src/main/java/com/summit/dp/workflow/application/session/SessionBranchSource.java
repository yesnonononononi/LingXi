package com.summit.dp.workflow.application.session;

import com.summit.core.conversation.message.Message;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;

import java.util.List;

/**
 * 会话分叉的「源材料」：分叉点及其之前的全部历史，只读不做修改。
 *
 * @param branchPoint     分叉点轮次（复制范围含它自己）
 * @param turns           该会话下不晚于分叉点的轮次，按主键升序
 * @param messages        这些轮次的对话行，按主键升序
 * @param toolCalls       这些轮次涉及的工具体（AI 行请求与 TOOL 行并集）
 * @param fileRecords     这些轮次的文件编辑记录，按写入顺序
 * @param contextMessages 分叉点执行检查点里的模型上下文；空表示该轮没有可用快照
 */
public record SessionBranchSource(ChatTurn branchPoint,
                                  List<ChatTurn> turns,
                                  List<SessionMessage> messages,
                                  List<ToolCall> toolCalls,
                                  List<FileRecord> fileRecords,
                                  List<Message> contextMessages) {
}
