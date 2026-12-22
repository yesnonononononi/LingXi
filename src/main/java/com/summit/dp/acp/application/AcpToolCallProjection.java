package com.summit.dp.acp.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.acp.contract.ToolCallContent;
import com.summit.dp.acp.contract.ToolCallLocation;
import com.summit.dp.tools.application.port.ToolCatalog;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 工具调用 → ACP {@code kind} / {@code locations} / {@code content} 的投影。
 *
 * <p><b>唯一判据是「工具名 + 入参 JSON」</b>：实时链路拿框架的 {@code ToolCallStartEvent.args}，
 * 历史重放拿 {@code ToolBlock.arguments}，两边是同一份入参文本，因此只需这一个投影，
 * 不必回查文件编辑记录、更不重放基线 —— 那份统一 diff 文本塞进 ACP 的 {@code oldText/newText}
 * 会让客户端把整份 hunk 当新增行渲染。</p>
 *
 * <p><b>路径原样透出</b>：入参里的 {@code path} 可能是相对工作区的路径，归一成绝对路径要用会话
 * {@code cwd}，而 cwd 只有桥那一层有；本类只负责取出来，不做第二次查询。</p>
 */
@Component
@RequiredArgsConstructor
public class AcpToolCallProjection {

    /** 工具名 → ACP {@code ToolKind}；未列出的按 ACP 默认 {@code other}。 */
    private static final Map<String, String> KINDS = Map.ofEntries(
            Map.entry(ToolCatalog.READ_FILE, "read"),
            Map.entry(ToolCatalog.READ_DOCUMENT, "read"),
            Map.entry(ToolCatalog.READ_IMAGE, "read"),
            Map.entry(ToolCatalog.LOAD_MEMORY, "read"),
            Map.entry(ToolCatalog.EDIT_FILE, "edit"),
            Map.entry(ToolCatalog.WRITE_FILE, "edit"),
            Map.entry(ToolCatalog.EDIT_WIKI, "edit"),
            Map.entry(ToolCatalog.WRITE_WIKI, "edit"),
            Map.entry(ToolCatalog.WRITE_USER_MEMORY, "edit"),
            Map.entry(ToolCatalog.DELETE_FILE, "delete"),
            Map.entry(ToolCatalog.SEARCH_FILES, "search"),
            Map.entry(ToolCatalog.SEARCH_WIKI, "search"),
            Map.entry(ToolCatalog.SEARCH_TOOL, "search"),
            Map.entry(ToolCatalog.LIST_MCP_TOOLS, "search"),
            Map.entry(ToolCatalog.EXECUTE_COMMAND, "execute"),
            Map.entry(ToolCatalog.MANAGE_COMMAND, "execute"));

    private final ObjectMapper objectMapper;

    /**
     * 一次工具调用的 ACP 展示投影。
     *
     * @param kind      ACP {@code ToolKind}，恒有值
     * @param locations 受影响文件位置；入参没有 {@code path}（或还不是合法 JSON 对象）时为空
     * @param content   差异内容；非文件写类工具、或入参里没有可用的改动片段时为空
     */
    public record Projection(String kind, List<ToolCallLocation> locations, List<ToolCallContent> content) {
    }

    /**
     * 按工具名与入参投影。
     *
     * @param toolName 工具名（LingXi {@code ToolCatalog} 里的 id）
     * @param args     工具入参：{@code String}（JSON 文本）、{@link JsonNode}，或可序列化成 JSON 的对象
     */
    public Projection project(String toolName, Object args) {
        JsonNode node = toObject(args);
        String path = text(node, "path");
        return new Projection(
                KINDS.getOrDefault(toolName == null ? "" : toolName, "other"),
                path == null ? List.of() : List.of(new ToolCallLocation(path, line(node))),
                content(toolName, path, node));
    }

    /** 差异内容只从写类工具的入参推出；其余工具缺省为空。 */
    private List<ToolCallContent> content(String toolName, String path, JsonNode node) {
        if (toolName == null || path == null) {
            return List.of();
        }
        return switch (toolName) {
            case ToolCatalog.EDIT_FILE -> editContent(path, node);
            case ToolCatalog.WRITE_FILE -> writeContent(path, node);
            default -> List.of();
        };
    }

    /**
     * {@code edit_file} 的多处编辑按入参下标逐条成 diff。
     *
     * <p>只投影能自证的一处：一处编辑缺了必需的原文或新文就跳过，不拿空串冒充「无改动」。</p>
     */
    private List<ToolCallContent> editContent(String path, JsonNode node) {
        JsonNode edits = node.get("edits");
        if (edits == null || !edits.isArray()) {
            return List.of();
        }
        List<ToolCallContent> content = new ArrayList<>(edits.size());
        for (JsonNode edit : edits) {
            ToolCallContent.Diff diff = editDiff(path, edit);
            if (diff != null) {
                content.add(diff);
            }
        }
        return content;
    }

    /**
     * 单处编辑 → diff：{@code INSERT_*} 的锚点是插入位置的前后文，直接按「锚点 → 插入后的结果」
     * 表达，客户端渲染出的正是这次插入；缺 {@code op} 按工具契约默认 {@code REPLACE}。
     */
    private ToolCallContent.Diff editDiff(String path, JsonNode edit) {
        String op = text(edit, "op");
        String normalized = op == null || op.isBlank() ? "REPLACE" : op;
        String newText = text(edit, "newText");
        return switch (normalized) {
            case "DELETE" -> {
                String oldText = text(edit, "oldText");
                yield oldText == null ? null : new ToolCallContent.Diff(path, oldText, "");
            }
            case "INSERT_BEFORE" -> {
                String anchor = text(edit, "anchor");
                yield anchor == null || newText == null ? null
                        : new ToolCallContent.Diff(path, anchor, newText + anchor);
            }
            case "INSERT_AFTER" -> {
                String anchor = text(edit, "anchor");
                yield anchor == null || newText == null ? null
                        : new ToolCallContent.Diff(path, anchor, anchor + newText);
            }
            case "REPLACE" -> {
                String oldText = text(edit, "oldText");
                yield oldText == null || newText == null ? null : new ToolCallContent.Diff(path, oldText, newText);
            }
            default -> null;
        };
    }

    /** {@code write_file} 是整份写入：旧内容无从得知，按 ACP 的口径留空只给新内容。 */
    private List<ToolCallContent> writeContent(String path, JsonNode node) {
        String newText = text(node, "content");
        return newText == null ? List.of() : List.of(new ToolCallContent.Diff(path, null, newText));
    }

    /** 只有读类工具带入参级起始行；其它工具不给行号，避免用行号暗示「从这一行开始改」。 */
    private static Integer line(JsonNode node) {
        if (node == null) {
            return null;
        }
        JsonNode startLine = node.get("startLine");
        return startLine == null || !startLine.isIntegralNumber() ? null : startLine.intValue();
    }

    /**
     * 入参折算成 JSON 对象。
     *
     * <p>实时事件的 {@code args} 是 JSON 文本，流式 {@code TOOL_CALL_PREPARE} 阶段还没有入参、
     * 或者文本被截断时解析不出对象 —— 那是常态而非故障，只放弃 locations/content，kind 照给。</p>
     */
    private JsonNode toObject(Object args) {
        if (args == null) {
            return null;
        }
        try {
            JsonNode node = switch (args) {
                case JsonNode json -> json;
                case String text -> text.isBlank() ? null : objectMapper.readTree(text);
                default -> objectMapper.valueToTree(args);
            };
            return node != null && node.isObject() ? node : null;
        } catch (IOException | IllegalArgumentException parseFailure) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value == null || !value.isTextual() ? null : value.asText();
    }
}
