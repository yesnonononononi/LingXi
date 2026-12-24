package com.summit.lx.user_configs.domain.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.shared.config.PlainLongSerializer;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.BusinessTimeZone;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Locale;
import java.util.Set;

/**
 * 用量统计偏好（对应 {@code settings.json} 的 {@code profileStats} 分组）。
 *
 * <p>部分更新时字段可为 {@code null}（表示保持原值）；读取侧经 {@link #resolved(ProfileStats)}
 * 归一后保证全部字段非空且合法。</p>
 *
 * <p>{@code weekStartsOn} 与 {@code heatmapPalette} 只影响前端展示（每周分桶边界与配色），
 * 不改变后端任何统计数值；{@code includeAutomation} 与 {@code businessTimeZone}
 * 则决定后端聚合口径（是否剔除定时任务与子代理、按哪个时区切天）。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ProfileStats {

    public static final boolean DEFAULT_INCLUDE_AUTOMATION = true;
    public static final boolean DEFAULT_DAILY_ALERT_ENABLED = false;
    public static final long DEFAULT_DAILY_ALERT_THRESHOLD_TOKENS = 20_000_000L;
    public static final String DEFAULT_WEEK_STARTS_ON = "MONDAY";
    public static final String DEFAULT_HEATMAP_PALETTE = "BLUE";

    private static final Set<String> ALLOWED_WEEK_STARTS_ON = Set.of("MONDAY", "SUNDAY");
    private static final Set<String> ALLOWED_HEATMAP_PALETTES = Set.of("BLUE", "GREEN", "GRAY");

    /** 统计是否计入定时任务与子代理轮次。 */
    private Boolean includeAutomation;
    /** 单日用量超限提醒开关。 */
    private Boolean dailyAlertEnabled;
    /**
     * 单日用量阈值（token）；0 表示不设阈值。
     *
     * <p>{@link JsonSerialize} 不能省：全局把 {@code Long} 序列化成字符串（防雪花 ID 丢精度），
     * 而统计量前端要拿去做比较 —— 收到 {@code "50000000"} 会静默回落成默认阈值，
     * 保存开关时再把默认值写回去，等于把用户设的阈值覆盖掉。</p>
     */
    @JsonSerialize(using = PlainLongSerializer.class)
    private Long dailyAlertThresholdTokens;
    /** 热力图周首日：MONDAY / SUNDAY（纯前端展示）。 */
    private String weekStartsOn;
    /** 热力图色阶：BLUE / GREEN / GRAY（纯前端展示）。 */
    private String heatmapPalette;
    /** 业务时区：SYSTEM 或 IANA 时区 ID，决定切天口径。 */
    private String businessTimeZone;

    public static ProfileStats defaults() {
        return ProfileStats.builder()
                .includeAutomation(DEFAULT_INCLUDE_AUTOMATION)
                .dailyAlertEnabled(DEFAULT_DAILY_ALERT_ENABLED)
                .dailyAlertThresholdTokens(DEFAULT_DAILY_ALERT_THRESHOLD_TOKENS)
                .weekStartsOn(DEFAULT_WEEK_STARTS_ON)
                .heatmapPalette(DEFAULT_HEATMAP_PALETTE)
                .businessTimeZone(BusinessTimeZone.SYSTEM)
                .build();
    }

    /** 读取侧归一：缺失字段回落默认值，时区按 IANA 解析，枚举档位必须落在白名单内。 */
    public static ProfileStats resolved(ProfileStats raw) {
        if (raw == null) {
            return defaults();
        }
        return ProfileStats.builder()
                .includeAutomation(raw.includeAutomation == null
                        ? DEFAULT_INCLUDE_AUTOMATION : raw.includeAutomation)
                .dailyAlertEnabled(raw.dailyAlertEnabled == null
                        ? DEFAULT_DAILY_ALERT_ENABLED : raw.dailyAlertEnabled)
                .dailyAlertThresholdTokens(raw.dailyAlertThresholdTokens == null
                        ? DEFAULT_DAILY_ALERT_THRESHOLD_TOKENS : Math.max(0L, raw.dailyAlertThresholdTokens))
                .weekStartsOn(normalizeWeekStartsOn(raw.weekStartsOn))
                .heatmapPalette(normalizeHeatmapPalette(raw.heatmapPalette))
                .businessTimeZone(normalizeTimeZone(raw.businessTimeZone))
                .build();
    }

    /** 将局部 patch 合并到当前配置上：仅非 null 字段生效，未传字段保持原值。 */
    public static ProfileStats mergePatch(ProfileStats current, ProfileStats patch) {
        ProfileStats base = resolved(current);
        if (patch == null) {
            return base;
        }
        if (patch.dailyAlertThresholdTokens != null && patch.dailyAlertThresholdTokens < 0L) {
            throw new ClientException("单日用量提醒阈值不能为负: " + patch.dailyAlertThresholdTokens);
        }
        return resolved(ProfileStats.builder()
                .includeAutomation(patch.includeAutomation != null ? patch.includeAutomation : base.includeAutomation)
                .dailyAlertEnabled(patch.dailyAlertEnabled != null ? patch.dailyAlertEnabled : base.dailyAlertEnabled)
                .dailyAlertThresholdTokens(patch.dailyAlertThresholdTokens != null
                        ? patch.dailyAlertThresholdTokens : base.dailyAlertThresholdTokens)
                .weekStartsOn(patch.weekStartsOn != null ? patch.weekStartsOn : base.weekStartsOn)
                .heatmapPalette(patch.heatmapPalette != null ? patch.heatmapPalette : base.heatmapPalette)
                .businessTimeZone(patch.businessTimeZone != null ? patch.businessTimeZone : base.businessTimeZone)
                .build());
    }

    private static String normalizeWeekStartsOn(String raw) {
        if (raw == null) {
            return DEFAULT_WEEK_STARTS_ON;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_WEEK_STARTS_ON.contains(normalized)) {
            throw new ClientException("周首日只支持 MONDAY 或 SUNDAY: " + raw);
        }
        return normalized;
    }

    private static String normalizeHeatmapPalette(String raw) {
        if (raw == null) {
            return DEFAULT_HEATMAP_PALETTE;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_HEATMAP_PALETTES.contains(normalized)) {
            throw new ClientException("热力图配色只支持 BLUE / GREEN / GRAY: " + raw);
        }
        return normalized;
    }

    private static String normalizeTimeZone(String raw) {
        try {
            return BusinessTimeZone.normalize(raw);
        } catch (ClientException invalid) {
            throw invalid;
        }
    }
}
