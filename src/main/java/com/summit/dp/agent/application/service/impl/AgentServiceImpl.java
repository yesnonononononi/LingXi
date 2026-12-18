package com.summit.dp.agent.application.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.agent.application.command.AgentBatchModelCommand;
import com.summit.dp.agent.application.command.AgentCommand;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.agent.domain.model.Agent;
import com.summit.dp.agent.domain.repository.AgentRepository;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.model.ReasoningEffort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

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
    public Result<Void> add(AgentCommand command) {
        String error = validator.validateForCreate(command);
        if (error != null) throw new ClientException(error);
        Agent model = toModel(command);
        model.changeStatus(Agent.STATUS_ENABLED);
        repository.save(model);
        return Result.success();
    }

        @Override
    public Result<Void> update(AgentCommand command) {
        String error = validator.validateForUpdate(command);
        if (error != null) throw new ClientException(error);
        Agent agent = repository.findById(command.getId())
                .orElseThrow(() -> new ClientException("Agent不存在: " + command.getId()));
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
        List<Agent> agents = new ArrayList<>(repository.findList(ids));
        throwIf(agents.size() != ids.size(), "部分智能体不存在，请刷新列表后重试");

        for (Agent agent : agents) {
            agent.changeModelBinding(command.getModelId(), false);
        }
        repository.update(agents);
        log.info("批量设置智能体模型: count={}, modelId={}", agents.size(), command.getModelId());
        // 必须走两参重载：`success(Integer)` 是「只设业务码」的版本，
        // 写成 `success(agents.size())` 会让条数落进 code、data 恒为 null。
        return Result.success(SUCCESS_CODE, agents.size());
    }

    @Override
    public Result<Void> delById(Long id) {
        throwIf(id == null, "Agent标识不能为空");
        repository.findById(id).ifPresent(agent -> {
            // 内置 Agent 只允许禁用与改配，不允许删除：删了下次启动还会被种回来，
            // 用户以为删了却看到它又出现，比直接拒掉更让人困惑。
            throwIf(agent.getBuiltinKey() != null,
                    "内置智能体不支持删除，可在「智能体」设置里禁用它或修改它的模型、提示词与工具");
            long boundSessions = sessionRepository.countByExecutorAgent(id);
            throwIf(boundSessions > 0,
                    "有 " + boundSessions + " 个会话以该智能体作为执行体，请先在这些会话里换掉执行设置再删除");
            repository.delete(agent);
        });
        return Result.success();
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

    /** 只应用本次传入（非 null）的字段；未传入表示不修改。内置主键不经接口改写。 */
    private Agent applyChanges(AgentCommand command, Agent agent) {
        if (command.getDescription() != null) agent.changeDescription(command.getDescription());
        if (command.getName() != null) agent.changeName(command.getName());
        applyModelBinding(agent, command);
        if (command.getToolList() != null) agent.changeTools(command.getToolList());
        if (command.getPrompt() != null) agent.changePrompt(command.getPrompt());
        if (command.getAvatar() != null) agent.changeAvatar(command.getAvatar());
        if (command.getDelegatable() != null) agent.changeDelegatable(command.getDelegatable());
        applyReasoningEffort(agent, command.getReasoningEffort());
        return agent;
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
     * 其余必须是白名单档位 —— 非法值当场拒，否则界面显示「已设置」而实际下发的是另一个值。
     */
    private void applyReasoningEffort(Agent agent, String raw) {
        if (raw == null) return;
        if (raw.isBlank()) {
            agent.changeReasoningEffort(null);
            return;
        }
        ReasoningEffort parsed = ReasoningEffort.fromValue(raw);
        throwIf(parsed == null, "思考强度取值不合法: 只支持 none/low/medium/high/xhigh/max，收到 " + raw);
        agent.changeReasoningEffort(parsed);
    }

    /** 入口校验：不满足即抛业务异常，统一走全局异常处理器返回。 */
    private void throwIf(boolean condition, String error) {
        if (condition) throw new ClientException(error);
    }

    private AgentVO toVO(Agent model) {
        AgentVO vo = new AgentVO();
        BeanUtils.copyProperties(model, vo);
        // 领域侧是枚举、前端只认线上小写字面量：类型不同，BeanUtils 拷不过来，这里显式落值。
        vo.setReasoningEffort(model.getReasoningEffort() == null ? null : model.getReasoningEffort().getValue());
        return vo;
    }

    private Agent toModel(AgentCommand command) {
        boolean followDefaultModel = Boolean.TRUE.equals(command.getFollowDefaultModel());
        Agent model = Agent.builder()
                .id(command.getId())
                .name(command.getName())
                .modelId(followDefaultModel ? null : command.getModelId())
                .followDefaultModel(followDefaultModel)
                .toolList(command.getToolList())
                .prompt(command.getPrompt())
                .description(command.getDescription())
                .avatar(command.getAvatar())
                .delegatable(Boolean.TRUE.equals(command.getDelegatable()))
                .build();
        applyReasoningEffort(model, command.getReasoningEffort());
        return model;
    }
}
