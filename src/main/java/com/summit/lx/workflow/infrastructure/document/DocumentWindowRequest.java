package com.summit.lx.workflow.infrastructure.document;

import lombok.Builder;
import lombok.Value;
import org.jspecify.annotations.Nullable;

/**
 * 文档窗口提取请求：描述字符预算及可选的行、幻灯片页码与工作表定位条件。
 *
 * <p>服务于 {@code read_document} 的分段续读模式，超限时由提取器干净早停并返回续读坐标，
 * 区别于上传内联解析（{@code ChatDocumentResolver}）的严格拒收语义。</p>
 */
@Value
@Builder
public class DocumentWindowRequest {

    /** 单次提取允许的最大 Unicode 码点字符数（至少为 1）。 */
    int maxChars;

    /** 1 基起始逻辑行号（缺省从第 1 行开始）。 */
    @Builder.Default
    int startLine = 1;

    /** 可选 1 基起始页码（当前用于 PPTX 幻灯片范围）。 */
    @Nullable
    Integer startPage;

    /** 可选 1 基结束页码（闭区间，当前用于 PPTX 幻灯片范围）。 */
    @Nullable
    Integer endPage;

    /** 可选工作表名称（当前用于 XLSX 指定表直达）。 */
    @Nullable
    String sheet;
}
