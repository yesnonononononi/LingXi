package com.summit.dp.toolcall;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.shared.vo.ToolCallVO;
import com.summit.dp.toolcall.application.convert.ToolCallConverter;
import com.summit.dp.toolcall.domain.model.ToolCall;
import com.summit.dp.toolcall.domain.model.ToolCallKeys;
import com.summit.dp.tools.application.port.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ToolCallConverter} 的下发裁剪回归。
 *
 * <p>读文件的结果是文件正文，只有模型需要，前端不展示也不使用，因此下发时丢掉 {@code output}；
 * 但 {@code outcome} 必须保留 —— 前端靠它判成功 / 失败。其余工具（命令、编辑）的结果原样下发。</p>
 */
class ToolCallConverterTest {

    private final ToolCallConverter converter = new ToolCallConverter(new ObjectMapper());

    @Test
    void readFileBodyIsNotSentDownButItsOutcomeIs() {
        ToolCallVO vo = converter.toVO(toolCall(ToolCatalog.READ_FILE,
                "{\"outcome\":\"SUCCEEDED\",\"output\":\"package a;\\nclass A {}\"}"));

        assertFalse(vo.getRawOutput().has("output"), "文件正文不下发");
        assertEquals("SUCCEEDED", vo.getRawOutput().get("outcome").asText(),
                "结论必须保留：前端靠它判成功/失败");
    }

    @Test
    void everyOtherToolKeepsItsOutput() {
        ToolCallVO vo = converter.toVO(toolCall(ToolCatalog.EXECUTE_COMMAND,
                "{\"outcome\":\"SUCCEEDED\",\"output\":\"build ok\"}"));

        assertEquals("build ok", vo.getRawOutput().get("output").asText(),
                "裁剪只针对读文件，不得波及其它工具");
    }

    @Test
    void readFileWithoutOutputOrWithBrokenJsonDoesNotBlowUp() {
        assertNull(converter.toVO(toolCall(ToolCatalog.READ_FILE, null)).getRawOutput());

        ToolCallVO vo = converter.toVO(toolCall(ToolCatalog.READ_FILE, "{\"outcome\":\"CANCELLED\"}"));
        assertEquals("CANCELLED", vo.getRawOutput().get("outcome").asText());
        assertTrue(vo.getRawOutput().isObject());
    }

    /**
     * 编辑区间必须真的写进 {@code _meta.fileEdit}：行号只在执行那一刻有，不落库就永久丢失。
     * 行号写整数（前端参与计算），记录标识写字符串（前端拼 URL）。
     *
     * <p>入参模拟的是**工具结束事件元数据**的形状（{@code {"fileEdit": {...}}}，由
     * {@code FileEditReport.metadata()} 产出），不是摊平后的字段表。</p>
     */
    @Test
    void executionMetaPersistsFileEditRange() throws Exception {
        String meta = converter.executionMeta(7L, ToolCatalog.EDIT_FILE, Map.of(
                ToolCallKeys.FILE_EDIT, Map.of(
                        "oldStartLine", 3, "oldEndLine", 4, "newStartLine", 3, "newEndLine", 6, "recordId", "r-1")));

        JsonNode fileEdit = new ObjectMapper().readTree(meta).path("_meta").path("fileEdit");
        assertEquals(3, fileEdit.path("oldStartLine").asInt());
        assertEquals(4, fileEdit.path("oldEndLine").asInt());
        assertEquals(3, fileEdit.path("newStartLine").asInt());
        assertEquals(6, fileEdit.path("newEndLine").asInt());
        assertTrue(fileEdit.path("recordId").isTextual(), "记录标识必须是字符串");
        assertEquals("r-1", fileEdit.path("recordId").asText());
    }

    @Test
    void executionMetaPersistsMultiEditRangesWithoutContent() throws Exception {
        String meta = converter.executionMeta(7L, ToolCatalog.EDIT_FILE, Map.of(
                ToolCallKeys.FILE_EDIT, Map.of(
                        "oldStartLine", 1, "oldEndLine", 1, "newStartLine", 1, "newEndLine", 2,
                        "recordId", "r-2",
                        "ranges", java.util.List.of(
                                Map.of("oldStartLine", 1, "oldEndLine", 1, "newStartLine", 1, "newEndLine", 2, "extra", "leak"),
                                Map.of("oldStartLine", 5, "oldEndLine", 5, "newStartLine", 0, "newEndLine", 0)))));

        JsonNode fileEdit = new ObjectMapper().readTree(meta).path("_meta").path("fileEdit");
        JsonNode ranges = fileEdit.path("ranges");
        assertTrue(ranges.isArray());
        assertEquals(2, ranges.size());
        assertEquals(2, ranges.get(0).path("newEndLine").asInt());
        assertFalse(ranges.get(0).has("extra"), "白名单外字段不落库");
        assertEquals(5, ranges.get(1).path("oldStartLine").asInt());
        assertEquals(0, ranges.get(1).path("newStartLine").asInt());
    }

    /** 非编辑工具（或没有区间）不得凭空写出 fileEdit 字段，否则历史消息会以为有区间。 */
    @Test
    void executionMetaOmitsFileEditWhenAbsent() throws Exception {
        for (String meta : java.util.List.of(
                converter.executionMeta(7L, ToolCatalog.READ_FILE),
                converter.executionMeta(7L, ToolCatalog.READ_FILE, Map.of()))) {
            assertFalse(new ObjectMapper().readTree(meta).path("_meta").has("fileEdit"), meta);
        }
    }

    /**
     * 命令执行摘要必须真的落库，且类型保真：退出码写整数（前端直接显示/比较），
     * 截断写布尔（前端直接判真假）——写成字符串会让前端拿到 "true" 这种需要二次解析的值。
     */
    @Test
    void executionMetaPersistsCommandOutputWithTypedValues() throws Exception {
        String meta = converter.executionMeta(7L, ToolCatalog.EXECUTE_COMMAND, Map.of(
                ToolCallKeys.COMMAND_OUTPUT, Map.of("exitCode", 127, "truncated", true)));

        JsonNode commandOutput = new ObjectMapper().readTree(meta).path("_meta").path("commandOutput");
        assertTrue(commandOutput.path("exitCode").isIntegralNumber(), "退出码必须是整数");
        assertEquals(127, commandOutput.path("exitCode").asInt());
        assertTrue(commandOutput.path("truncated").isBoolean(), "截断标记必须是布尔: " + commandOutput);
        assertTrue(commandOutput.path("truncated").asBoolean());
    }

    /**
     * 白名单是唯一防线：事件元数据里的归属键（sessionId/turnId…）与工具多报的字段都不得落库。
     * 整体落库会把执行归属写进展示载荷，多报字段则让 {@code meta_data} 变成第二个内容仓库。
     */
    @Test
    void executionMetaDropsKeysOutsideTheToolMetaWhitelist() throws Exception {
        String meta = converter.executionMeta(7L, ToolCatalog.EXECUTE_COMMAND, Map.of(
                "sessionId", "42",
                ToolCallKeys.COMMAND_OUTPUT, Map.of("exitCode", 0, "truncated", false, "stdout", "秘密正文")));

        JsonNode metaNode = new ObjectMapper().readTree(meta).path("_meta");
        assertFalse(metaNode.has("sessionId"), "归属键不得落库: " + metaNode);
        assertEquals(0, metaNode.path("commandOutput").path("exitCode").asInt(), "退出码 0 是有效值，不能被丢掉");
        assertFalse(metaNode.path("commandOutput").has("stdout"), "白名单外字段不写: " + metaNode.path("commandOutput"));
    }

    private static ToolCall toolCall(String toolName, String rawOutput) {
        return ToolCall.builder()
                .id("call-test")
                .conversationId(1L)
                .executionId(2L)
                .toolName(toolName)
                .rawOutput(rawOutput)
                .build();
    }
}
