package com.summit.lx.session.application.convert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.compact.ContextUsageMetric;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.ChatInputSchemaVO;
import com.summit.lx.shared.vo.MessageAttachmentVO;
import com.summit.lx.shared.vo.block.*;
import com.summit.lx.toolcall.application.convert.ToolArgumentVisibility;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallBlockView;
import com.summit.lx.toolcall.domain.model.ToolCallKeys;
import com.summit.lx.toolcall.domain.model.ToolCallStatus;
import com.summit.lx.turn.domain.model.ChatTurn;
import com.summit.lx.turn.domain.model.ChatTurnStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.util.*;

/**
 * 一轮的 Block 装配器：{@code session_message} + {@code chat_turn} + {@code tool_call}
 * → 块列表（**历史与实时共用同一实现**）。
 *
 * <p><b>为什么历史与实时必须共用</b>：两条链路各写一套装配，前端就得写两套对账逻辑 ——
 * 那正是本次要收掉的东西。凡是「这个块长什么样、什么顺序、什么状态」的判断，只能在这里有一份。</p>
 *
 * <p><b>纯计算</b>：本类不持有仓储、不发起查询（与 {@code SessionMessageViewAssembler} 同构）。
 * 工具行的内容以调用方批量装载好的 {@code toolCall} 字典为准，避免 N+1。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TurnViewAssembler {

    private final ObjectMapper objectMapper;
    private final ToolBlockStatusResolver toolBlockStatusResolver;

    /**
     * 装配一个轮次的块列表（<b>未锚定</b>口径：正文归属按「数值最大的模型响应」推断）。
     *
     * <p>仅用于轮次没有正文锚点的情形（老数据、无内部续跑注入的轮次）；
     * 读路径必须走带 {@code bodyAnchorResponseId} 的那个入口，否则提醒轮的回复会抢走正文位。</p>
     */
    public List<Block> assembleBlocks(Long turnId, List<SessionMessage> messages,
                                      Map<String, ToolCall> toolCalls, ChatTurnStatus turnStatus) {
        return assembleBlocks(turnId, messages, toolCalls, turnStatus, null);
    }

    /**
     * 装配一个轮次的块列表。
     *
     * @param turnId     目标轮次 ID
     * @param messages   该会话的消息（本方法只取 {@code turnId} 匹配的行）
     * @param toolCalls  本批消息涉及的 {@code tool_call} 行，按 {@code toolCallId} 建索引
     * @param turnStatus 本轮业务状态（决定终态；{@code null} 视为未知／未完成）
     * @param bodyAnchorResponseId 轮次已锁定的正文响应身份；{@code null} = 未锚定
     * @return 按响应身份与响应内位置排序的块列表；无内容返回空列表
     */
    public List<Block> assembleBlocks(Long turnId, List<SessionMessage> messages,
                                      Map<String, ToolCall> toolCalls, ChatTurnStatus turnStatus,
                                      String bodyAnchorResponseId) {
        if (turnId == null || messages == null || messages.isEmpty()) {
            return List.of();
        }
        // 「是否收尾响应」是本轮所有 AI 行的相对关系：先算出本轮最后一条模型响应的身份。
        String concludingResponseId = resolveConcludingResponseId(turnId, messages, bodyAnchorResponseId);
        boolean executionCompleted = turnStatus == ChatTurnStatus.COMPLETED;
        List<Block> blocks = new ArrayList<>();
        for (SessionMessage message : messages) {
            if (turnId.equals(message.getTurnId()) && message.getType() == SessionMessageType.AI) {
                appendAiBlocks(blocks, message, toolCalls, concludingResponseId, executionCompleted);
            }
        }
        blocks.sort(BlockOrder::compare);
        return blocks;
    }

    /**
     * 求本轮「收尾响应」的身份：本轮所有 AI 行 {@code responseId} 中可解析为纯数字的最大值。
     *
     * <p><b>为什么按数值最大而非行序</b>：响应身份来自框架，是全局单调递增的大整数；
     * 行序受落库时序影响并不可靠。这里与 {@link BlockOrder#compare} 同口径（{@link BigInteger} 比较），
     * 保证「排序的末位」与「判定的收尾」是同一个。</p>
     *
     * <p><b>为什么要区分收尾</b>：根执行可能在「无工具调用的响应」之后因等待子任务而挂起
     * （框架 {@code LoopInterceptor.onBeforeComplete} 返回 {@code suspended}），
     * 挂起响应后面还会继续产出，不是正文。挂起后恢复并完成时，DB 里会有
     * {@code R1(无工具请求, 曾挂起)} 与 {@code R2(无工具请求, 收尾)} 两行，此时轮次已是
     * {@code COMPLETED} —— 只有靠「是否为该轮最后一条模型响应」才能把 {@code R1} 排除。</p>
     *
     * <p><b>锚点优先</b>：轮次若已锁定正文响应（{@code chat_turn.body_anchor_response_id}，
     * 由内部收尾类注入方写入，例如 wiki 沉淀轻提醒），就以它为准 —— 那条提醒续跑出的回复
     * responseId 更大，但它不是回答用户提问，不能再抢正文位；这些回复仍会作为过程文本下发。</p>
     *
     * <p>不可解析为纯数字的行<b>跳过</b>：非数字身份的拒绝由 {@link #appendAiBlocks} 现有的
     * {@link ClientException} 负责，本方法不越权抛异常。</p>
     *
     * @param bodyAnchorResponseId 轮次锁定的正文响应身份；{@code null}／空白表示未锚定
     */
    private String resolveConcludingResponseId(Long turnId, List<SessionMessage> messages,
                                               String bodyAnchorResponseId) {
        if (bodyAnchorResponseId != null && !bodyAnchorResponseId.isBlank()) {
            return bodyAnchorResponseId;
        }
        String concluding = null;
        BigInteger concludingValue = null;
        for (SessionMessage message : messages) {
            if (!turnId.equals(message.getTurnId()) || message.getType() != SessionMessageType.AI) {
                continue;
            }
            String responseId = message.getResponseId();
            if (responseId == null || !responseId.matches("[0-9]+")) {
                continue;
            }
            BigInteger value = new BigInteger(responseId);
            if (concludingValue == null || value.compareTo(concludingValue) > 0) {
                concludingValue = value;
                concluding = responseId;
            }
        }
        return concluding;
    }

    /**
     * 展开一条 AI 行：思考块 → 正文块 →（按框架请求位置）工具块。
     *
     * <p><b>工具块顺序取自框架的 {@code requestIndex}</b>，不是完成顺序 —— 完成顺序受并发调度
     * 影响，还原不出模型意图。工具结果则从批量装载的 {@code tool_call} 字典取。</p>
     *
     * @param concludingResponseId 本轮收尾响应的身份；{@code null} 表示无从判定（无收尾）
     * @param executionCompleted   本轮是否正常完成（{@code COMPLETED}）
     */
    private void appendAiBlocks(List<Block> blocks, SessionMessage aiRow, Map<String, ToolCall> toolCalls,
                                String concludingResponseId, boolean executionCompleted) {
        AiMessageEntity aiMessage = parse(aiRow.getText());
        String responseId = requireResponseId(aiRow.getResponseId());

        // 该 AI 行是否还有工具请求 —— 这既是 isBody 判据之一，也决定工具块是否展开。
        List<ToolCallRequest> requests = ToolRequests.of(aiMessage);

        String thinking = aiMessage == null ? null : aiMessage.getThinking();
        if (thinking != null && !thinking.isBlank()) {
            blocks.add(new ThinkingBlock(ThinkingBlock.identity(responseId), responseId,
                    BlockOrder.thinking(), BlockStatus.COMPLETE, thinking));
        }

        // 正文块：isBody 由「无真实工具请求 + 本轮收尾 + 轮次完成」三者共同判定（唯一规则见 BodyPlacement）。
        String text = aiMessage == null ? aiRow.getText() : aiMessage.text();
        List<String> imageUrls = aiMessage == null || aiMessage.getImages() == null ? List.of()
                : aiMessage.getImages().stream().map(image -> image.getUrl().toString()).toList();
        if ((text != null && !text.isBlank()) || !imageUrls.isEmpty()) {
            boolean isBody = BodyPlacement.resolve(requests, responseId.equals(concludingResponseId),
                    executionCompleted);
            blocks.add(new TextBlock(TextBlock.identity(responseId), responseId,
                    BlockOrder.text(), BlockStatus.COMPLETE, isBody, text == null ? "" : text, imageUrls));
        }

        for (ToolCallRequest request : requests) {
            if (request == null || request.id() == null || request.id().isBlank()) {
                continue;
            }
            ToolCall toolCall = toolCalls == null ? null : toolCalls.get(request.id());
            ToolFacts facts = ToolFacts.toFacts(toolCall, objectMapper);
            blocks.add(buildToolBlock(responseId, BlockOrder.tool(request.requestIndex()), request,
                    facts, facts != null && facts.externalAcp()));
        }
    }

    /**
     * 由框架工具事件的权威事实直接构造工具块（BLOCK_UPSERT 主路径）。
     *
     * <p><b>为什么不需要消息</b>：响应身份、请求位置、工具名与参数都由框架事件给出，
     * 工具状态与结果来自工具行只读投影。原先为了拿到「哪个响应请求了它」要读整轮消息并逐行解析
     * 完整 {@code AiMessageEntity}，现在这条路一次消息查询都不需要。</p>
     *
     * <p>字段映射复用 {@link #buildToolBlock}（唯一来源），不另写一份。</p>
     *
     * @param facts    事件事实；{@code toolCallId} 为空视为无目标，返回空
     * @param toolCall 工具行只读投影（{@code null} 表示尚未落库，按「已开始」造块）
     * @return 该块
     * @throws ClientException 响应身份不可解析（与整轮路径同一条拒绝口径）
     */
    public Optional<Block> buildSingleToolBlock(ToolBlockEventFacts facts, ToolCallBlockView toolCall) {
        if (facts == null || facts.toolCallId() == null || facts.toolCallId().isBlank()) {
            return Optional.empty();
        }
        String responseId = requireResponseId(facts.responseId());
        ToolCallRequest request = new ToolCallRequest(facts.toolCallId(), facts.toolName(),
                facts.requestIndex(), facts.args());
        // 行号、退出码与外部 ACP 来源标识取自事件元数据（不是回查 meta_data CLOB）：
        // 这一帧若不带，前端会把已拿到的值覆盖成空或丢失参数展示策略。
        boolean externalAcp = ToolArgumentVisibility.isExternalAcpEventMeta(facts.metaData());
        return Optional.of(buildToolBlock(responseId, BlockOrder.tool(facts.requestIndex()), request,
                ToolFacts.toFacts(toolCall, FileEditRange.fromEventMetaData(facts.metaData()),
                        CommandOutput.fromEventMetaData(facts.metaData()), externalAcp),
                externalAcp));
    }

    /**
     * 工具块构造的唯一入口之上的作用点：响应身份必须可解析。
     *
     * <p>整轮路径与事件路径共用这一处校验，保证「同一条数据、同一条拒绝」——
     * 各自写一遍迟早出现「历史报错、增量静默」。</p>
     */
    private static String requireResponseId(String responseId) {
        if (responseId == null || !responseId.matches("[0-9]+")) {
            throw new ClientException("历史模型响应缺少框架身份，请重新开始会话");
        }
        return responseId;
    }

    /**
     * 构造工具块（<b>块字段映射的唯一来源</b>）。
     *
     * <p>工具块身份来自 {@code toolCallId}，{@code responseId} 用于确定所属模型响应的位置。
     * 状态来自权威工具视图；工具调用行缺失（尚未落库的实时窗口）时按「已开始」展示，
     * 因为此刻它确实已被模型请求、只是还没有结论。</p>
     */
    private ToolBlock buildToolBlock(String responseId, int order, ToolCallRequest request, ToolFacts facts,
                                     boolean externalAcp) {
        String toolCallId = request.id();
        String effectiveToolName = (facts == null || facts.toolName() == null) ? request.name() : facts.toolName();
        boolean shouldShowArgv = ToolArgumentVisibility.isAllowedBuiltin(effectiveToolName) || externalAcp;
        if (facts == null) {
            return ToolBlock.builder()
                    .blockId(ToolBlock.identity(toolCallId))
                    .responseId(responseId)
                    .order(order)
                    .status(BlockStatus.TOOL_STARTED)
                    .toolCallId(toolCallId)
                    .toolName(request.name())
                    .arguments(request.arguments())
                    .shouldShowArgv(shouldShowArgv)
                    .build();
        }
        FileEditRange fileEdit = facts.fileEdit();
        CommandOutput commandOutput = facts.commandOutput();
        return ToolBlock.builder()
                .blockId(ToolBlock.identity(toolCallId))
                .responseId(responseId)
                .order(order)
                .status(toolBlockStatusResolver.resolve(facts.status(), facts.rawOutput()))
                .toolCallId(toolCallId)
                .toolName(effectiveToolName)
                .arguments(request.arguments())
                .output(facts.rawOutput())
                .version(facts.version())
                .oldStartLine(fileEdit == null ? null : fileEdit.oldStartLine())
                .oldEndLine(fileEdit == null ? null : fileEdit.oldEndLine())
                .newStartLine(fileEdit == null ? null : fileEdit.newStartLine())
                .newEndLine(fileEdit == null ? null : fileEdit.newEndLine())
                .fileRecordId(fileEdit == null ? null : fileEdit.recordId())
                .executionId(facts.executionId())
                .exitCode(commandOutput == null ? null : commandOutput.exitCode())
                .truncated(commandOutput == null ? null : commandOutput.truncated())
                .editRanges(fileEdit == null ? null : fileEdit.ranges())
                .shouldShowArgv(shouldShowArgv)
                .build();
    }

    /**
     * 编辑区间：从落库的 {@code _meta.fileEdit} 解析出来的四个行号与记录标识。
     *
     * <p>行号 {@code 0} 有语义（该侧不存在），所以不能把 0 当成「缺失」丢掉 —— 置空只发生在
     * 字段真的不存在时。</p>
     */
    private record FileEditRange(Integer oldStartLine, Integer oldEndLine,
                                 Integer newStartLine, Integer newEndLine, String recordId,
                                 List<ToolBlock.EditRange> ranges) {

        static FileEditRange parse(String metaDataJson, ObjectMapper objectMapper) {
            if (metaDataJson == null || metaDataJson.isBlank()) {
                return null;
            }
            try {
                JsonNode node = objectMapper.readTree(metaDataJson)
                        .path(ToolCallKeys.META).path(ToolCallKeys.FILE_EDIT);
                if (node.isMissingNode() || !node.isObject()) {
                    return null;
                }
                return new FileEditRange(
                        intOrNull(node, "oldStartLine"), intOrNull(node, "oldEndLine"),
                        intOrNull(node, "newStartLine"), intOrNull(node, "newEndLine"),
                        node.path("recordId").isMissingNode() || node.path("recordId").isNull()
                                ? null : node.path("recordId").asText(),
                        rangesOf(node.path("ranges")));
            } catch (Exception e) {
                // 元数据坏了不该拖垮整轮历史装配：行号缺失只是少一列数字。
                return null;
            }
        }

        /**
         * 事件元数据 → 编辑区间：单块增量帧的行号来源。
         *
         * <p>与 {@link #parse(String, ObjectMapper)} 同形不同源：那边读的是落库后的 {@code meta_data}
         * 字符串（历史装配），这边读的是框架事件里那份 {@code Map}（实时推送）。两条路都要给行号，
         * 否则总有一侧的前端拿不到。解析失败一律降级为 {@code null}，不拖垮推送。</p>
         */
        static FileEditRange fromEventMetaData(Map<String, Object> metaData) {
            if (metaData == null || metaData.isEmpty()) {
                return null;
            }
            Object raw = metaData.get(ToolCallKeys.FILE_EDIT);
            if (!(raw instanceof Map<?, ?> fileEdit)) {
                return null;
            }
            try {
                Object record = fileEdit.get("recordId");
                String recordId = record == null ? null : String.valueOf(record);
                Integer oldStart = toLineNumber(fileEdit.get("oldStartLine"));
                Integer oldEnd = toLineNumber(fileEdit.get("oldEndLine"));
                Integer newStart = toLineNumber(fileEdit.get("newStartLine"));
                Integer newEnd = toLineNumber(fileEdit.get("newEndLine"));
                // 「一个字段都没有」才等于没有区间；任意一个有值就保留（行号 0 也是值）。
                return oldStart != null || oldEnd != null || newStart != null || newEnd != null || recordId != null
                        ? new FileEditRange(oldStart, oldEnd, newStart, newEnd, recordId,
                                rangesOf(fileEdit.get("ranges")))
                        : null;
            } catch (RuntimeException e) {
                return null;
            }
        }

        /** 落库的逐处区间；单处编辑不写该字段，返回 {@code null}。 */
        private static List<ToolBlock.EditRange> rangesOf(JsonNode node) {
            if (!node.isArray() || node.isEmpty()) {
                return null;
            }
            List<ToolBlock.EditRange> ranges = new java.util.ArrayList<>();
            node.forEach(item -> ranges.add(new ToolBlock.EditRange(item.path("oldStartLine").asInt(),
                    item.path("oldEndLine").asInt(), item.path("newStartLine").asInt(), item.path("newEndLine").asInt())));
            return ranges;
        }

        /** 事件里的逐处区间，形如 {@code [{oldStartLine,...}]}；单处编辑没有该字段。 */
        private static List<ToolBlock.EditRange> rangesOf(Object raw) {
            if (!(raw instanceof List<?> items) || items.isEmpty()) {
                return null;
            }
            List<ToolBlock.EditRange> ranges = new java.util.ArrayList<>();
            for (Object item : items) {
                if (item instanceof Map<?, ?> range) {
                    ranges.add(new ToolBlock.EditRange(lineOrZero(range.get("oldStartLine")),
                            lineOrZero(range.get("oldEndLine")), lineOrZero(range.get("newStartLine")),
                            lineOrZero(range.get("newEndLine"))));
                }
            }
            return ranges;
        }

        private static int lineOrZero(Object value) {
            return value instanceof Number number ? number.intValue() : 0;
        }

        /** 事件里的行号是数值对象；只有真的数值才当行号，其它一律视为缺失。 */
        private static Integer toLineNumber(Object value) {
            return value instanceof Number number ? number.intValue() : null;
        }
    }

    /**
     * 命令执行摘要：从 {@code _meta.commandOutput} 解析出来的退出码与截断标记。
     *
     * <p><b>为什么退出码必须落库</b>：{@code ToolExecuteResult.exitCode} 只停在框架层，工具输出文本
     * 又是给模型读的自然语言，两处都到不了界面；前端要显示「命令以 127 退出」只能靠这份元数据。</p>
     *
     * <p>{@code exitCode} 为 {@code null} 表示「没有这个信息」（非命令工具、或命令超时没跑完），
     * 与退出码 {@code 0} 语义不同，所以不能把 null 归一成 0。</p>
     */
    private record CommandOutput(Integer exitCode, Boolean truncated) {

        /** 历史路径：从落库的 {@code meta_data} 字符串读 {@code _meta.commandOutput}。 */
        static CommandOutput parse(String metaDataJson, ObjectMapper objectMapper) {
            if (metaDataJson == null || metaDataJson.isBlank()) {
                return null;
            }
            try {
                JsonNode node = objectMapper.readTree(metaDataJson)
                        .path(ToolCallKeys.META).path(ToolCallKeys.COMMAND_OUTPUT);
                if (node.isMissingNode() || !node.isObject()) {
                    return null;
                }
                return of(intOrNull(node, "exitCode"), booleanOrNull(node, "truncated"));
            } catch (Exception e) {
                // 元数据坏了不该拖垮整轮历史装配：少一个退出码而已。
                return null;
            }
        }

        /**
         * 实时路径：从框架事件元数据读同一份摘要。
         *
         * <p>与 {@link #parse(String, ObjectMapper)} 同形不同源：那边读落库后的字符串（历史装配），
         * 这边读事件里的 {@code Map}（实时推送）。只改一侧的结果是「刷新后有、实时没有」。</p>
         */
        static CommandOutput fromEventMetaData(Map<String, Object> metaData) {
            if (metaData == null || metaData.isEmpty()) {
                return null;
            }
            if (!(metaData.get(ToolCallKeys.COMMAND_OUTPUT) instanceof Map<?, ?> commandOutput)) {
                return null;
            }
            try {
                return of(toExitCode(commandOutput.get("exitCode")), toFlag(commandOutput.get("truncated")));
            } catch (RuntimeException e) {
                return null;
            }
        }

        /** 两个字段都没有才算「没有摘要」；只有一个也照实下发（退出码 0 是有效值）。 */
        private static CommandOutput of(Integer exitCode, Boolean truncated) {
            return exitCode == null && truncated == null ? null : new CommandOutput(exitCode, truncated);
        }

        /** 事件里的退出码是数值对象；只有真的数值才当退出码。 */
        private static Integer toExitCode(Object value) {
            return value instanceof Number number ? number.intValue() : null;
        }

        /** 截断标记只认布尔；字符串 "true" 不当真。 */
        private static Boolean toFlag(Object value) {
            return value instanceof Boolean flag ? flag : null;
        }

        private static Boolean booleanOrNull(JsonNode node, String field) {
            JsonNode value = node.path(field);
            return value.isBoolean() ? value.asBoolean() : null;
        }
    }

    /**
     * 读一个「只有真是数值才算数」的整数字段。
     *
     * <p>放在外层类：{@link FileEditRange} 与 {@link CommandOutput} 都要用它，
     * 各自复制一份迟早出现「一边认字符串、一边不认」的漂移。</p>
     */
    private static Integer intOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNumber() ? value.asInt() : null;
    }

    /**
     * 工具块需要的权威事实：整轮路径来自领域实体、单块路径来自只读投影。
     *
     * <p>两条路径共用 {@link #buildToolBlock} 的同一份字段映射，避免「历史一套、增量一套」。</p>
     */
    private record ToolFacts(String toolName, ToolCallStatus status, String rawOutput, Long version,
                             FileEditRange fileEdit, CommandOutput commandOutput, String executionId,
                             boolean externalAcp) {

        /** 领域实体 → 事实；{@code null} 表示行尚未落库。 */
        static ToolFacts toFacts(ToolCall toolCall, ObjectMapper objectMapper) {
            if (toolCall == null) {
                return null;
            }
            return new ToolFacts(toolCall.getToolName(), toolCall.getStatus(),
                    toolCall.getRawOutput(), toolCall.getVersion(),
                    FileEditRange.parse(toolCall.getMetaData(), objectMapper),
                    CommandOutput.parse(toolCall.getMetaData(), objectMapper),
                    // 执行标识按字符串下发：前端要拿它拼 URL 的路径段。
                    toolCall.getExecutionId() == null ? null : String.valueOf(toolCall.getExecutionId()),
                    ToolArgumentVisibility.isExternalAcpStoredMeta(toolCall.getMetaData(), objectMapper));
        }

        /**
         * 只读投影 → 事实；{@code null} 表示行尚未落库。
         *
         * <p>这条路径刻意不读 {@code meta_data}（CLOB，单块推送读它是纯写放大），编辑区间、命令摘要与
         * 外部 ACP 来源标识改由调用方从<b>事件元数据</b>传入（见 {@code FileEditRange.fromEventMetaData} /
         * {@code CommandOutput.fromEventMetaData} / {@code ToolArgumentVisibility.isExternalAcpEventMeta}）
         * —— 实时帧必须自带，不能指望前端缓存。</p>
         */
        static ToolFacts toFacts(ToolCallBlockView toolCall, FileEditRange fileEdit, CommandOutput commandOutput,
                                 boolean externalAcp) {
            if (toolCall == null) {
                return null;
            }
            return new ToolFacts(toolCall.toolName(), toolCall.status(),
                    toolCall.rawOutput(), toolCall.version(), fileEdit, commandOutput,
                    toolCall.executionId() == null ? null : String.valueOf(toolCall.executionId()),
                    externalAcp);
        }
    }

    /**
     * 取本轮用户提问文本。
     *
     * <p>提问是会话级的「这一轮问了什么」，来自该轮最早的 USER 行；缺省返回 {@code null}。</p>
     */
    public String resolveUserMessage(Long turnId, List<SessionMessage> messages) {
        SessionMessage earliest = resolveUserRecord(turnId, messages);
        if (earliest == null) return null;
        UserMessageEntity user = parseUser(earliest.getText());
        return user == null ? earliest.getText() : user.text();
    }

    public List<String> resolveUserImageUrls(Long turnId, List<SessionMessage> messages) {
        SessionMessage earliest = resolveUserRecord(turnId, messages);
        return earliest == null ? List.of() : UserImageViewAssembler.resolveImageUrls(parseUser(earliest.getText()));
    }

    /** 取本轮用户提问随附的文件元数据。 */
    public List<MessageAttachmentVO> resolveUserAttachments(Long turnId, List<SessionMessage> messages) {
        SessionMessage earliest = resolveUserRecord(turnId, messages);
        return earliest == null ? List.of() : MessageAttachmentVO.fromList(earliest.getAttachments());
    }

    /**
     * 取本轮用户提问的结构化输入 Schema。
     *
     * <p>同 {@link #resolveUserAttachments} 一样只读已经装进来的消息（不查库）；
     * 图片引用已带会话附件标识，下载地址用消息自身的会话拼出（{@code session_id} 非空列）。</p>
     */
    public List<ChatInputSchemaVO> resolveUserInputSchemas(Long turnId, List<SessionMessage> messages) {
        SessionMessage earliest = resolveUserRecord(turnId, messages);
        return earliest == null ? List.of()
                : ChatInputSchemaVO.fromList(earliest.getInputSchemas(), earliest.getSessionId());
    }

    public List<ResumeSupplementVO> resolveResumeSupplements(Long turnId, List<SessionMessage> messages) {
        return messages.stream().filter(message -> turnId.equals(message.getTurnId())
                        && message.getType() == SessionMessageType.USER && message.getResumeRequestId() != null)
                .sorted(Comparator.comparing(SessionMessage::getId))
                .map(message -> {
                    UserMessageEntity user = parseUser(message.getText());
                    return new ResumeSupplementVO(message.getId(), user == null ? message.getText() : user.text(),
                            message.getCreateTime());
                }).toList();
    }

    private SessionMessage resolveUserRecord(Long turnId, List<SessionMessage> messages) {
        if (turnId == null || messages == null) {
            return null;
        }
        SessionMessage earliest = null;
        for (SessionMessage message : messages) {
            if (!turnId.equals(message.getTurnId()) || message.getType() != SessionMessageType.USER) {
                continue;
            }
            if (earliest == null || (message.getId() != null && earliest.getId() != null
                    && message.getId() < earliest.getId())) {
                earliest = message;
            }
        }
        return earliest;
    }

    /** 会话级上下文用量快照 → 指标；未采集返回 {@code null}（不显示 0）。 */
    public static ContextUsageMetric resolveMetric(Session session) {
        if (session == null || session.getContextTokenCount() == null) {
            return null;
        }
        int maxTokens = session.getContextMaxTokens() == null ? 0 : session.getContextMaxTokens();
        return ContextUsageMetric.of(session.getContextTokenCount().intValue(), maxTokens);
    }

    /** 轮次状态字符串；缺失返回 {@code null}（未知，不冒充）。 */
    public static String resolveTurnStatus(ChatTurn turn) {
        return turn == null || turn.getStatus() == null ? null : turn.getStatus().name();
    }

    /**
     * 收集本轮装配需要的工具调用 id 集合（供调用方一次 {@code IN} 装载）。
     *
     * <p>范围 = 本轮 AI 行 {@code toolCalls} 里的 id **并上** TOOL 行的 {@code content}。
     * 取并集而非只取 TOOL 行：AI 行的请求可能尚未产生 TOOL 行（实时窗口），
     * 但只要模型请求过，就要能装配出工具块。</p>
     */
    public Set<String> collectToolCallIds(Long turnId, List<SessionMessage> messages) {
        Set<String> ids = new LinkedHashSet<>();
        if (turnId == null || messages == null) {
            return ids;
        }
        for (SessionMessage message : messages) {
            if (message != null && turnId.equals(message.getTurnId())) {
                collectToolCallIds(message, ids);
            }
        }
        return ids;
    }

    /**
     * 页级并集：<b>不按轮次过滤</b>（历史分页一次装载用）。
     *
     * <p>与 {@link #collectToolCallIds(Long, List)} 唯一的差别就是不过滤 {@code turnId}：
     * {@code turn_id} 为 null 的孤儿 TOOL 行也要能挂上卡片，按轮次过滤会把它们漏掉。</p>
     */
    public Set<String> collectToolCallIds(List<SessionMessage> messages) {
        Set<String> ids = new LinkedHashSet<>();
        if (messages == null) {
            return ids;
        }
        for (SessionMessage message : messages) {
            collectToolCallIds(message, ids);
        }
        return ids;
    }

    /** 单行贡献的 id：TOOL 行的 content 即 call_id；AI 行的 toolCalls 即模型请求。 */
    private void collectToolCallIds(SessionMessage message, Set<String> ids) {
        if (message == null) {
            return;
        }
        if (message.getType() == SessionMessageType.TOOL) {
            // TOOL 行的 content 即 call_id。
            if (message.getText() != null && !message.getText().isBlank()) {
                ids.add(message.getText().trim());
            }
            return;
        }
        if (message.getType() != SessionMessageType.AI) {
            return;
        }
        AiMessageEntity aiMessage = parse(message.getText());
        if (aiMessage == null || aiMessage.getToolCalls() == null) {
            return;
        }
        for (ToolCallRequest request : aiMessage.getToolCalls()) {
            if (request != null && request.id() != null && !request.id().isBlank()) {
                ids.add(request.id());
            }
        }
    }

    /** 解析 AI 行载荷；失败降级为空（正文回退为原始文本）。 */
    private AiMessageEntity parse(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(content, AiMessageEntity.class);
        } catch (Exception e) {
            log.warn("AI 行载荷解析失败，按不可用处理: {}", e.getMessage());
            return null;
        }
    }

    private UserMessageEntity parseUser(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(content, UserMessageEntity.class);
        } catch (Exception e) {
            return null;
        }
    }
}
