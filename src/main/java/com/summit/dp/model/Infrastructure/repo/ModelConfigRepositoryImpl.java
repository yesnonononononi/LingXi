package com.summit.dp.model.Infrastructure.repo;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.dp.model.Infrastructure.persistence.po.ModelConfigPO;
import com.summit.dp.model.domain.model.ModelCapability;
import com.summit.dp.model.domain.model.ModelConfig;
import com.summit.dp.model.domain.repo.ModelConfigRepository;
import com.summit.dp.user_configs.domain.model.ReasoningEffort;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Repository
@Slf4j
public class ModelConfigRepositoryImpl extends AbstractJsonRepository<ModelConfig, ModelConfigPO> implements ModelConfigRepository {
    public ModelConfigRepositoryImpl(
            @Value("${lingxi.config.model.path:${user.home}/.lingxi/config/models.json}") String path) {
        super(Path.of(path), ModelConfigPO.class);
    }

    @Override
    protected Long resolveId(ModelConfigPO po) { return po.getId(); }

    @Override
    protected ModelConfigPO prepareInsert(ModelConfigPO po, long id) {
        po.setId(id);
        if (po.getCreateTime() == null) po.setCreateTime(Instant.now());
        po.setUpdateTime(Instant.now());
        return po;
    }

    @Override
    protected ModelConfigPO prepareUpdate(ModelConfigPO previous, ModelConfigPO replacement) {
        replacement.setCreateTime(previous.getCreateTime());
        replacement.setUpdateTime(Instant.now());
        return replacement;
    }

    @Override
    protected ModelConfigPO toPO(ModelConfig modelConfig) {
        ModelConfigPO modelConfigPO = new ModelConfigPO();
        BeanUtils.copyProperties(modelConfig, modelConfigPO);
        // 领域侧是枚举、PO 侧存线上小写字面量：类型不同，BeanUtils 拷不过来，这里显式落值。
        ReasoningEffort effort = modelConfig.getReasoningEffort();
        modelConfigPO.setReasoningEffort(effort == null ? null : effort.getValue());
        return modelConfigPO;
    }

    @Override
    protected ModelConfig toModel(ModelConfigPO modelConfigPO) {
        ModelConfig modelConfig = new ModelConfig(
                modelConfigPO.getId(),
                modelConfigPO.getBaseUrl(),
                modelConfigPO.getApiKey(),
                modelConfigPO.getModelName(),
                modelConfigPO.getProvider(),
                modelConfigPO.getProviderConfigId(),
                modelConfigPO.isVision(),
                modelConfigPO.isUseProvider(),
                capabilityOf(modelConfigPO),
                modelConfigPO.getProtocol(),
                ReasoningEffort.fromValue(modelConfigPO.getReasoningEffort())
        );
        BeanUtils.copyProperties(modelConfigPO, modelConfig);
        return modelConfig;
    }

    /** 旧记录没有用途字段，按当时写下的媒体标记回填。 */
    private static ModelCapability capabilityOf(ModelConfigPO po) {
        return po.getCapability() == null ? ModelCapability.ofLegacyProvider(po.getProvider()) : po.getCapability();
    }

    @Override
    public IPage<ModelConfig> page(Integer page, Integer pageSize) {
       return   queryByPage(page,pageSize);
    }

    @Override
    public List<ModelConfig> findAll() {
        return store.access(false, records -> records.stream()
                .sorted(Comparator.comparing(ModelConfigPO::getId, Comparator.nullsLast(Long::compareTo)))
                .map(this::toModel).toList());
    }

    @Override
    public Long saveAndReturnId(ModelConfig entity) {
        Number id = save(entity, ModelConfigPO::getId);
        return id == null ? null : id.longValue();
    }

    @Override
    public Optional<ModelConfig> findById(@NonNull Long id) {
        return super.findById(id);
    }
}
