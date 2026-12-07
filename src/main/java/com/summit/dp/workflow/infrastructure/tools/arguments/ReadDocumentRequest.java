package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** {@code read_document} 的参数：传入工作区内（或完全访问档下的本机）文档路径。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReadDocumentRequest {
    private String path;
}
