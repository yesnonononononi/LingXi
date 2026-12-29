package com.summit.lx.model.domain.repo;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.lx.model.domain.model.ModelConfig;
import com.summit.lx.shared.model.PageSlice;

import java.util.List;

public interface ModelConfigRepository extends RepositoryTemplate<ModelConfig,Long> {
    PageSlice<ModelConfig> page(Integer page, Integer pageSize);

    /** 全量列表：提供商聚合分组一次取完，避免分页接口拿不全。 */
    List<ModelConfig> findAll();

    /** 返回稳定 ID，供用户设置和 Agent 引用。 */
    Long saveAndReturnId(ModelConfig entity);

    /**
     * 在同一文件锁内判重并插入模型行：{@link ModelConfig#identityKey()} 已存在的候选跳过。
     *
     * <p>判重与插入必须一次完成：先读后写会让两个并发批次各自通过判重后插入同名行。</p>
     *
     * @param candidates 待插入的模型，同批内不重复
     * @return 被跳过的模型名，顺序与入参一致
     */
    List<String> saveMissing(List<ModelConfig> candidates);
}
