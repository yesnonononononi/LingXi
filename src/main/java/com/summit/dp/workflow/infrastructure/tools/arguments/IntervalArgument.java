package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

import java.util.Arrays;

/**
 * 固定间隔调度参数：值与单位分开给，省掉模型自己算毫秒的乘法错误。
 *
 * <p>创建与修改共用同一份结构 —— 两处各自内嵌一个同名类会让「单位可选值」这类口径漂成两份。</p>
 */
@Data
public class IntervalArgument {

    private Integer value;
    private String unit;

    /** 模型可选的间隔单位：秒级交给定时任务没有真实需求，且会逼近调度扫描粒度。 */
    public enum Unit {
        MINUTE, HOUR, DAY;

        public static Unit parse(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new ToolArgumentException("interval.unit 不能为空，可选 " + Arrays.toString(values()));
            }
            try {
                return valueOf(raw.trim().toUpperCase());
            } catch (IllegalArgumentException unknown) {
                throw new ToolArgumentException(
                        "不支持的间隔单位: " + raw + "，可选 " + Arrays.toString(values()));
            }
        }
    }
}
