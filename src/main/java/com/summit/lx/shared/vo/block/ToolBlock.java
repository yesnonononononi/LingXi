package com.summit.lx.shared.vo.block;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 工具身份来自调用 ID，响应身份与请求位置用于排序，结果以工具视图为准。
 *
 * <p>字段多达 19 个，全部具名装配，统一走 {@link #builder()}：位置参数的顺序错位
 * 编译期抓不到，Builder 让「哪个值给哪个字段」在调用点就写明。</p>
 */
public record ToolBlock(
        @JsonProperty("blockId") String blockId,
        @JsonProperty("responseId") String responseId,
        @JsonProperty("order") int order,
        @JsonProperty("status") String status,
        @JsonProperty("toolCallId") String toolCallId,
        @JsonProperty("toolName") String toolName,
        @JsonProperty("arguments") String arguments,
        @JsonProperty("output") String output,
        @JsonProperty("plusLines") Integer plusLines,
        @JsonProperty("minusLines") Integer minusLines,
        @JsonProperty("version") Long version,
        /**
         * 该次编辑在文件中的行号区间：{@code 0} 表示该侧不存在（纯插入无旧行、纯删除无新行）。
         *
         * <p>来自 {@code tool_call.meta_data._meta.fileEdit}。**历史消息能不能按行渲染 diff
         * 全靠它** —— 只在事件里带一次的话，刷新之后位置信息就永久丢了。</p>
         */
        @JsonProperty("oldStartLine") Integer oldStartLine,
        @JsonProperty("oldEndLine") Integer oldEndLine,
        @JsonProperty("newStartLine") Integer newStartLine,
        @JsonProperty("newEndLine") Integer newEndLine,
        /** 对应的文件编辑记录标识（按需取差异用）；非编辑工具为空。 */
        @JsonProperty("fileRecordId") String fileRecordId,
        /**
         * 该次工具调用所属的执行标识：打开差异要按 {@code /a/file-edits/{executionId}/{recordId}} 取，
         * 缺了它历史消息里的编辑行就点不出差异（面板连「差异/源码」切换都不显示）。
         */
        @JsonProperty("executionId") String executionId,
        /**
         * 命令进程退出码，来自 {@code tool_call.meta_data._meta.commandOutput.exitCode}
         * （实时帧取工具结束事件元数据）。
         *
         * <p>{@code null} 表示「没有这个信息」（非命令工具、或命令超时没跑完），
         * 与退出码 {@code 0} 语义完全不同 —— 前端不得把 null 当 0 渲染。</p>
         */
        @JsonProperty("exitCode") Integer exitCode,
        /** 命令输出是否因预算被截断；非命令工具为空。 */
        @JsonProperty("truncated") Boolean truncated,
        /**
         * 多处编辑时每处的行号区间，与入参 {@code edits} 按下标对应；单处编辑或非编辑工具为空，
         * 此时以上面四个行号为准。
         */
        @JsonProperty("editRanges") List<EditRange> editRanges,
        /** 是否允许前端直接展示该工具的原始入参（由后端统一判定，覆盖特定内置工具与外部 ACP 工具）。 */
        @JsonProperty("shouldShowArgv") boolean shouldShowArgv
) implements Block {

    /** 一处编辑的行号区间，{@code 0} 表示该侧不存在。 */
    public record EditRange(
            @JsonProperty("oldStartLine") int oldStartLine,
            @JsonProperty("oldEndLine") int oldEndLine,
            @JsonProperty("newStartLine") int newStartLine,
            @JsonProperty("newEndLine") int newEndLine) {
    }

    /** 身份规则：{@code tool:<toolCallId>}。 */
    public static String identity(String toolCallId) {
        return "tool:" + toolCallId;
    }

    /** 具名装配入口。 */
    public static Builder builder() {
        return new Builder();
    }

    @Override
    public String getBlockId() {
        return blockId;
    }

    @Override
    @JsonIgnore
    public String getType() {
        return TYPE_TOOL;
    }

    @Override
    public String getResponseId() {
        return responseId;
    }

    @Override
    public int getOrder() {
        return order;
    }

    @Override
    public String getStatus() {
        return status;
    }

    /**
     * 字段具名装配器。
     *
     * <p>只负责摆放：不填默认值、不校验、不兜底 —— 没赋值的引用字段就该是 {@code null}，
     * 语义由调用方（{@code TurnViewAssembler}）决定。</p>
     */
    public static final class Builder {

        private String blockId;
        private String responseId;
        private int order;
        private String status;
        private String toolCallId;
        private String toolName;
        private String arguments;
        private String output;
        private Integer plusLines;
        private Integer minusLines;
        private Long version;
        private Integer oldStartLine;
        private Integer oldEndLine;
        private Integer newStartLine;
        private Integer newEndLine;
        private String fileRecordId;
        private String executionId;
        private Integer exitCode;
        private Boolean truncated;
        private List<EditRange> editRanges;
        private boolean shouldShowArgv;

        private Builder() {
        }

        public Builder blockId(String blockId) {
            this.blockId = blockId;
            return this;
        }

        public Builder responseId(String responseId) {
            this.responseId = responseId;
            return this;
        }

        public Builder order(int order) {
            this.order = order;
            return this;
        }

        public Builder status(String status) {
            this.status = status;
            return this;
        }

        public Builder toolCallId(String toolCallId) {
            this.toolCallId = toolCallId;
            return this;
        }

        public Builder toolName(String toolName) {
            this.toolName = toolName;
            return this;
        }

        public Builder arguments(String arguments) {
            this.arguments = arguments;
            return this;
        }

        public Builder output(String output) {
            this.output = output;
            return this;
        }

        public Builder plusLines(Integer plusLines) {
            this.plusLines = plusLines;
            return this;
        }

        public Builder minusLines(Integer minusLines) {
            this.minusLines = minusLines;
            return this;
        }

        public Builder version(Long version) {
            this.version = version;
            return this;
        }

        public Builder oldStartLine(Integer oldStartLine) {
            this.oldStartLine = oldStartLine;
            return this;
        }

        public Builder oldEndLine(Integer oldEndLine) {
            this.oldEndLine = oldEndLine;
            return this;
        }

        public Builder newStartLine(Integer newStartLine) {
            this.newStartLine = newStartLine;
            return this;
        }

        public Builder newEndLine(Integer newEndLine) {
            this.newEndLine = newEndLine;
            return this;
        }

        public Builder fileRecordId(String fileRecordId) {
            this.fileRecordId = fileRecordId;
            return this;
        }

        public Builder executionId(String executionId) {
            this.executionId = executionId;
            return this;
        }

        public Builder exitCode(Integer exitCode) {
            this.exitCode = exitCode;
            return this;
        }

        public Builder truncated(Boolean truncated) {
            this.truncated = truncated;
            return this;
        }

        public Builder editRanges(List<EditRange> editRanges) {
            this.editRanges = editRanges;
            return this;
        }

        public Builder shouldShowArgv(boolean shouldShowArgv) {
            this.shouldShowArgv = shouldShowArgv;
            return this;
        }

        public ToolBlock build() {
            return new ToolBlock(blockId, responseId, order, status, toolCallId, toolName, arguments,
                    output, plusLines, minusLines, version, oldStartLine, oldEndLine, newStartLine,
                    newEndLine, fileRecordId, executionId, exitCode, truncated, editRanges, shouldShowArgv);
        }
    }
}
