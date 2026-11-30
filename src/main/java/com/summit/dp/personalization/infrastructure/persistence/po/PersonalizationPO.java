package com.summit.dp.personalization.infrastructure.persistence.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Map;

/** 个性化设置的 JSON 记录类型（{@code personalization.json}）；库内从来没有对应表。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PersonalizationPO {
    private Long id;
    private String replyStyle;
    private String title;
    private String commonAgentName;
    private String customInstruction;
    private Map<String, String> shortcuts;
    private Instant createAt;
    private Instant updateAt;
}
