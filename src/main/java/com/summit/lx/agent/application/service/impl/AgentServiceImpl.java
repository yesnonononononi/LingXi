package com.summit.lx.agent.application.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.command.AgentBatchDeleteCommand;
import com.summit.lx.agent.application.command.AgentBatchModelCommand;
import com.summit.lx.agent.application.command.AgentCommand;
import com.summit.lx.agent.application.port.TeamMembershipQuery;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Agent 应用层服务实现（生成骨架） */
@Service
@RequiredArgsConstructor
@Slf4j
public class AgentServiceImpl implements AgentService {

    /** 与前端 {@code isOk} 对齐的成功业务码 */
    private static final int SUCCESS_CODE = 1;

    private final AgentRepository repository;
    private final AgentValidator validator;
    /** 会话行：删除 Agent 前按执行体列校验引用，避免会话指到一个不存在的执行身份。 */
    private final SessionRepository sessionRepository;
    /** 团队归属：团队成员也是引用方，删除后团队里会留下悬空成员。 */
    private final TeamMembershipQuery teamMembershipQuery;

        @Override
    public Result<AgentVO> findById(Long id) {
        throwIf(id == null, "Agent标识不能为空");
        Agent model = repository.findById(id)
                .orElseThrow(() -> new ClientException("Agent不存在: " + id));
        return Result.success(toVO(model));
    }

    @Override
    public Result<PageResult<AgentVO>> findPage(Integer page, Integer pageSize) {
        int current = page == null ? 1 : Math.max(page, 1);
        int size = pageSize == null ? 10 : Math.max(pageSize, 1);
        IPage<Agent> pageResult = repository.queryByPage(current, size);
        PageResult<AgentVO> result = new PageResult<>(pageResult.getCurrent(), pageResult.getSize(),
                pageResult.getTotal(), pageResult.getRecords().stream().map(this::toVO).toList());
        return Result.success(result);
    }

    @Override
    public Result<AgentVO> add(AgentCommand command) {
        String error = validator.validateForCreate(command);
        if (error != null) throw new ClientException(error);
        Agent model = toModel(command);
        model.changeStatus(Agent.STATUS_ENABLED);
        // 新建即回传记录本身：调用方要立刻定位刚建的那一条，按名字反查在重名时会选错人。
        AgentVO vo = toVO(model);
        vo.setId(repository.saveReturningId(model));
        return Result.success(vo);
    }

        @Override
    public Result<Void> update(AgentCommand command) {
        String error = validator.validateForUpdate(command);
        if (error != null) throw new ClientException(error);
        Agent agent = repository.findById(command.getId())
                .orElseThrow(() -> new ClientException("Agent不存在: " + command.getId()));
        throwIf(agent.isExternal(), "外部智能体请在「外部连接」设置中修改");
        repository.updateById(applyChanges(command, agent));
        return Result.success();
    }

    /**
     * 批量改基座模型。
     *
     * <p>先按 id 全量取回再逐条走领域方法：只要有一个 id 取不到就整体失败 ——
     * 部分成功会让用户以为「都改了」，回头发现有人还是旧模型，比直接报错更难排查。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Result<Integer> changeModelBatch(AgentBatchModelCommand command) {
        String error = validator.validateForBatchChangeModel(command);
        if (error != null) throw new ClientException(error);

        List<Long> ids = command.getIds().stream().distinct().toList();
        List<Agent> agents = repository.changeModel(ids, command.getModelId());
        log.info("批量设置智能体模型: count={}, modelId={}", agents.size(), command.getModelId());
        // 必须走两参重载：`success(Integer)` 是「只设业务码」的版本，
        // 写成 `success(agents.size())` 会让条数落进 code、data 恒为 null。
        return Result.success(SUCCESS_CODE, agents.size());
    }

    @Override
    public Result<Void> delById(Long id) {
        throwIf(id == null, "Agent标识不能为空");
        repository.findById(id).ifPresent(agent -> {
            String blocker = findDeleteBlocker(List.of(agent));
            if (blocker != null) throw new ClientException(blocker);
            repository.delete(agent);
        });
        return Result.success();
    }

    /**
     * 批量删除智能体。
     *
     * <p>前置校验一次判完所有勾选项：有一条不可删就整批拒掉，不做部分成功 ——
     * 半删的批次在列表里看不出究竟删掉了谁，用户只会以为「都删了」。</p>
     *
     * <p><b>不开事务</b>：本方法没有任何数据库写入，唯一的持久化是一份 JSON 文件的原子写；
     * 而事务里读一份还没落盘的配置文件会让框架把它的写锁持到提交，随后写 {@code agents.json}
     * 就撞上锁序校验。事务在这里不提供原子性，只提供一类必然的失败。</p>
     */
    @Override
    public Result<Integer> batchDel(AgentBatchDeleteCommand command) {
        String error = validator.validateForBatchDelete(command);
        if (error != null) throw new ClientException(error);

        List<Long> ids = command.getIds().stream().distinct().toList();
        List<Agent> agents = new ArrayList<>(repository.findList(ids));
        throwIf(agents.size() != ids.size(), "部分智能体不存在，请刷新列表后重试");
        String blocker = findDeleteBlocker(agents);
        if (blocker != null) throw new ClientException(blocker);

        repository.deleteByIds(ids);
        log.info("批量删除智能体: count={}", ids.size());
        // 必须走两参重载：`success(Integer)` 是「只设业务码」的版本，条数会落进 code。
        return Result.success(SUCCESS_CODE, agents.size());
    }

    @Override
    public Result<List<AgentVO>> queryIn(Collection<Long> ids) {
        if (ids == null || ids.isEmpty())
            return Result.success(List.of());
        return Result.success(repository.findList(ids).stream().map(this::toVO).toList());
    }

    @Override
    public Result<List<AgentVO>> listDelegatable() {
        return Result.success(repository.findDelegatable().stream().map(this::toVO).toList());
    }

    @Override
    public AgentVO defaultAgent() {
        return toVO(repository.requireDefault());
    }

    /** 只应用本次传入（非 null）的字段；未传入表示不修改。内置主键不经接口改写。 */
    private Agent applyChanges(AgentCommand command, Agent agent) {
        if (command.getDescription() != null) agent.changeDescription(command.getDescription());
        if (command.getName() != null) agent.changeName(command.getName());
        applyModelBinding(agent, command);
        if (command.getToolList() != null) agent.changeTools(command.getToolList());
        if (command.getRequireSkills() != null) agent.changeRequireSkills(command.getRequireSkills());
        if (command.getPrompt() != null) agent.changePrompt(command.getPrompt());
        if (command.getAvatar() != null) agent.changeAvatar(command.getAvatar());
        if (command.getDelegatable() != null) agent.changeDelegatable(command.getDelegatable());
        applyPermissionBinding(agent, command);
        applyReasoningEffort(agent, command.getReasoningEffort());
        if (command.getMaxSteps() != null) agent.changeMaxSteps(command.getMaxSteps());
        return agent;
    }

    /**
     * 权限来源三态写入：显式跟随默认档位 / 绑定具体档位 / 不传（不修改）。
     *
     * <p>「取消跟随但不给档位」已由 {@code AgentValidator} 挡在入口：跟随位一旦清掉，必须有具体
     * 档位补位，否则会写出既无档位又不跟随的「未指定权限」故障态。</p>
     */
    private void applyPermissionBinding(Agent agent, AgentCommand command) {
        if (Boolean.TRUE.equals(command.getFollowDefaultPermission())) {
            agent.changePermissionBinding(null, true);
            return;
        }
        if (command.getPermissionMode() != null) {
            agent.changePermissionBinding(parsePermissionMode(command.getPermissionMode()), false);
        }
    }

    /** 权限档位的严格解析：非法取值与空串当场拒。 */
    private static AgentPermissionMode parsePermissionMode(String raw) {
        try {
            AgentPermissionMode parsed = AgentPermissionMode.parseStrict(raw);
            if (parsed == null) throw new ClientException(Agent.PERMISSION_MODE_REQUIRED_MESSAGE);
            return parsed;
        } catch (IllegalArgumentException invalid) {
            throw new ClientException(invalid.getMessage());
        }
    }

    /**
     * 基座模型来源三态写入：显式跟随默认模型 / 绑定具体模型 / 不传（不修改）。
     *
     * <p>「取消跟随但不给模型」已由 {@code AgentValidator} 挡在入口：跟随位一旦清掉，
     * 必须有具体模型补位，否则会写出既无模型又不跟随的「未配置」故障态。</p>
     */
    private void applyModelBinding(Agent agent, AgentCommand command) {
        if (Boolean.TRUE.equals(command.getFollowDefaultModel())) {
            agent.changeModelBinding(null, true);
            return;
        }
        if (command.getModelId() != null) {
            agent.changeModelBinding(command.getModelId(), false);
        }
    }

    /**
     * 思考强度的三态写入：{@code null} 不修改，空串清除（回到沿用全局设置），
     * 其余交给领域方法按框架判据校验 —— 命中预设即预设强度，否则是自定义强度。
     */
    private void applyReasoningEffort(Agent agent, String raw) {
        if (raw == null) return;
        if (raw.isBlank()) {
            agent.changeReasoningEffort(null);
            return;
        }
        agent.changeReasoningEffort(raw);
    }

    /**
     * 删除前的统一判据：内置、通用子代理、仍被会话引用为执行体、仍是某个团队成员的智能体都不可删。
     *
     * <p>单条与批量共用这一份判定，不给任何入口开豁免 —— 否则界面藏了按钮、绕过界面打接口
     * 却能删掉，判据等于没立。拒绝文案逐条点名是谁挡住的（只带名字：内置主键等内部标识不上屏），
     * 批量里用户才知道该先处理哪一个。</p>
     *
     * @param agents 待删除的智能体
     * @return {@code null} 表示全部可删，否则为可直接上屏的拒绝原因
     */
    private String findDeleteBlocker(List<Agent> agents) {
        List<String> blockers = new ArrayList<>();
        List<Agent> candidates = new ArrayList<>();
        for (Agent agent : agents) {
            // 默认智能体不能被删除、也不能被禁用或设为通用子代理：它是未指定智能体时唯一的执行体。
            if (agent.isBuiltinDefault()) {
                blockers.add("「" + agent.getName()
                        + "」是默认智能体：会话未指定智能体时由它执行，不支持删除、禁用或设为通用子代理");
                continue;
            }
            // 内置 Agent 只允许禁用与改配：删了下次启动还会被种回来，
            // 用户以为删了却看到它又出现，比直接拒掉更让人困惑。
            if (agent.isSystem()) {
                blockers.add("「" + agent.getName()
                        + "」是内置智能体，不支持删除，可在「智能体」设置里禁用它或修改它的模型、提示词与工具");
                continue;
            }
            if (agent.isExternal()) {
                blockers.add("「" + agent.getName()
                        + "」是外部智能体，请在「外部连接」设置中管理或删除");
                continue;
            }
            if (agent.isDelegatable()) {
                blockers.add("「" + agent.getName() + "」是通用子代理，请先取消它的「通用子代理」标记再删除");
                continue;
            }
            candidates.add(agent);
        }
        if (!candidates.isEmpty()) {
            // 引用计数一次查全批：勾选 N 个就查 N 次，批量删除会退化成 N 次往返。
            List<Long> candidateIds = candidates.stream().map(Agent::getId).toList();
            Map<Long, Long> boundSessions = sessionRepository.countByExecutorAgents(candidateIds);
            Map<Long, List<String>> boundTeams = teamMembershipQuery.teamNamesByAgentIds(candidateIds);
            for (Agent agent : candidates) {
                long bound = boundSessions.getOrDefault(agent.getId(), 0L);
                if (bound > 0) {
                    blockers.add("「" + agent.getName() + "」被 " + bound
                            + " 个会话用作执行体，请先在这些会话里换掉执行设置再删除");
                }
                List<String> teams = boundTeams.get(agent.getId());
                if (teams != null && !teams.isEmpty()) {
                    blockers.add(TeamMembershipQuery.blockerMessage(agent.getName(), teams));
                }
            }
        }
        if (blockers.isEmpty()) return null;
        return blockers.size() == 1 ? blockers.get(0) : "以下智能体不可删除：" + String.join("；", blockers);
    }

    /** 入口校验：不满足即抛业务异常，统一走全局异常处理器返回。 */
    private void throwIf(boolean condition, String error) {
        if (condition) throw new ClientException(error);
    }

    private AgentVO toVO(Agent model) {
        AgentVO vo = new AgentVO();
        BeanUtils.copyProperties(model, vo);
        // 枚举字段前端只认字符串名：类型不同，BeanUtils 拷不过来，这里显式落值。
        vo.setKind(model.effectiveKind().name());
        vo.setPermissionMode(model.getPermissionMode() == null ? null : model.getPermissionMode().name());
        return vo;
    }

    private Agent toModel(AgentCommand command) {
        boolean followDefaultModel = Boolean.TRUE.equals(command.getFollowDefaultModel());
        boolean followDefaultPermission = Boolean.TRUE.equals(command.getFollowDefaultPermission());
        Agent model = Agent.builder()
                .id(command.getId())
                .kind(AgentKind.CUSTOM)
                .name(command.getName())
                .modelId(followDefaultModel ? null : command.getModelId())
                .followDefaultModel(followDefaultModel)
                .toolList(command.getToolList())
                .requireSkills(normalizeRequireSkills(command.getRequireSkills()))
                .prompt(command.getPrompt())
                .description(command.getDescription())
                .avatar(command.getAvatar())
                .delegatable(Boolean.TRUE.equals(command.getDelegatable()))
                .followDefaultPermission(followDefaultPermission)
                .permissionMode(followDefaultPermission ? null : parsePermissionMode(command.getPermissionMode()))
                .maxSteps(command.getMaxSteps())
                .build();
        applyReasoningEffort(model, command.getReasoningEffort());
        return model;
    }

    /** 创建路径与更新路径 {@link Agent#changeRequireSkills} 同口径：逐项 {@code trim}。 */
    private static List<String> normalizeRequireSkills(List<String> requireSkills) {
        if (requireSkills == null || requireSkills.isEmpty()) {
            return List.of();
        }
        return requireSkills.stream().map(String::trim).toList();
    }
}
