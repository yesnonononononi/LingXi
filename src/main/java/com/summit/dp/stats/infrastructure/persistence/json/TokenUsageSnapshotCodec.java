package com.summit.dp.stats.infrastructure.persistence.json;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.summit.dp.stats.domain.model.TokenUsageSnapshot;

/**
 * 快照 JSON 编解码（{@code token_usage_summary.payload}）。
 *
 * <p><b>为什么不复用容器里的主 {@code ObjectMapper}</b>：那个实例为防雪花 ID 丢精度把
 * {@code Long} 全局序列化成字符串，还挂了执行快照的多态子类型规则。用它写这份纯数值的统计
 * 载荷会把每个 token 数都变成 {@code "3230000000"}，既浪费字节，也让「这里存的是数值」
 * 这个事实依赖别人的序列化策略。编解码口径应当由数据的形状决定，不由容器的全局约定决定。</p>
 *
 * <p><b>为什么忽略未知字段</b>：这份载荷将来会加字段（例如按日明细）。老库里的正文缺字段
 * 没问题，但新版本写进去的正文被回滚到旧版本读时要能容忍 —— 统计坏了不该让整个接口 500。</p>
 */
public final class TokenUsageSnapshotCodec {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private TokenUsageSnapshotCodec() {
    }

    /**
     * 序列化。
     *
     * @param snapshot 快照
     * @return JSON 正文
     */
    public static String encode(TokenUsageSnapshot snapshot) {
        try {
            return MAPPER.writeValueAsString(snapshot);
        } catch (Exception failure) {
            // 快照只有标量，序列化失败只可能是代码写错，直接暴露而不是落一份坏正文进去。
            throw new IllegalStateException("Token 快照序列化失败: " + failure.getMessage(), failure);
        }
    }

    /**
     * 反序列化；正文为空或损坏时退回空快照。
     *
     * <p><b>为什么容错而不是抛</b>：这份正文是读侧缓存，权威在账本。正文坏掉最坏的后果是
     * 「显示 0」等下一次收口重算，而抛异常会让设置页直接打不开 —— 代价明显不对等。</p>
     *
     * @param payload JSON 正文
     * @return 快照；无法解析时为空快照
     */
    public static TokenUsageSnapshot decode(String payload) {
        if (payload == null || payload.isBlank()) {
            return TokenUsageSnapshot.empty(null);
        }
        try {
            return MAPPER.readValue(payload, TokenUsageSnapshot.class);
        } catch (Exception malformed) {
            return TokenUsageSnapshot.empty(null);
        }
    }
}
