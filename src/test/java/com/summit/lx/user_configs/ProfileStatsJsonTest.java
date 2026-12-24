package com.summit.lx.user_configs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.user_configs.domain.model.ProfileStats;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用量统计偏好的 JSON 契约。
 *
 * <p>全局把 {@code Long} 序列化成字符串（防雪花 ID 丢精度），统计量必须显式输出数字 ——
 * 前端拿着字符串比较会静默回落成默认阈值，接着保存开关时再把默认值写回后端。</p>
 */
class ProfileStatsJsonTest {

    private final ObjectMapper mapper = new JsonConfig().objectMapper();

    @Test
    @DisplayName("单日提醒阈值输出数字，不是字符串")
    void alertThresholdSerializesAsNumber() throws Exception {
        JsonNode node = mapper.readTree(mapper.writeValueAsString(ProfileStats.defaults()));
        JsonNode threshold = node.get("dailyAlertThresholdTokens");

        assertTrue(threshold.isNumber(),
                "阈值必须是 JSON 数字；字符串会让前端的 typeof === 'number' 判定为 false");
        assertEquals(ProfileStats.DEFAULT_DAILY_ALERT_THRESHOLD_TOKENS, threshold.asLong());
    }

    @Test
    @DisplayName("用户保存的阈值原样回传，不被默认值覆盖")
    void savedThresholdSurvivesRoundTrip() throws Exception {
        ProfileStats saved = ProfileStats.builder()
                .includeAutomation(true)
                .dailyAlertEnabled(true)
                .dailyAlertThresholdTokens(50_000_000L)
                .build();

        JsonNode node = mapper.readTree(mapper.writeValueAsString(saved));

        assertEquals(50_000_000L, node.get("dailyAlertThresholdTokens").asLong());
    }
}
