package com.summit.dp.workflow.application.session;

import cn.hutool.core.util.IdUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.toolcall.domain.model.ToolCallKeys;
import com.summit.dp.toolcall.domain.model.ToolCallOutcome;
import com.summit.dp.toolcall.domain.model.ToolCallStatus;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.model.ChatTurnStatus;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.filerecord.BranchFileRecordScope;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;

/**
 * 把源历史组装成可以落库的副本。
 *
 * <p><b>为什么必须重建主键</b>：轮次、消息、工具卡片的主键都是全局唯一标识（雪花 / 模型下发的
 * call id），原样复制立刻撞主键。于是凡是「谁指向谁」的列都要跟着重映射，否则新会话里的
 * 工具卡片挂不到它那一条消息上、文件改动也归不到对应的轮次。</p>
 *
 * <p><b>为什么不复制执行</b>：{@code chat_turn.execution_id} 上有唯一索引，同一执行只能挂一个
 * 轮次。副本一律不带执行（{@code null}），文件编辑记录改用轮次派生的归属键
 * （见 {@link BranchFileRecordScope}）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionBranchAssembler {

    /** 复制后的会话名后缀：用户要一眼看出这是一条分叉出来的线。 */
    private static final String NAME_SUFFIX = "（分叉）";

    private final ObjectMapper json;

    public SessionBranchCopies assemble(Session source, SessionBranchSource origin) {
        long branchSessionId = IdUtil.getSnowflakeNextId();
        Map<Long, Long> turnIds = remapTurnIds(origin.turns());
        Map<Long, Long> messageIds = remapMessageIds(origin.messages());
        Map<String, String> toolCallIds = remapToolCallIds(origin.toolCalls());

        List<ChatTurn> turns = copyTurns(origin.turns(), turnIds, branchSessionId);
        List<SessionMessage> messages = copyMessages(origin.messages(), messageIds, turnIds, toolCallIds, branchSessionId);
        List<ToolCall> toolCalls = copyToolCalls(origin.toolCalls(), messageIds, toolCallIds, branchSessionId);
        List<FileRecord> fileRecords = copyFileRecords(origin.fileRecords(), turnIds);
        log.info("组装分叉副本: sourceSessionId={}, branchSessionId={}, branchPointTurnId={}, turns={}, messages={}",
                source.getId(), branchSessionId, origin.branchPoint().getId(), turns.size(), messages.size());
        return new SessionBranchCopies(buildSession(source, branchSessionId), turns, messages, toolCalls, fileRecords);
    }

    private Session buildSession(Session source, long branchSessionId) {
        return Session.builder()
                .id(branchSessionId)
                // 分叉出的是独立根会话：它不属于原子代理委派树，删源会话也不该连带删它。
                .rootSessionId(Session.ROOT_SESSION_ID)
                .name(branchName(source.getName()))
                // 名字由分叉语义决定，后续首条消息不再按提问内容覆盖。
                .nameAuto(false)
                .workspaceId(source.getWorkspaceId())
                .teamId(source.getTeamId())
                // 分叉拿到的是源会话当时那一份执行绑定：身份、档位与发送意图逐列复制，
                // 只读审阅不可落到会话列，归一为默认档。
                .executorAgentId(source.getExecutorAgentId())
                .permissionMode(AgentPermissionMode.selectableOrDefault(source.getPermissionMode()))
                .submitMode(source.getSubmitMode())
                // 侧栏分叉标识只认这一位，不靠名字后缀（用户改名后后缀就没了）。
                .branchSourceSessionId(source.getId())
                .createTime(Instant.now())
                .build();
    }

    /** 源名 + 后缀，按会话名长度上限截断（超长名字会让落库失败）。 */
    private String branchName(String sourceName) {
        String base = sourceName == null || sourceName.isBlank() ? "会话" : sourceName;
        String candidate = base + NAME_SUFFIX;
        if (candidate.length() <= Session.MAX_SESSION_NAME_LENGTH) {
            return candidate;
        }
        int keep = Math.max(0, Session.MAX_SESSION_NAME_LENGTH - NAME_SUFFIX.length());
        return base.substring(0, Math.min(keep, base.length())) + NAME_SUFFIX;
    }

    private Map<Long, Long> remapTurnIds(List<ChatTurn> turns) {
        Map<Long, Long> ids = new HashMap<>();
        for (ChatTurn turn : turns) {
            ids.put(turn.getId(), IdUtil.getSnowflakeNextId());
        }
        return ids;
    }

    private Map<Long, Long> remapMessageIds(List<SessionMessage> messages) {
        Map<Long, Long> ids = new HashMap<>();
        for (SessionMessage message : messages) {
            ids.put(message.getId(), IdUtil.getSnowflakeNextId());
        }
        return ids;
    }

    /** 工具卡片的 id 是模型下发的 call id，复制后必须换新值（主键全局唯一）。 */
    private Map<String, String> remapToolCallIds(List<ToolCall> toolCalls) {
        Map<String, String> ids = new HashMap<>();
        for (ToolCall toolCall : toolCalls) {
            ids.put(toolCall.getId(), "call_" + IdUtil.getSnowflakeNextId());
        }
        return ids;
    }

    private List<ChatTurn> copyTurns(List<ChatTurn> source, Map<Long, Long> turnIds, long branchSessionId) {
        List<ChatTurn> copies = new ArrayList<>(source.size());
        for (ChatTurn turn : source) {
            ChatTurnStatus status = turn.getStatus();
            boolean terminal = status != null && status.isTerminal();
            copies.add(ChatTurn.builder()
                    .id(turnIds.get(turn.getId()))
                    .sessionId(branchSessionId)
                    .parentTurnId(turn.getParentTurnId() == null ? null : turnIds.get(turn.getParentTurnId()))
                    // 执行不随分叉复制：唯一索引不允许一个执行挂两个轮次。
                    .executionId(null)
                    // 分叉不继承执行，未终结的轮次在副本里只能是「已取消」，否则会冒充可恢复。
                    .status(terminal ? status : ChatTurnStatus.CANCELLED)
                    .modelName(turn.getModelName())
                    .modelProvider(turn.getModelProvider())
                    .reasoningEffort(turn.getReasoningEffort())
                    .submitMode(turn.getSubmitMode())
                    // 会话目标属于源会话，副本带着它会把别人的目标当成自己的。
                    .goalId(null)
                    .inputTokenCount(turn.getInputTokenCount())
                    .outputTokenCount(turn.getOutputTokenCount())
                    .totalTokenCount(turn.getTotalTokenCount())
                    .cacheTokens(turn.getCacheTokens())
                    .reasoningTokens(turn.getReasoningTokens())
                    .modelMillis(turn.getModelMillis())
                    .firstTokenMillis(turn.getFirstTokenMillis())
                    .generationMillis(turn.getGenerationMillis())
                    .modelRoundCount(turn.getModelRoundCount())
                    .startedAt(turn.getStartedAt())
                    .completedAt(terminal ? turn.getCompletedAt() : Instant.now())
                    .errorReason(turn.getErrorReason())
                    // 正文锚点随分叉原样带走：副本里消息的 responseId 不变，丢了锚点会让
                    // 「提醒轮回复抢正文」的老毛病在分叉会话里复现。
                    .bodyAnchorResponseId(turn.getBodyAnchorResponseId())
                    .branchSourceTurnId(turn.getId())
                    .createdAt(turn.getCreatedAt())
                    .updatedAt(Instant.now())
                    .build());
        }
        return copies;
    }

    private List<SessionMessage> copyMessages(List<SessionMessage> source, Map<Long, Long> messageIds,
                                              Map<Long, Long> turnIds, Map<String, String> toolCallIds,
                                              long branchSessionId) {
        List<SessionMessage> copies = new ArrayList<>(source.size());
        for (SessionMessage message : source) {
            copies.add(SessionMessage.builder()
                    .id(messageIds.get(message.getId()))
                    .responseId(message.getResponseId())
                    .resumeRequestId(message.getResumeRequestId())
                    .sessionId(branchSessionId)
                    .turnId(message.getTurnId() == null ? null : turnIds.get(message.getTurnId()))
                    .type(message.getType())
                    .text(remapToolCallReferences(message, toolCallIds))
                    .attachments(message.getAttachments())
                    .createTime(message.getCreateTime())
                    .build());
        }
        return copies;
    }

    /**
     * 消息正文里的工具调用引用一并换新。
     *
     * <p>TOOL 行的正文就是 call id；AI 行的 {@code toolCalls[].id} 是模型下发的请求身份。
     * 不换的话，新会话装配工具块时按旧 id 找不到卡片，历史里所有工具都会退回「已开始」。</p>
     */
    private String remapToolCallReferences(SessionMessage message, Map<String, String> toolCallIds) {
        if (toolCallIds.isEmpty() || message.getType() == null) {
            return message.getText();
        }
        if (message.getType() == SessionMessageType.TOOL) {
            String id = message.getText() == null ? null : message.getText().trim();
            return id == null ? message.getText() : toolCallIds.getOrDefault(id, message.getText());
        }
        if (message.getType() != SessionMessageType.AI) {
            return message.getText();
        }
        return remapAiToolCalls(message.getText(), message.getId(), toolCallIds);
    }

    private String remapAiToolCalls(String text, Long messageId, Map<String, String> toolCallIds) {
        if (text == null || text.isBlank()) {
            return text;
        }
        JsonNode root;
        try {
            root = json.readTree(text);
        } catch (Exception failure) {
            // 正文坏掉属于数据损坏：历史已经读不出来了，这里再抛只会让整个分叉失败。
            log.warn("分叉时无法解析 AI 行正文，工具调用引用保持原样: messageId={}, error={}",
                    messageId, failure.toString());
            return text;
        }
        JsonNode requests = root.path("toolCalls");
        if (!requests.isArray()) {
            return text;
        }
        boolean changed = false;
        for (JsonNode request : requests) {
            if (!(request instanceof ObjectNode object)) {
                continue;
            }
            JsonNode idNode = object.get("id");
            if (idNode == null || idNode.isNull()) {
                continue;
            }
            String mapped = toolCallIds.get(idNode.asText());
            if (mapped != null) {
                object.put("id", mapped);
                changed = true;
            }
        }
        if (!changed) {
            return text;
        }
        try {
            return json.writeValueAsString(root);
        } catch (Exception failure) {
            throw new ClientException("分叉失败：AI 消息里的工具调用引用无法重写");
        }
    }

    private List<ToolCall> copyToolCalls(List<ToolCall> source, Map<Long, Long> messageIds,
                                        Map<String, String> toolCallIds, long branchSessionId) {
        List<ToolCall> copies = new ArrayList<>(source.size());
        for (ToolCall toolCall : source) {
            copies.add(ToolCall.builder()
                    .id(toolCallIds.get(toolCall.getId()))
                    .conversationId(branchSessionId)
                    .sessionMessageId(toolCall.getSessionMessageId() == null
                            ? null : messageIds.get(toolCall.getSessionMessageId()))
                    .executionId(null)
                    .toolName(toolCall.getToolName())
                    .type(toolCall.getType())
                    // 副本没有执行，历史里残留的 preparing/pending/in_progress 卡片再也无法推进，
                    // 原样留下就是永远转圈、点不动的僵尸卡片 —— 与「未终结轮次转已取消」同一口径。
                    .status(ToolCallStatus.COMPLETED)
                    .title(toolCall.getTitle())
                    .content(toolCall.getContent())
                    .rawInput(toolCall.getRawInput())
                    .rawOutput(this.resolveCopiedOutput(toolCall))
                    .metaData(toolCall.getMetaData())
                    .version(1L)
                    .createdAt(toolCall.getCreatedAt())
                    .updatedAt(toolCall.getUpdatedAt())
                    .build());
        }
        return copies;
    }

    /**
     * 被归一化成已取消的卡片补一份结论载荷（结论只认 {@code raw_output.outcome}），
     * 否则界面上只剩一张没有结论的空卡片。已收尾的卡片原样保留结论。
     */
    private String resolveCopiedOutput(ToolCall toolCall) {
        if (toolCall.getStatus() == ToolCallStatus.COMPLETED) {
            return toolCall.getRawOutput();
        }
        ObjectNode node = json.createObjectNode();
        node.put(ToolCallKeys.OUTCOME, ToolCallOutcome.CANCELLED.value());
        node.put(ToolCallKeys.REASON, "会话分叉：原轮次未结束，这张卡片仅保留历史");
        return node.toString();
    }

    /**
     * 文件编辑记录：行、差异与分段起点的基线正文一并复制，落入独立的 {@code branch-turn-<turnId>} 空间。
     *
     * <p>基线是重放统一差异、计算净改动行数与展示文件差异视图的必需起点；丢弃它会导致读侧把存量文件误判为
     * 「从空文件新建」，重放全部失败。预先分配记录标识后，基线写盘在事务外完成、事务内仅绑定路径，
     * 且与源会话的基线目录完全隔离。</p>
     */
    private List<FileRecord> copyFileRecords(List<FileRecord> source, Map<Long, Long> turnIds) {
        List<FileRecord> copies = new ArrayList<>(source.size());
        for (FileRecord record : source) {
            Long sourceTurnId = parseTurnId(record.turnId());
            Long branchTurnId = sourceTurnId == null ? null : turnIds.get(sourceTurnId);
            if (branchTurnId == null) {
                continue;
            }
            copies.add(FileRecord.builder()
                    .id(UUID.randomUUID().toString())
                    .executionId(BranchFileRecordScope.executionKey(branchTurnId))
                    .turnId(branchTurnId)
                    .version(null)
                    .filePath(record.filePath())
                    .baseline(record.baseline())
                    .diff(record.diff())
                    .plusLines(record.plusLines())
                    .minusLines(record.minusLines())
                    .createAt(record.createAt())
                    .contentDigest(record.contentDigest())
                    .segmentStart(record.segmentStart())
                    .rolledBackAt(record.rolledBackAt())
                    .build());
        }
        return copies;
    }

    private Long parseTurnId(Object rawTurnId) {
        if (rawTurnId == null) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(rawTurnId));
        } catch (NumberFormatException invalid) {
            return null;
        }
    }
}
