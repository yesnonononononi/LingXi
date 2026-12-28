package com.summit.lx.toolcall.application.convert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.lx.shared.vo.ModelToolCallVO;
import com.summit.lx.shared.vo.ToolCallVO;
import com.summit.lx.toolcall.application.service.CardAvailabilityPolicy;
import com.summit.lx.toolcall.application.service.ToolCallActionResolver;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallKeys;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.toolcall.domain.model.ToolCallOutcome;
import com.summit.lx.tools.application.port.ToolCatalog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 工具调用领域对象 → 视图对象转换，以及 JSON 载荷「写读同源」构建。
 *
 * <p>JSON 载荷在此解析为 {@link JsonNode}；解析失败时相应字段按「不可用」处理（{@code null}），
 * 消息与卡片不丢、不抛异常。</p>
 *
 * <p><b>键名一律引用 {@link ToolCallKeys}：</b>读侧与写侧共用同一常量，
 * 避免键名改名时两侧静默漂移。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ToolCallConverter {

    /**
     * 模型参数里「本次命令/改动意图」的键，按优先级排列。
     *
     * <p>正式键是 {@code description}（模型先验强、不会写成 intent）；
     * 其余键只为兼容历史会话与个别模型的同义写法。载荷顶层仍写 {@link ToolCallKeys#INTENTION}，
     * 前端卡片读的是它，与模型参数键解耦。</p>
     */
    private static final List<String> INTENTION_ARG_KEYS = List.of("description", "intention", "intent", "purpose");

    private final ObjectMapper objectMapper;

    @Autowired
    private ToolCallActionResolver actionResolver;

    /** 领域对象 → 聚合视图；{@code null} 入参返回 {@code null}。 */
    public ToolCallVO toVO(ToolCall toolCall) {
        if (toolCall == null) {
            return null;
        }
        JsonNode content = parse(toolCall.getContent());
        ToolCallActionResolver.Availability availability = actionResolver == null
                ? new ToolCallActionResolver.Availability(List.of(), "互动状态尚未确认")
                : actionResolver.resolveActions(toolCall, resolveKind(toolCall.getContent()), content);
        return assemble(toolCall, content, availability);
    }

    /**
     * 纯计算入口：动作可用性由调用方提供的执行闸门直接算出，<b>不查执行表</b>。
     *
     * <p>用于提交事件与 bootstrap 批量转换 —— 调用方已经持有执行事实（提交事件即刚挂起的执行，
     * bootstrap 已批量读取执行摘要），禁止在发布 DTO 时逐卡隐式回查（§7）。</p>
     *
     * @param gate 已解析的执行侧闸门
     */
    public ToolCallVO toVO(ToolCall toolCall, CardAvailabilityPolicy.ExecutionGate gate) {
        if (toolCall == null) {
            return null;
        }
        JsonNode content = parse(toolCall.getContent());
        ToolCallActionResolver.Availability availability = actionResolver == null
                ? new ToolCallActionResolver.Availability(List.of(), "互动状态尚未确认")
                : actionResolver.resolveActions(toolCall, resolveKind(toolCall.getContent()), content, gate);
        return assemble(toolCall, content, availability);
    }

    /** 组装视图：与动作来源无关，两条入口共用同一映射，避免字段漂移。 */
    private ToolCallVO assemble(ToolCall toolCall, JsonNode content, ToolCallActionResolver.Availability availability) {
        return ToolCallVO.builder()
                .id(toolCall.getId())
                .conversationId(toolCall.getConversationId())
                .sessionMessageId(toolCall.getSessionMessageId())
                .executionId(toolCall.getExecutionId())
                .toolName(toolCall.getToolName())
                .type(toolCall.getType() == null ? null : toolCall.getType().name())
                .status(toolCall.getStatus() == null ? null : toolCall.getStatus().dbValue())
                .version(toolCall.getVersion())
                .allowedActions(availability.allowedActions())
                .unavailableReason(availability.unavailableReason())
                .title(toolCall.getTitle())
                .content(content)
                .rawInput(parse(toolCall.getRawInput()))
                .rawOutput(clientOutput(toolCall))
                .metaData(parse(toolCall.getMetaData()))
                .pending(toolCall.isUnresolved())
                .createdAt(toolCall.getCreatedAt())
                .updatedAt(toolCall.getUpdatedAt())
                .build();
    }

    /** AI 行「模型请求视图」：{@code ToolCallRequest} → {@link ModelToolCallVO}。 */
    public List<ModelToolCallVO> toModelToolCalls(List<ToolCallRequest> calls) {
        if (calls == null || calls.isEmpty()) {
            return List.of();
        }
        return calls.stream()
                .map(call -> ModelToolCallVO.builder()
                        .id(call.id())
                        .name(call.name())
                        .arguments(call.arguments())
                        .build())
                .toList();
    }

    /** JSON 文本 → 对象；空串 / 非法 JSON 一律降级为 {@code null}。 */
    public JsonNode parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            log.warn("工具调用 JSON 载荷解析失败，按不可用处理: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 下发前裁剪 {@code raw_output}：读文件的结果正文（文件内容）只有模型需要，前端不展示也不使用，
     * 因此不下发 —— 「读了哪个文件、读了哪几行」是 {@code raw_input.args} 的事，本来就在另一列。
     *
     * <p>{@code outcome} 必须保留：前端靠它判成功/失败。裁剪只作用于下发，库里仍是全文，排查不受影响。</p>
     */
    private JsonNode clientOutput(ToolCall toolCall) {
        JsonNode output = parse(toolCall.getRawOutput());
        if (output == null || !output.isObject() || !isReadFile(toolCall.getToolName())) {
            return output;
        }
        ObjectNode trimmed = (ObjectNode) output;
        trimmed.remove(ToolCallKeys.OUTPUT);
        return trimmed;
    }

    /** 读文件工具名判定（对齐 {@link ToolCatalog#READ_FILE}，不另写字面量）。 */
    private static boolean isReadFile(String toolName) {
        return ToolCatalog.READ_FILE.equals(toolName == null ? null : toolName.trim());
    }

    /** 从 {@code content} 提取卡片形态判别字段 {@code kind}；缺失 / 非法返回 {@code null}（降级）。 */
    public ToolCallKind resolveKind(String contentJson) {
        JsonNode node = parse(contentJson);
        if (node == null || !node.hasNonNull(ToolCallKeys.KIND)) {
            return null;
        }
        return ToolCallKind.fromName(node.get(ToolCallKeys.KIND).asText());
    }

    // ------------------------------------------------------------------
    // JSON 载荷构建（写读同源：读写两侧共用同一份字段契约）
    // ------------------------------------------------------------------

    /** {@code raw_input} = {@code {"args": <模型args>}}；args 非法 JSON 时按字符串原样内联。 */
    public String rawInput(String argsJson) {
        ObjectNode node = objectMapper.createObjectNode();
        if (argsJson == null) {
            node.putNull(ToolCallKeys.ARGS);
        } else {
            try {
                node.set(ToolCallKeys.ARGS, objectMapper.readTree(argsJson));
            } catch (Exception e) {
                node.put(ToolCallKeys.ARGS, argsJson);
            }
        }
        return node.toString();
    }

    /** {@code meta_data} = {@code {"_meta":{"schemaVersion":1,"executionId":"...","toolName":"..."}}}（id 写字符串）。 */
    public String executionMeta(long executionId, String toolName) {
        return this.executionMeta(executionId, toolName, null);
    }

    /**
     * {@code meta_data}，可附带工具自报结构化摘要（{@code _meta.<key>}，键集合见
     * {@link ToolCallKeys#TOOL_META_KEYS}）：目前是编辑区间 {@code fileEdit}
     * （{@code {oldStartLine, oldEndLine, newStartLine, newEndLine, recordId}}）与命令执行摘要
     * {@code commandOutput}（{@code {exitCode, truncated}}）。
     *
     * <p><b>为什么必须落库</b>：这些值只在工具执行完那一刻存在于事件元数据里，历史消息重建工具块时
     * 再也拿不到 —— 结果是刷新后 diff 的行号列、命令的退出码永远是空的。这不是渲染缺陷，是数据没存。</p>
     *
     * <p><b>这是摘要通道，不是内容仓库</b>：只写白名单里的短字段（行号、标识、退出码、布尔），
     * 正文一律不进 {@code meta_data} —— 它是展示用的小载荷，塞正文会击穿 SSE 单帧预算。</p>
     */
    public String executionMeta(long executionId, String toolName, Map<String, Object> toolMetaData) {
        ObjectNode meta = objectMapper.createObjectNode();
        meta.put(ToolCallKeys.SCHEMA_VERSION, 1);
        // 手工拼 JSON 树的 ID 必须写字符串：JsonConfig 的 Long→String 不作用于数值节点。
        meta.put(ToolCallKeys.EXECUTION_ID, String.valueOf(executionId));
        meta.put(ToolCallKeys.TOOL_NAME, toolName);
        for (String key : ToolCallKeys.TOOL_META_KEYS) {
            writeToolMeta(meta, key, toolMetaData);
        }
        ObjectNode root = objectMapper.createObjectNode();
        root.set(ToolCallKeys.META, meta);
        return root.toString();
    }

    /**
     * 写入 {@code _meta.<key>}：只写该键白名单内的字段，没有可写字段时不建节点。
     *
     * <p>类型按字段值本身决定：布尔写布尔（前端直接判真假）、数值写整数（行号/退出码要参与计算）、
     * 其余写字符串（记录标识要参与 URL 拼接）。</p>
     *
     * @param meta         正在装配的 {@code _meta} 节点
     * @param key          {@link ToolCallKeys#TOOL_META_KEYS} 中的一个键
     * @param toolMetaData 工具自报元数据（来自工具结束事件）；{@code null} 表示该工具什么都没报
     */
    private void writeToolMeta(ObjectNode meta, String key, Map<String, Object> toolMetaData) {
        if (toolMetaData == null) {
            return;
        }
        if (!(toolMetaData.get(key) instanceof Map<?, ?> section) || section.isEmpty()) {
            return;
        }
        ObjectNode node = meta.putObject(key);
        for (String field : ToolCallKeys.TOOL_META_FIELDS.getOrDefault(key, List.of())) {
            Object value = section.get(field);
            if (value == null) {
                continue;
            }
            if (value instanceof List<?> items) {
                writeRanges(node.putArray(field), items);
            } else if (value instanceof Number number) {
                node.put(field, number.intValue());
            } else if (value instanceof Boolean flag) {
                node.put(field, flag.booleanValue());
            } else {
                node.put(field, String.valueOf(value));
            }
        }
        if (node.isEmpty()) {
            meta.remove(key);
        }
    }

    /** 逐处编辑区间：每项只写 {@link ToolCallKeys#EDIT_RANGE_KEYS} 里的整数行号，正文无从混入。 */
    private void writeRanges(ArrayNode target, List<?> items) {
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> range)) {
                continue;
            }
            ObjectNode node = target.addObject();
            for (String field : ToolCallKeys.EDIT_RANGE_KEYS) {
                if (range.get(field) instanceof Number number) {
                    node.put(field, number.intValue());
                }
            }
        }
    }

    /** 计划书内嵌待拍板项（写读同源）。 */
    public record PlanDecision(String id, String question, List<String> options) {
        public PlanDecision {
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    /** {@code content.kind=PLAN} 的结构化载荷（写读同源）。 */
    public record PlanContent(String title, String summary, String text, List<PlanDecision> decisions) {
        public PlanContent {
            decisions = decisions == null ? List.of() : List.copyOf(decisions);
        }
    }

    /**
     * PROMISE 结论载荷（写读同源）。
     *
     * <p>{@code decisionAnswers} 在规范构造器内归一化为按 key 排序的不可变映射，保证 JSON 输出稳定。</p>
     */
    public record DecisionOutcomePayload(ToolCallOutcome outcome, String answer,
                                         Map<String, String> decisionAnswers, boolean withDecidedAt) {
        public DecisionOutcomePayload {
            decisionAnswers = sortDecisionAnswers(decisionAnswers);
        }

        /** 不携带待拍板答案的常规结论载荷。 */
        public static DecisionOutcomePayload of(ToolCallOutcome outcome, String answer, boolean withDecidedAt) {
            return new DecisionOutcomePayload(outcome, answer, Map.of(), withDecidedAt);
        }
    }

    /** {@code content.kind=PLAN}：{@code {kind,title,summary?,text,decisions?:[{id,question,options[]}]}}。 */
    public String planContent(PlanContent plan) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.KIND, ToolCallKind.PLAN.name());
        node.put(ToolCallKeys.TITLE, plan.title());
        if (plan.summary() != null && !plan.summary().isBlank()) {
            node.put(ToolCallKeys.SUMMARY, plan.summary());
        }
        node.put(ToolCallKeys.TEXT, plan.text());
        if (!plan.decisions().isEmpty()) {
            ArrayNode decisions = node.putArray(ToolCallKeys.DECISIONS);
            for (PlanDecision item : plan.decisions()) {
                ObjectNode itemNode = decisions.addObject();
                itemNode.put(ToolCallKeys.ID, item.id());
                itemNode.put(ToolCallKeys.QUESTION, item.question());
                ArrayNode options = itemNode.putArray(ToolCallKeys.OPTIONS);
                item.options().forEach(options::add);
            }
        }
        return node.toString();
    }

    /**
     * 从 {@code content} 读回计划书待拍板项；历史卡片无该字段时返回空列表。
     *
     * @param contentJson 工具调用 {@code content} JSON 文本
     * @return 合法的待拍板项列表（保持原顺序）
     */
    public List<PlanDecision> readPlanDecisions(String contentJson) {
        JsonNode root = parse(contentJson);
        if (root == null || !root.isObject()) {
            return List.of();
        }
        JsonNode array = root.get(ToolCallKeys.DECISIONS);
        if (array == null || !array.isArray()) {
            return List.of();
        }
        List<PlanDecision> result = new ArrayList<>();
        for (JsonNode item : array) {
            if (!item.isObject()) {
                continue;
            }
            String id = item.path(ToolCallKeys.ID).asText("").trim();
            String question = item.path(ToolCallKeys.QUESTION).asText("").trim();
            if (id.isEmpty() || question.isEmpty()) {
                continue;
            }
            List<String> options = new ArrayList<>();
            JsonNode optionsNode = item.get(ToolCallKeys.OPTIONS);
            if (optionsNode != null && optionsNode.isArray()) {
                for (JsonNode option : optionsNode) {
                    if (option != null && !option.isNull()) {
                        String text = option.asText("").trim();
                        if (!text.isEmpty()) {
                            options.add(text);
                        }
                    }
                }
            }
            result.add(new PlanDecision(id, question, options));
        }
        return List.copyOf(result);
    }

    /**
     * 从 {@code raw_output} 读回已落库的拍板答案（按 key 排序）；缺失或非对象返回空映射。
     *
     * @param rawOutputJson 工具调用 {@code raw_output} JSON 文本
     * @return 排序后的 {@code decisionId -> answer} 不可变映射
     */
    public Map<String, String> readDecisionAnswers(String rawOutputJson) {
        JsonNode root = parse(rawOutputJson);
        if (root == null || !root.isObject()) {
            return Map.of();
        }
        JsonNode node = root.get(ToolCallKeys.DECISION_ANSWERS);
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        Map<String, String> answers = new TreeMap<>();
        var fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            JsonNode value = entry.getValue();
            if (key.isEmpty() || value == null || value.isNull()) {
                continue;
            }
            String text = value.asText("").trim();
            if (!text.isEmpty()) {
                answers.put(key, text);
            }
        }
        return answers.isEmpty() ? Map.of() : Collections.unmodifiableMap(answers);
    }

    /** 把待拍板答案按 key 排序并剔除空键值，保证序列化稳定。 */
    private static Map<String, String> sortDecisionAnswers(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            String key = entry.getKey().trim();
            String value = entry.getValue().trim();
            if (!key.isEmpty() && !value.isEmpty()) {
                sorted.put(key, value);
            }
        }
        return sorted.isEmpty() ? Map.of() : Collections.unmodifiableMap(sorted);
    }

    /** {@code content.kind=CHOICE}：{@code {kind,question,options[]}}。 */
    public String choiceContent(String question, List<String> options) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.KIND, ToolCallKind.CHOICE.name());
        node.put(ToolCallKeys.QUESTION, question);
        ArrayNode arr = node.putArray(ToolCallKeys.OPTIONS);
        if (options != null) {
            options.forEach(arr::add);
        }
        return node.toString();
    }

    /**
     * {@code content.kind=COMMAND}：{@code {kind,command,workDir,shell,workspaceId,intention?,args}}。
     * {@code intention} 从模型参数 {@code description} 提取（兼容历史键名；缺失/非法时省略键），
     * 供审批卡直接展示，前端无需二次解析 args。
     */
    public String commandContent(String command, String workDir, String shell, String workspaceId, String args) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.KIND, ToolCallKind.COMMAND.name());
        node.put(ToolCallKeys.COMMAND, command);
        node.put(ToolCallKeys.WORK_DIR, workDir);
        node.put(ToolCallKeys.SHELL, shell);
        node.put(ToolCallKeys.WORKSPACE_ID, workspaceId);
        String intention = resolveIntention(args);
        if (intention != null) {
            node.put(ToolCallKeys.INTENTION, intention);
        }
        node.put(ToolCallKeys.ARGS, args);
        return node.toString();
    }

    /**
     * {@code content.kind=FILE_WRITE}：{@code {kind,path,workDir,workspaceId,intention?,args}}。
     *
     * <p>载荷只记「模型原本要改哪个路径」，不记解析后的绝对路径：恢复时必须用当初的
     * arg 与工作空间重算一遍，两者任一变化都说明审批已过期。</p>
     */
    public String fileWriteContent(String path, String workDir, String workspaceId, String args) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.KIND, ToolCallKind.FILE_WRITE.name());
        node.put(ToolCallKeys.PATH, path);
        node.put(ToolCallKeys.WORK_DIR, workDir);
        node.put(ToolCallKeys.WORKSPACE_ID, workspaceId);
        String intention = resolveIntention(args);
        if (intention != null) {
            node.put(ToolCallKeys.INTENTION, intention);
        }
        node.put(ToolCallKeys.ARGS, args);
        return node.toString();
    }

    /**
     * {@code content.kind=BROWSER}：{@code {kind,action,target,args}}。
     *
     * <p>{@code action}/{@code target} 供审批卡直接展示；{@code args} 是模型下发的原始参数，
     * 恢复时按它重放同一次调用，两者任一不一致即说明审批已过期。</p>
     */
    public String browserContent(String action, String target, String args) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.KIND, ToolCallKind.BROWSER.name());
        node.put(ToolCallKeys.BROWSER_ACTION, action);
        node.put(ToolCallKeys.BROWSER_TARGET, target);
        node.put(ToolCallKeys.ARGS, args);
        return node.toString();
    }

    /** {@code content.kind=BROWSER_WAIT_USER}：{@code {kind,instruction,tabId?}}。 */
    public String browserWaitUserContent(String instruction, String tabId) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.KIND, ToolCallKind.BROWSER_WAIT_USER.name());
        node.put(ToolCallKeys.INSTRUCTION, instruction);
        if (tabId != null && !tabId.isBlank()) {
            node.put(ToolCallKeys.TAB_ID, tabId.trim());
        }
        return node.toString();
    }

    /**
     * 从 {@code BROWSER_WAIT_USER} 卡片内容取回发起时锁定的标签页标识。
     *
     * <p>缺失 / 非法载荷一律返回空串：调用方把“没有 tabId”当成正常分支，不当作错误。
     * 恢复时把它回填给模型，否则多标签页下模型无从知道用户到底在哪一页上操作。</p>
     */
    public String browserWaitUserTabId(String content) {
        JsonNode node = parse(content);
        if (node == null || !node.isObject()) {
            return "";
        }
        JsonNode tabId = node.get(ToolCallKeys.TAB_ID);
        return tabId != null && tabId.isTextual() ? tabId.asText("").trim() : "";
    }

    /** {@code raw_output}（文件改动审批结论）：{@code {outcome,output?,reason?}}。 */
    public String mutationOutcome(ToolCallOutcome outcome, String output, String reason) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.OUTCOME, outcome.value());
        if (output != null) {
            node.put(ToolCallKeys.OUTPUT, output);
        }
        if (reason != null) {
            node.put(ToolCallKeys.REASON, reason);
        }
        return node.toString();
    }

    /** 从模型 args JSON 提取意图；args 缺失 / 非法 / 无该字段一律返回 {@code null}。
     *  键名先认模型参数键 {@code description}，再兼容历史会话与别名 {@code intention} / {@code intent}。 */
    private String resolveIntention(String argsJson) {
        if (argsJson == null || argsJson.isBlank()) {
            return null;
        }
        try {
            JsonNode args = objectMapper.readTree(argsJson);
            for (String key : INTENTION_ARG_KEYS) {
                JsonNode value = args.get(key);
                if (value != null && !value.isNull()) {
                    return value.asText();
                }
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /** {@code raw_output}（PROMISE 结论）：{@code {outcome,answer?,decisionAnswers?,decidedAt?}}。 */
    public String decisionOutcome(DecisionOutcomePayload payload) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.OUTCOME, payload.outcome().value());
        if (payload.answer() != null) {
            node.put(ToolCallKeys.ANSWER, payload.answer());
        }
        if (!payload.decisionAnswers().isEmpty()) {
            ObjectNode answersNode = node.putObject(ToolCallKeys.DECISION_ANSWERS);
            payload.decisionAnswers().forEach(answersNode::put);
        }
        if (payload.withDecidedAt()) {
            node.put(ToolCallKeys.DECIDED_AT, Instant.now().toString());
        }
        return node.toString();
    }

    /**
     * 从已落库的 {@code raw_output} 读回结论。
     *
     * <p><b>与 {@link #decisionOutcome} 写读同源</b>：决策重试要回「首次实际结论」，
     * 若另写一份解析，键名一改就会静默读到 {@code null}，回执里 {@code decision} 变空。</p>
     *
     * @return 结论；载荷缺失或不可识别时返回 {@code null}（调用方决定降级语义）
     */
    public ToolCallOutcome readOutcome(ToolCall toolCall) {
        return readOutcome(toolCall == null ? null : toolCall.getRawOutput());
    }

    /**
     * 从 {@code raw_output} 文本读回结论（只读投影路径用，避免为此造一个领域实体）。
     *
     * @return 结论；载荷缺失或不可识别时返回 {@code null}
     */
    public ToolCallOutcome readOutcome(String rawOutput) {
        JsonNode output = parse(rawOutput);
        if (output == null || !output.isObject() || !output.hasNonNull(ToolCallKeys.OUTCOME)) {
            return null;
        }
        try {
            return ToolCallOutcome.valueOf(output.get(ToolCallKeys.OUTCOME).asText());
        } catch (IllegalArgumentException unknown) {
            // 历史行里出现过枚举之外的取值：按「结论不可识别」处理，不猜。
            return null;
        }
    }

    /** {@code raw_output}（命令批准 / 执行结果）：{@code {outcome,stdout?/output?,reason?}}。 */
    public String commandOutcome(ToolCallOutcome outcome, String stdout, String reason) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.OUTCOME, outcome.value());
        switch (outcome) {
            case APPROVED, SUCCEEDED -> node.put(ToolCallKeys.STDOUT, stdout == null ? "" : stdout);
            case FAILED, TIMED_OUT -> node.put(ToolCallKeys.OUTPUT, stdout == null ? "" : stdout);
            default -> {
                if (reason != null) {
                    node.put(ToolCallKeys.REASON, reason);
                }
            }
        }
        return node.toString();
    }

    /** {@code raw_output}（EXECUTE 直通结果）：{@code {outcome,output?}}。 */
    public String executeOutcome(ToolCallOutcome outcome, String output) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.OUTCOME, outcome.value());
        if (output != null) {
            node.put(ToolCallKeys.OUTPUT, output);
        }
        return node.toString();
    }

    /** {@code raw_output}（取消）：{@code {outcome:CANCELLED,reason}}。 */
    public String cancelled(String reason) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put(ToolCallKeys.OUTCOME, ToolCallOutcome.CANCELLED.value());
        node.put(ToolCallKeys.REASON, reason == null ? "执行已取消" : reason);
        return node.toString();
    }
}
