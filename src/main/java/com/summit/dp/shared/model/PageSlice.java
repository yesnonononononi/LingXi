package com.summit.dp.shared.model;

import java.util.List;
import java.util.function.Function;

/**
 * 领域层分页载体：把「当前页记录 + 页码 / 页大小 / 总数」收成不依赖持久化框架的值对象。
 *
 * <p>领域仓储接口只依赖本类型，MyBatis-Plus 的 {@code IPage} 留在基础设施实现内部转换 ——
 * 领域层因此不再出现持久层分页类。</p>
 *
 * @param <T> 记录类型
 */
public record PageSlice<T>(long current, long size, long total, List<T> records) {

    public PageSlice {
        records = records == null ? List.of() : records;
    }

    /** 同页记录按映射函数换型，页码与总数不变。 */
    public <R> PageSlice<R> map(Function<? super T, R> mapper) {
        List<R> mapped = records.stream().map(mapper).toList();
        return new PageSlice<>(current, size, total, mapped);
    }
}
