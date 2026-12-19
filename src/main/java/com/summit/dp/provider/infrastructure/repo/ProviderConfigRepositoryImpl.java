package com.summit.dp.provider.infrastructure.repo;

import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.dp.provider.domain.model.ProviderConfig;
import com.summit.dp.provider.domain.repo.ProviderConfigRepository;
import com.summit.dp.provider.infrastructure.persistence.po.ProviderConfigPO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 提供商配置仓储：providers.json 是唯一真源。
 *
 * <p>与模型配置同构（{@link AbstractJsonRepository}）：配置全部走 JSON 文件，
 * 库里不再有对应表（V44 已退休）。</p>
 */
@Repository
public class ProviderConfigRepositoryImpl
        extends AbstractJsonRepository<ProviderConfig, ProviderConfigPO>
        implements ProviderConfigRepository {

    private static final Comparator<ProviderConfigPO> DISPLAY_ORDER =
            Comparator.comparingInt((ProviderConfigPO po) -> po.getSortOrder() == null ? 0 : po.getSortOrder())
                    .thenComparing(ProviderConfigPO::getName, Comparator.nullsLast(String::compareTo));

    public ProviderConfigRepositoryImpl(
            @Value("${lingxi.config.provider.path:${user.home}/.lingxi/config/providers.json}") String path) {
        super(Path.of(path), ProviderConfigPO.class);
    }

    @Override
    protected Long resolveId(ProviderConfigPO po) {
        return po.getId();
    }

    @Override
    protected ProviderConfigPO prepareInsert(ProviderConfigPO po, long id) {
        Instant now = Instant.now();
        po.setId(id);
        if (po.getCreateTime() == null) po.setCreateTime(now);
        po.setUpdateTime(now);
        return po;
    }

    @Override
    protected ProviderConfigPO prepareUpdate(ProviderConfigPO previous, ProviderConfigPO replacement) {
        replacement.setCreateTime(previous.getCreateTime());
        replacement.setUpdateTime(Instant.now());
        return replacement;
    }

    @Override
    protected ProviderConfigPO toPO(ProviderConfig model) {
        return ProviderConfigPO.builder()
                .id(model.getId())
                .name(model.getName())
                .icon(model.getIcon())
                .baseUrl(model.getBaseUrl())
                .apiKey(model.getApiKey())
                .sortOrder(model.getSortOrder())
                .headers(model.getHeaders().isEmpty() ? null : model.getHeaders())
                .build();
    }

    @Override
    protected ProviderConfig toModel(ProviderConfigPO po) {
        // 基础地址到手即归一：老 JSON 里可能只存到站点根，读一次就补齐版本段，下次保存回写同一形态。
        return new ProviderConfig(po.getId(), po.getName(), po.getIcon(),
                ProviderConfig.normalizeBaseUrl(po.getBaseUrl()), po.getApiKey(), po.getSortOrder(),
                po.getHeaders() == null ? java.util.Map.of() : po.getHeaders());
    }

    @Override
    public Long saveAndReturnId(ProviderConfig config) {
        return save(config, ProviderConfigPO::getId).longValue();
    }

    @Override
    public List<ProviderConfig> findAll() {
        return store.access(false, records -> records.stream()
                .sorted(DISPLAY_ORDER).map(this::toModel).toList());
    }

    @Override
    public boolean existsByName(String name, Long excludeId) {
        if (name == null || name.isBlank()) return false;
        String target = name.trim();
        return store.access(false, records -> records.stream()
                .filter(po -> excludeId == null || !Objects.equals(po.getId(), excludeId))
                .map(ProviderConfigPO::getName)
                .filter(Objects::nonNull)
                .anyMatch(existing -> existing.trim().equalsIgnoreCase(target)));
    }
}
