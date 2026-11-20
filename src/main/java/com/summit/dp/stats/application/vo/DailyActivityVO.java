package com.summit.dp.stats.application.vo;

import java.util.List;

/**
 * 一年的活动热力图数据。
 *
 * <p>{@code days} 只含有活动的天（稀疏）。前端按它补零并排格子——
 * 后端补零会让「这天没有活动」与「这天超出查询范围」变成同一种形状，前端再也分不开。</p>
 *
 * <p>{@code total} 与 {@code maxCount} 由后端一次算好：分档阈值和顶部的「共 N 次」必须
 * 来自同一批数据，否则前端再算一遍就多了一份可能与列表不一致的口径。</p>
 *
 * <p>计数一律 {@code int}：{@code Long} 在本工程会被序列化成 JSON 字符串（保雪花 ID 精度），
 * 计数跟着变字符串只会让前端到处隐式转换。计数上限离 int 的边界有十几个数量级。</p>
 *
 * @param year            查询年份（用户本地时区口径）
 * @param metric          统计口径的稳定字面量
 * @param tzOffsetMinutes UTC 换算到本地要加的分钟数（东八区 = 480）
 * @param total           全年合计次数
 * @param maxCount        单日最高次数；全年无活动时为 0
 * @param days            有活动的天，按日期升序
 */
public record DailyActivityVO(int year,
                              String metric,
                              int tzOffsetMinutes,
                              int total,
                              int maxCount,
                              List<DailyActivityPointVO> days) {
}
