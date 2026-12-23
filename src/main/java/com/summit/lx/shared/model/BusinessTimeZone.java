package com.summit.lx.shared.model;

import com.summit.lx.shared.exception.ClientException;

import java.time.DateTimeException;
import java.time.ZoneId;

/**
 * 统计业务的时区口径：{@code SYSTEM} 表示跟随本机，其余按 IANA 时区 ID 解释。
 *
 * <p>放在 {@code shared}：设置侧写入校验（user_configs）与统计侧读侧切天（stats）必须走同一个判据，
 * 否则「能存进去的时区」和「能算出来的时区」会分叉。</p>
 */
public final class BusinessTimeZone {

    /** 配置里表示「跟随本机时区」的字面值。 */
    public static final String SYSTEM = "SYSTEM";

    private BusinessTimeZone() {
    }

    /**
     * 解析生效时区：空值或 {@code SYSTEM} 取本机默认时区，其余按 IANA ID 解析。
     *
     * <p>非法 ID 直接失败而不是静默回落系统时区：回落会让用户以为时区切换生效了，
     * 而统计数字悄悄停在旧口径上，这类「成功但不对」最难排查。</p>
     *
     * @param raw 配置值或查询参数
     * @return 生效时区
     */
    public static ZoneId resolve(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty() || SYSTEM.equalsIgnoreCase(trimmed)) {
            return ZoneId.systemDefault();
        }
        try {
            return ZoneId.of(trimmed);
        } catch (DateTimeException invalid) {
            throw new ClientException("时区不支持: " + raw + "（可用 SYSTEM 或 IANA 时区 ID，例如 Asia/Shanghai）");
        }
    }

    /** 归一存储值：空值归为 {@link #SYSTEM}，其余按解析结果回写 IANA ID。 */
    public static String normalize(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty() || SYSTEM.equalsIgnoreCase(trimmed)) {
            return SYSTEM;
        }
        return resolve(trimmed).getId();
    }
}
