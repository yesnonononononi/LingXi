package com.summit.lx.model.infrastructure.repo;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.lx.model.infrastructure.persistence.po.ModelConfigPO;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.model.domain.model.ModelConfig;
import com.summit.lx.model.domain.repo.ModelConfigRepository;
import com.summit.lx.shared.model.PageSlice;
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
        modelConfigPO.setHeaders(modelConfig.getHeaders().isEmpty() ? null : modelConfig.getHeaders());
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
                modelConfigPO.getHeaders() == null ? java.util.Map.of() : modelConfigPO.getHeaders()
        );
        BeanUtils.copyProperties(modelConfigPO, modelConfig);
        return modelConfig;
    }

    /** 旧记录没有用途字段，按当时写下的媒体标记回填。 */
    private static ModelCapability capabilityOf(ModelConfigPO po) {
        return po.getCapability() == null ? ModelCapability.ofLegacyProvider(po.getProvider()) : po.getCapability();
    }

    @Override
    public PageSlice<ModelConfig> page(Integer page, Integer pageSize) {
        IPage<ModelConfig> source = queryByPage(page, pageSize);
        return new PageSlice<>(source.getCurrent(), source.getSize(), source.getTotal(), source.getRecords());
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
