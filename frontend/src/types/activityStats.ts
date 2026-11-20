/**
 * 活动热力图的接口契约类型（对应后端 `com.summit.dp.stats.application.vo`）。
 *
 * <p>只描述后端真实返回的字段，不在前端"顺手"补算 total / maxCount：
 * 顶部「共 N 次」与分档阈值必须来自同一批数据，前端再算一遍等于多一份口径。</p>
 */

/** 统计口径。后端用字符串字面量传输，新增口径时前端只需扩这个联合类型。 */
export type ActivityMetric = 'user_message';

/** 有活动的一天。`day` 是本地时区的 yyyy-MM-dd。 */
export interface DailyActivityPointVO {
  day: string;
  count: number;
}

/** 一年的活动数据。`days` 稀疏：只含真正有活动的天，补零交给渲染层。 */
export interface DailyActivityVO {
  year: number;
  metric: string;
  tzOffsetMinutes: number;
  total: number;
  maxCount: number;
  days: DailyActivityPointVO[];
}
