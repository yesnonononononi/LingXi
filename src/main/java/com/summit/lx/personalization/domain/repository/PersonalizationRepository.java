package com.summit.lx.personalization.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.lx.personalization.domain.model.Personalization;

import java.util.Collection;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Personalization 领域仓储（生成骨架）
 */
public interface PersonalizationRepository extends RepositoryTemplate<Personalization, Long> {

    /**
     * 按标识集合批量查询（生成骨架，供应用层 queryIn 使用）
     */
    Collection<Personalization> findList(Collection<Long> ids);

    /**
     * 读取指定标识的配置；不存在时用工厂值创建。
     *
     * <p>读取与创建在同一文件锁内完成：先读后写会让两个并发首次读取各自尝试插入同一条记录。</p>
     *
     * @param id      配置标识
     * @param factory 缺失时的初始值
     * @return 现有或新建的配置
     */
    Personalization current(long id, Supplier<Personalization> factory);

    /**
     * 在同一文件锁内读改写指定配置，避免并发局部更新互相覆盖。
     *
     * @param id     配置标识
     * @param change 在最新记录上施加的修改
     * @return 修改后的配置；记录不存在时为空且不改动任何记录
     */
    Optional<Personalization> modify(long id, Consumer<Personalization> change);
}
