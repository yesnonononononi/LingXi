package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReadFileRequest {
    private String path;
    @JsonAlias("start_line")
    private Integer startLine;
    @JsonAlias("end_line")
    private Integer endLine;
}
