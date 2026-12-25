package com.summit.lx.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** {@code read_document} 的参数：支持工作区路径或会话附件标识，以及 PDF 分页参数。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReadDocumentRequest {
    private String path;
    @JsonAlias("attachment_id")
    private String attachmentId;
    @JsonAlias("start_page")
    private Integer startPage;
    @JsonAlias("end_page")
    private Integer endPage;
    @JsonAlias("start_line")
    private Integer startLine;
    private String sheet;
    private String mode;
}
