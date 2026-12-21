package com.summit.dp.shared.model;

import com.summit.dp.shared.exception.ClientException;

import java.util.Locale;

/**
 * 语音识别模式：云端模型（{@link #CLOUD}）或本地推理引擎（{@link #LOCAL}）。
 *
 * <p>缺省为 {@link #CLOUD}，存量设置未写入 {@code mode} 时保持原有云端行为。</p>
 */
public enum TranscriptionMode {
    CLOUD,
    LOCAL;

    /** 未配置时的默认识别模式。 */
    public static final TranscriptionMode DEFAULT = CLOUD;

    /**
     * 宽松解析（用于读库兼容）：空值或未知值返回 {@code null}，由读取侧回落默认值。
     */
    public static TranscriptionMode fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (TranscriptionMode mode : values()) {
            if (mode.name().equals(normalized)) {
                return mode;
            }
        }
        return null;
    }

    /**
     * 严格解析（用于写入校验）：非空但不在白名单内时抛业务异常，避免静默回落造成契约失真。
     */
    public static TranscriptionMode parseStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        TranscriptionMode parsed = fromString(raw);
        if (parsed == null) {
            throw new ClientException("语音识别模式不支持: " + raw + "，可选 CLOUD/LOCAL");
        }
        return parsed;
    }
}
