package com.summit.lx.agent.infrastructure.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.agent.infrastructure.persistence.po.AgentPO;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Agent 仓储：JSON 文件存储（{@code agents.json}），库内 {@code agent} 表已由 V45 退休。
 *
 * <p>{@code toolList} 与 {@code requireSkills} 在记录里都存 JSON 数组字符串：
 * {@code toolList} 额外兼容历史数据的逗号分隔写法。</p>
 */
@Repository
@Slf4j
public class AgentRepositoryImpl extends AbstractJsonRepository<Agent, AgentPO>
        implements AgentRepository {

    private static final String SEPARATOR = ",";

    private final ObjectMapper objectMapper;

    public AgentRepositoryImpl(ObjectMapper objectMapper,
                               @Value("${lingxi.config.agent.path:${user.home}/.lingxi/config/agents.json}") String path) {
        super(Path.of(path), AgentPO.class);
        this.objectMapper = objectMapper;
    }

    @Override
    protected Long resolveId(AgentPO po) {
        return po.getId();
    }

    @Override
    protected AgentPO prepareInsert(AgentPO po, long id) {
        Instant now = Instant.now();
        return po.toBuilder()
                .id(id)
                .createTime(po.getCreateTime() == null ? now : po.getCreateTime())
                .updateTime(now)
                .build();
    }

    @Override
    protected AgentPO prepareUpdate(AgentPO previous, AgentPO replacement) {
        return replacement.toBuilder()
                .createTime(previous.getCreateTime())
                .updateTime(Instant.now())
                .build();
    }

    @Override
    public Collection<Agent> findList(Collection<Long> ids) {
        return super.findList(ids);
    }

    @Override
    public Collection<Agent> findDelegatable() {
        // 已禁用的 Agent 不再进目录：禁用是用户撤下内置能力的唯一手段，
        // 目录还列着它就等于撤不掉。
        return store.access(false, records -> records.stream()
                .filter(po -> Boolean.TRUE.equals(po.getDelegatable()))
                .sorted(Comparator.comparing(AgentPO::getId))
                .map(this::toModel)
                .filter(Agent::enabled)
                .toList());
    }

    @Override
    public Optional<Agent> findByBuiltinKey(String builtinKey) {
        if (builtinKey == null || builtinKey.isBlank()) return Optional.empty();
        return store.access(false, records -> records.stream()
                .filter(po -> builtinKey.equals(po.getBuiltinKey()))
                .findFirst()
                .map(this::toModel));
    }

    @Override
    public Optional<Agent> findByExternalPeerKey(String peerKey) {
        if (peerKey == null || peerKey.isBlank()) return Optional.empty();
        return store.access(false, records -> records.stream()
                .filter(po -> peerKey.equals(po.getExternalPeerKey()))
                .findFirst()
                .map(this::toModel));
    }

    /**
     * 按标识一次删掉整批记录。
     *
     * <p>一次 {@code store.access} 过滤完：逐条 {@code delete} 要反复把全量列表拷进拷出，
     * 提交前只是白做工（真正落盘仍由事务提交时的同步回调做一次）。</p>
     */
    @Override
    public void deleteByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return;
        store.access(true, records -> records.removeIf(po -> ids.contains(resolveId(po))));
    }

    /** 新增并回传生成的标识：取号回调由框架 save 给出，仓储不另造一套 id 规则。 */
    @Override
    public Long saveReturningId(Agent agent) {
        return save(agent, AgentPO::getId).longValue();
    }

    /** 判存在、判外部与整批写入在同一次文件访问内完成，并发期间别人改的字段不会被旧记录覆盖。 */
    @Override
    public List<Agent> changeModel(List<Long> ids, Long modelId) {
        if (ids == null || ids.isEmpty()) return List.of();
        return store.access(true, records -> {
            Map<Long, Integer> indexById = new HashMap<>();
            for (int i = 0; i < records.size(); i++) indexById.put(resolveId(records.get(i)), i);
            List<Agent> changed = new ArrayList<>();
            for (Long id : ids) {
                Integer index = indexById.get(id);
                if (index == null) throw new ClientException("部分智能体不存在，请刷新列表后重试");
                Agent agent = toModel(records.get(index));
                if (agent.isExternal()) {
                    throw new ClientException("外部智能体「" + agent.getName() + "」不由本地基座模型驱动，请取消勾选后重试");
                }
                agent.changeModelBinding(modelId, false);
                changed.add(agent);
            }
            for (Agent agent : changed) {
                int index = indexById.get(agent.getId());
                records.set(index, prepareUpdate(records.get(index), toPO(agent)));
            }
            return changed;
        });
    }

    @Override
    protected Agent toModel(AgentPO po) {
        return Agent.builder()
                .id(po.getId())
                .name(po.getName())
                .modelId(po.getModelId())
                .followDefaultModel(resolveFollowDefault(po))
                .toolList(parseList(po.getToolList()))
                .requireSkills(parseList(po.getRequireSkills()))
                .prompt(po.getPrompt())
                .description(po.getDescription())
                .avatar(po.getAvatar())
                .delegatable(Boolean.TRUE.equals(po.getDelegatable()))
                .followDefaultPermission(resolveFollowDefaultPermission(po))
                .permissionMode(AgentPermissionMode.fromRecord(po.getPermissionMode()))
                .reasoningEffort(po.getReasoningEffort())
                .maxSteps(po.getMaxSteps())
                .kind(AgentKind.parseRequired(po.getKind()))
                .builtinKey(po.getBuiltinKey())
                .externalPeerKey(po.getExternalPeerKey())
                .status(po.getStatus())
                .createAt(po.getCreateTime())
                .updateAt(po.getUpdateTime())
                .build();
    }

    @Override
    protected AgentPO toPO(Agent model) {
       return AgentPO.builder()
               .id(model.getId())
               .name(model.getName())
               .modelId(model.getModelId())
               .followDefaultModel(model.isFollowDefaultModel())
               .toolList(writeList(model.getToolList()))
               .requireSkills(writeList(model.getRequireSkills()))
               .prompt(model.getPrompt())
               .description(model.getDescription())
               .avatar(model.getAvatar())
               .delegatable(model.isDelegatable())
               .followDefaultPermission(model.isFollowDefaultPermission())
               .permissionMode(model.getPermissionMode() == null ? null : model.getPermissionMode().name())
               .reasoningEffort(model.getReasoningEffort())
               .maxSteps(model.getMaxSteps())
               .kind(model.effectiveKind().name())
               .builtinKey(model.getBuiltinKey())
               .externalPeerKey(model.getExternalPeerKey())
               .status(model.getStatus())
               .createTime(model.getCreateAt())
               .updateTime(model.getUpdateAt())
               .build();
    }

    /**
     * 跟随默认位的历史归一：旧记录没有这一位（null），那时「模型留空」就是跟随默认模型，
     * 所以缺位 + 未绑定模型归一为 true，缺位 + 已绑定模型归一为 false；新记录直接读存值。
     */
    private static boolean resolveFollowDefault(AgentPO po) {
        if (po.getFollowDefaultModel() != null) return po.getFollowDefaultModel();
        return po.getModelId() == null;
    }

    /**
     * 跟随默认档位的历史归一：旧记录没有这一位（null），那时档位只写过具体档位或空值 ——
     * 空值即从没自定义过，归一为跟随默认档位；新记录直接读存值。
     */
    private static boolean resolveFollowDefaultPermission(AgentPO po) {
        if (po.getFollowDefaultPermission() != null) return po.getFollowDefaultPermission();
        return po.getPermissionMode() == null || po.getPermissionMode().isBlank();
    }

    private List<String> parseList(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        String trimmed = raw.trim();
        if (trimmed.startsWith("[")) {
            try {
                List<String> tools = objectMapper.readValue(trimmed, new TypeReference<List<String>>() {
                });
                return tools == null ? List.of() : tools;
            } catch (Exception e) {
                log.warn("工具列表不是合法 JSON，回退为逗号分隔解析: {}", trimmed);
            }
        }
        return Arrays.stream(trimmed.split(SEPARATOR))
                .map(String::trim)
                .filter(tool -> !tool.isEmpty())
                .toList();
    }

    private String writeList(List<String> values) {
        if (values == null || values.isEmpty()) return null;
        List<String> cleaned = values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .toList();
        if (cleaned.isEmpty()) return null;
        try {
            return objectMapper.writeValueAsString(cleaned);
        } catch (Exception e) {
            log.warn("名单序列化失败，回退为逗号分隔: {}", cleaned);
            return String.join(SEPARATOR, cleaned);
        }
    }
}
