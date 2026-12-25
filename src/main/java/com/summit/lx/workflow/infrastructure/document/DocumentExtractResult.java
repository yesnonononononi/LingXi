package com.summit.lx.workflow.infrastructure.document;

import lombok.Builder;
import lombok.Value;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * 文档窗口提取结果：包含提取出的文本、1 基行范围、截断标志以及格式专属的结构元数据。
 */
@Value
@Builder(toBuilder = true)
public class DocumentExtractResult {

    /** 提取出的正文文本（非 null，空文档为空串）。 */
    @Builder.Default
    String text = "";

    /** 本次返回内容对应的 1 基首行行号；空文档为 0。 */
    int startLine;

    /** 本次返回内容对应的 1 基末行行号；空文档为 0。 */
    int endLine;

    /** 是否因达到字符预算而早停截断。 */
    boolean truncated;

    /** 当前窗口首行本身是否超过字符预算并被按码点硬截断。 */
    boolean singleLineTruncated;

    /** PPTX 幻灯片覆盖范围元数据；非 PPTX 为 {@code null}。 */
    @Nullable
    SlideRange slideRange;

    /** XLSX 工作表摘要元数据；非 XLSX 为 {@code null}。 */
    @Nullable
    SheetSummary sheetSummary;

    /**
     * PPTX 幻灯片范围信息。
     *
     * @param startSlide          本次实际输出的 1 基起始幻灯片页码
     * @param endSlide            本次覆盖到的 1 基结束幻灯片页码
     * @param totalSlides         演示文稿总幻灯片数
     * @param lastSlideIncomplete {@code endSlide} 是否因预算触顶只输出了部分内容
     */
    @Builder
    public record SlideRange(int startSlide, int endSlide, int totalSlides, boolean lastSlideIncomplete) {
    }

    /**
     * XLSX 工作表摘要信息。
     *
     * @param sheetNames      已收集到的工作表名称列表（按工作簿顺序，受上限保护）
     * @param totalSheetCount 工作簿中的工作表总数
     * @param activeSheet     本次指定读取的工作表名；未指定（全表模式）时为 {@code null}
     */
    public record SheetSummary(List<String> sheetNames, int totalSheetCount, @Nullable String activeSheet) {
        public SheetSummary {
            sheetNames = sheetNames == null ? List.of() : List.copyOf(sheetNames);
        }
    }
}
