package com.summit.dp.workflow.infrastructure.tools.memory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.IntegerValue;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.anno.type.Value;
import com.summit.core.anno.type.ValueType;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.arguments.LoadMemoryArgument;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

/**
 * 目录与正文按需读取，避免把整个项目记忆预先塞进上下文。
 *
 * <p>返回体分两种：省略 {@code wikiName} 时返回目录 JSON 对象
 * {@code {"total":n,"returned":m,"wikis":[...]}}，{@code total} 与 {@code returned} 不同即表示目录被裁剪；
 * 指定 {@code wikiName} 时返回该 wiki 的正文，大篇正文或指定 {@code startLine}/{@code endLine} 时按 1 基行号分段返回。</p>
 *
 * <p>容错策略与框架 {@code list_mcp_tools} 一致：参数畸形、不是 JSON 对象、{@code wikiName} 不是文本，
 * 一律降级为「列目录」，因为一次拼错的参数不该把一次查找变成失败回合。安全边界不放宽：
 * 未绑定工作空间、显式传空 wikiName、wiki 指向目录外部、非法行区间仍然拒绝。</p>
 */
@Component
@RequiredArgsConstructor
@Tool(
        id = ToolCatalog.LOAD_MEMORY,
        name = ToolCatalog.LOAD_MEMORY,
        description = "读取当前项目的记忆 wiki 正文。省略 wikiName 时列出目录，返回 JSON 对象：total 为全部 wiki 数、"
                + "returned 为本次返回数（受设置的篇数上限约束）、wikis 为 wiki 名称列表；total 大于 returned 说明目录被裁剪，"
                + "请用 search_wiki 按关键词检索全部 wiki。大篇 wiki 可传入 1 基的 startLine / endLine 分段读取。",
        executor = MemoryWikiLoader.class,
        parameters = @ObjectValue(properties = {
                @ToolProperty(key = "wikiName", value = @Value(type = ValueType.STRING,
                        description = "wiki 名称，相对 wiki 根目录、含 .md 扩展名，如 记忆系统.md 或 子目录/模块.md；"
                                + "不要带 .lingxi/memory/wiki 前缀；省略时列出目录。")),
                @ToolProperty(key = "startLine", value = @Value(type = ValueType.INTEGER,
                        description = "1 基起始行号（含），默认 1；仅在指定 wikiName 时生效。",
                        integerValue = @IntegerValue(minimum = 1))),
                @ToolProperty(key = "endLine", value = @Value(type = ValueType.INTEGER,
                        description = "1 基结束行号（含），默认到末行，不得小于 startLine；仅在指定 wikiName 时生效。",
                        integerValue = @IntegerValue(minimum = 1)))
        }),
        concurrentPolicy = ConcurrentPolicy.READ_ONLY,
        maxOutput = 5_000,
        timeout = 30L)
public class MemoryWikiLoader implements ToolExecutor {
    /** 给工具 maxOutput=5000 预留结尾续读提示的空间，保证完整行输出和续读提示不被框架截断。 */
    static final int SAFE_BODY_CHARS = 4_500;

    private final ObjectMapper objectMapper;
    private final ObjectProvider<MemoryWikiManager> managers;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            return load(toolExecution);
        } catch (Exception error) {
            return ToolExecuteResult.err("读取记忆 wiki 失败: " + error.getMessage());
        }
    }

    /**
     * 按参数分派：没有可用 wikiName 时列目录，否则返回正文或指定行区间。
     *
     * @param toolExecution 本次工具调用，携带共同工作空间与请求属性
     * @return 目录 JSON 或 wiki 正文
     * @throws IOException 目录加载或正文读取失败
     */
    private ToolExecuteResult load(ToolExecution toolExecution) throws IOException {
        LoadMemoryArgument argument = parseArguments(toolExecution.getArgs());
        String wikiName = argument == null ? null : argument.getWikiName();
        // 显式传空串与「省略」语义不同，必须继续拒绝，不能一并降级成列目录。
        throwIf(wikiName != null && wikiName.isBlank(), "记忆 wiki 名称不能为空，列目录请省略 wikiName");

        // 框架会给无工作空间的请求补进程目录，项目记忆必须先确认真实绑定。
        throwIf(ExecutionAttributes.readLong(toolExecution.getAttributes(), ExecutionAttributes.WORKSPACE_ID) == null,
                "当前会话未指定项目，无法读取项目记忆 wiki；仍可继续交流，无需先选择工作空间");

        // 单例执行器必须按调用获取原型，构造器直接注入会把原型固定成共享实例。
        MemoryWikiManager manager = managers.getObject();
        manager.loadWikis(toolExecution.getWorkspace());
        if (wikiName == null) {
            return ToolExecuteResult.success(objectMapper.writeValueAsString(manager.catalog()));
        }
        validateRange(argument.getStartLine(), argument.getEndLine());

        String detail = manager.findWikiDetail(wikiName.strip());
        throwIf(detail == null, "未找到记忆 wiki，请省略 wikiName 查看当前项目目录");
        return ToolExecuteResult.success(formatDetail(detail, argument.getStartLine(), argument.getEndLine()));
    }

    private void validateRange(Integer startLine, Integer endLine) {
        throwIf((startLine != null && startLine < 1) || (endLine != null && endLine < 1),
                "读取记忆 wiki 的行号从 1 开始");
        throwIf(startLine != null && endLine != null && startLine > endLine, "读取记忆 wiki 的起始行不能大于结束行");
    }

    private String formatDetail(String detail, Integer startLine, Integer endLine) {
        boolean rangeRequested = startLine != null || endLine != null;
        if (!rangeRequested && detail.length() <= SAFE_BODY_CHARS) {
            return detail;
        }
        if (detail.isEmpty()) {
            throwIf(startLine != null && startLine > 1, "记忆 wiki 内容为空，起始行超出范围");
            return "";
        }

        List<String> lines = detail.lines().toList();
        int totalLines = lines.size();
        int start = Objects.requireNonNullElse(startLine, 1);
        throwIf(start > totalLines, "读取记忆 wiki 的起始行超出范围: 共 " + totalLines + " 行");
        int requestedEnd = Objects.requireNonNullElse(endLine, totalLines);
        int targetEnd = Math.min(requestedEnd, totalLines);

        StringBuilder numbered = new StringBuilder();
        int shownEnd = start - 1;
        for (int line = start; line <= targetEnd; line++) {
            String entry = line + ": " + lines.get(line - 1);
            int addedLength = numbered.isEmpty() ? entry.length() : entry.length() + 1;
            if (!numbered.isEmpty() && numbered.length() + addedLength > SAFE_BODY_CHARS) {
                break;
            }
            if (!numbered.isEmpty()) {
                numbered.append('\n');
            }
            numbered.append(entry);
            shownEnd = line;
        }

        if (shownEnd < targetEnd || shownEnd < totalLines) {
            if (!rangeRequested) {
                numbered.append("\n\n[正文较长，共 ").append(totalLines).append(" 行，当前已展示 L1-")
                        .append(shownEnd).append("；请用 startLine=").append(shownEnd + 1).append(" 继续分段读取]");
            } else if (shownEnd < totalLines) {
                numbered.append("\n\n[共 ").append(totalLines).append(" 行，当前展示 L").append(start).append('-')
                        .append(shownEnd).append("；剩余内容可用 startLine=").append(shownEnd + 1).append(" 继续读取]");
            }
        }
        return numbered.toString();
    }

    /**
     * 解析参数并绑定 {@link LoadMemoryArgument}。
     *
     * <p>为什么不直接用 {@code ToolArgumentReader}：它会为畸形参数抛异常，而读取工具必须做到
     * 「拼错的参数不判失败回合」。所以这里先按容错口径判定可用性 —— 参数缺失、畸形 JSON、
     * 不是 JSON 对象、{@code wikiName} 不是文本，一律返回 {@code null}（调用方降级为列目录）；
     * 可用时再交给 Jackson 绑定 DTO，字段名以 {@link LoadMemoryArgument} 为唯一真源。</p>
     *
     * <p>显式空串不在此拒绝：它是一次有效绑定，交给调用方按「已知但非法」处理。</p>
     *
     * @param args 模型传入的原始参数文本
     * @return 已绑定的参数；参数不可用时为 {@code null}
     */
    private LoadMemoryArgument parseArguments(String args) {
        JsonNode argument = argumentOf(args);
        if (argument == null) return null;
        JsonNode wikiName = argument.get("wikiName");
        if (wikiName != null && !wikiName.isNull() && !wikiName.isTextual()) return null;
        try {
            return objectMapper.treeToValue(argument, LoadMemoryArgument.class);
        } catch (JsonProcessingException unusable) {
            // 类型不符（如行区间传了对象）同样降级为列目录，不让一次查找变成失败回合。
            return null;
        }
    }

    /**
     * 解析参数对象。
     *
     * @param args 模型传入的原始参数文本
     * @return 参数对象；缺失、畸形或不是对象时为 {@code null}
     */
    private JsonNode argumentOf(String args) {
        if (args == null || args.isBlank()) return null;
        try {
            JsonNode argument = objectMapper.readTree(args);
            return argument != null && argument.isObject() ? argument : null;
        } catch (JsonProcessingException malformed) {
            // 畸形参数不是错误回合，由调用方降级为列目录。
            return null;
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
