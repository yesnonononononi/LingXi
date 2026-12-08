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
public class SearchFilesRequest {
    private String pattern;
    private String path;
    private String glob;
    @JsonAlias("ignore_case")
    private Boolean ignoreCase;
    @JsonAlias("max_results")
    private Integer maxResults;
}
