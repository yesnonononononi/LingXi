package com.summit.lx.personalization.infrastructure.repository;

import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.lx.personalization.domain.model.Personalization;
import com.summit.lx.personalization.domain.model.ReplyStylePreset;
import com.summit.lx.personalization.domain.repository.PersonalizationRepository;
import com.summit.lx.personalization.infrastructure.persistence.po.PersonalizationPO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 个性化设置独立落盘，避免与模型和通用配置互相覆盖。 */
@Repository
public class PersonalizationRepositoryImpl extends AbstractJsonRepository<Personalization, PersonalizationPO>
        implements PersonalizationRepository {

    public PersonalizationRepositoryImpl(@Value("${lingxi.config.personalization.path:${user.home}/.lingxi/config/personalization.json}") String path) {
        super(Path.of(path), PersonalizationPO.class);
    }

    @Override
    protected Long resolveId(PersonalizationPO po) {
        return po.getId();
    }

    @Override
    protected PersonalizationPO prepareInsert(PersonalizationPO po, long id) {
        po.setId(id);
        if (po.getCreateAt() == null) po.setCreateAt(Instant.now());
        po.setUpdateAt(Instant.now());
        return po;
    }

    @Override
    protected PersonalizationPO prepareUpdate(PersonalizationPO previous, PersonalizationPO replacement) {
        replacement.setCreateAt(previous.getCreateAt());
        replacement.setUpdateAt(Instant.now());
        return replacement;
    }

    @Override
    protected Personalization toModel(PersonalizationPO po) {
         return Personalization.builder()
                 .id(po.getId())
                 .replyStyle(ReplyStylePreset.resolveStored(po.getReplyStyle()))
                 .title(po.getTitle())
                 .commonAgentName(po.getCommonAgentName())
                 .customInstruction(po.getCustomInstruction())
                 .shortcuts(po.getShortcuts() == null ? null : new LinkedHashMap<>(po.getShortcuts()))
                 .createAt(po.getCreateAt())
                 .updateAt(po.getUpdateAt())
                 .build();
    }

    @Override
    protected PersonalizationPO toPO(Personalization model) {
        return PersonalizationPO.builder()
                .id(model.getId())
                .replyStyle(model.getReplyStyle())
                .title(model.getTitle())
                .commonAgentName(model.getCommonAgentName())
                .customInstruction(model.getCustomInstruction())
                .shortcuts(model.getShortcuts() == null ? null : new LinkedHashMap<>(model.getShortcuts()))
                .createAt(model.getCreateAt())
                .updateAt(model.getUpdateAt())
                .build();
    }

    /** 已存在则直接返回；缺失时在写锁内复检后再建，两个并发首次读取不会各自插入。 */
    @Override
    public Personalization current(long id, Supplier<Personalization> factory) {
        Optional<Personalization> existing = store.access(false, records -> records.stream()
                .filter(po -> Objects.equals(po.getId(), id)).findFirst().map(this::toModel));
        if (existing.isPresent()) return existing.get();
        return store.access(true, records -> {
            for (PersonalizationPO po : records) {
                if (Objects.equals(po.getId(), id)) return toModel(po);
            }
            PersonalizationPO saved = prepareInsert(toPO(factory.get()), id);
            records.add(saved);
            return toModel(saved);
        });
    }

    /** 读改写在同一次文件访问内完成，避免并发局部更新用旧记录覆盖新字段。 */
    @Override
    public Optional<Personalization> modify(long id, Consumer<Personalization> change) {
        return store.access(true, records -> {
            for (int i = 0; i < records.size(); i++) {
                PersonalizationPO previous = records.get(i);
                if (!Objects.equals(previous.getId(), id)) continue;
                Personalization model = toModel(previous);
                change.accept(model);
                records.set(i, prepareUpdate(previous, toPO(model)));
                return Optional.of(model);
            }
            return Optional.empty();
        });
    }
}
