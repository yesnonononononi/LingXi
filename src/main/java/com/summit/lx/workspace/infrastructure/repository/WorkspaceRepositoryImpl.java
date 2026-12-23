package com.summit.lx.workspace.infrastructure.repository;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.lx.workspace.application.policy.WorkspaceDirResolver;
import com.summit.lx.workspace.domain.model.Workspace;
import com.summit.lx.workspace.domain.repository.WorkspaceRepository;
import com.summit.lx.workspace.infrastructure.persistence.po.WorkspacePO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * 工作空间仓储：JSON 文件存储（{@code workspaces.json}），库内 {@code workspace} 表已由 V45 退休。
 *
 * <p>列表口径是<b>最近登记在前</b>（{@code id} 倒序），与退休前的 {@code ORDER BY id DESC} 一致。
 * 基类分页按 id 升序，故这里自己实现倒序分页——改口径会让侧栏项目顺序整体翻转。</p>
 */
@Repository
public class WorkspaceRepositoryImpl extends AbstractJsonRepository<Workspace, WorkspacePO>
        implements WorkspaceRepository {

    public WorkspaceRepositoryImpl(
            @Value("${lingxi.config.workspace.path:${user.home}/.lingxi/config/workspaces.json}") String path) {
        super(Path.of(path), WorkspacePO.class);
    }

    @Override
    protected Long resolveId(WorkspacePO po) {
        return po.getId();
    }

    @Override
    protected WorkspacePO prepareInsert(WorkspacePO po, long id) {
        Instant now = Instant.now();
        return po.toBuilder()
                .id(id)
                .createTime(po.getCreateTime() == null ? now : po.getCreateTime())
                .updateTime(now)
                .build();
    }

    @Override
    protected WorkspacePO prepareUpdate(WorkspacePO previous, WorkspacePO replacement) {
        return replacement.toBuilder()
                .createTime(previous.getCreateTime())
                .updateTime(Instant.now())
                .build();
    }

    @Override
    public Long saveAndReturnId(Workspace entity) {
        Number id = save(entity, WorkspacePO::getId);
        return id == null ? null : id.longValue();
    }

    @Override
    public List<Workspace> findByIds(Collection<Long> ids) {
        Collection<Workspace> models = findList(ids);
        return models instanceof List<Workspace> list ? list : new ArrayList<>(models);
    }

    @Override
    public Workspace findByHostDir(String hostDir) {
        if (hostDir == null) {
            return null;
        }
        // 按归一化后的路径比较：大小写（Windows 忽略）、`..`、尾部分隔符不应把同一目录拆成两条。
        // 历史记录存的是用户原始输入，未必是 realPath，所以这里只做纯字符串层面的归一化。
        Path requested = WorkspaceDirResolver.normalize(hostDir);
        return store.access(false, records -> records.stream()
                        .filter(po -> WorkspaceDirResolver.samePath(requested, po.getHostDir()))
                        .max(Comparator.comparing(WorkspacePO::getId))
                        .map(this::toModel)
                        .orElse(null));
    }

    @Override
    public List<Workspace> findAll() {
        return store.access(false, records -> records.stream()
                .sorted(Comparator.comparing(WorkspacePO::getId))
                .map(this::toModel).toList());
    }

    @Override
    public IPage<Workspace> queryByPage(int current, int size) {
        return store.access(false, records -> {
            Page<Workspace> page = new Page<>(Math.max(current, 1), Math.max(size, 1), records.size());
            long offset = (page.getCurrent() - 1) * page.getSize();
            page.setRecords(records.stream()
                    .sorted(Comparator.comparing(WorkspacePO::getId).reversed())
                    .skip(offset).limit(page.getSize()).map(this::toModel).toList());
            return page;
        });
    }

    @Override
    protected Workspace toModel(WorkspacePO po) {
        return new Workspace(
                po.getId(),
                po.getName(),
                po.getHostDir());
    }

    @Override
    protected WorkspacePO toPO(Workspace model) {
        return WorkspacePO.builder()
                .id(model.getId())
                .name(model.getName())
                .hostDir(model.getHostDir())
                .build();
    }
}
