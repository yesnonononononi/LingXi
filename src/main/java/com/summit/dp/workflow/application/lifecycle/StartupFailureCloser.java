package com.summit.dp.workflow.application.lifecycle;

import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.dp.workflow.infrastructure.harness.ExecutionStateCodec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 「没能起步的执行怎么收口」的唯一实现，按角色分三种口径。
 *
 * <p><b>为什么必须先判状态</b>：框架入口内与 loop 内的失败它已自行 fail 过，
 * {@code Execution.failChecked} 对已终态会抛「非法状态转换」。</p>
 *
 * <p><b>为什么必须以持久化状态为准</b>：框架在写终态/挂起检查点之前会先改写内存中的
 * {@code execution.executionState}；一旦落盘事务回滚，内存态停在 {@code SUSPENDED}/{@code COMPLETED}
 * 而库内仍是 {@code RUNNING}。只看内存态就会误以为已挂起或已结束而静默跳过收口，留下僵尸执行。</p>
 *
 * <p><b>为什么按角色分</b>：挂起态对根会话与子代理是「还能恢复」，对恢复本身却是
 * 「已批准但没起步」—— 后者必须收口，照抄前者的跳过分支就永远收不了口。</p>
 */
@Slf4j
@Component
public class StartupFailureCloser {

    private final ExecutionControl executionControl;
    private final ObjectProvider<ExecutionRepository> executionRepository;

    /** 兼容无仓储注入的测试构造入口：仅基于传入执行对象的当前状态判责。 */
    public StartupFailureCloser(ExecutionControl executionControl) {
        this(executionControl, null);
    }

    /** 生产构造器：优先回读已提交检查点，避免内存态提前变更后事务回滚导致漏收口。 */
    @Autowired
    public StartupFailureCloser(ExecutionControl executionControl,
                                ObjectProvider<ExecutionRepository> executionRepository) {
        this.executionControl = executionControl;
        this.executionRepository = executionRepository;
    }

    /** 收口并原样返回是否真的写过终态；收口自身失败只告警，绝不掩盖原始异常。 */
    public boolean closeQuietly(Execution execution, Exception cause, ExecutionLaunchRole role) {
        if (execution == null) {
            return false;
        }
        try {
            Execution persisted = loadPersisted(execution);
            Execution target = persisted != null ? persisted : execution;
            if (!closeable(target.getExecutionState(), role, persisted != null)) {
                return false;
            }
            executionControl.fail(target, cause).run();
            if (target != execution && execution.getExecutionState() != ExecutionState.FAILED) {
                if (ExecutionStateCodec.isTerminalState(execution.getExecutionState())) {
                    execution.fail(target.getErrorMessage());
                } else {
                    execution.restoreTerminalState(ExecutionState.FAILED, target.getCompletedAt(),
                            target.getErrorMessage());
                }
            }
            return true;
        } catch (RuntimeException failFailure) {
            log.warn("收口启动失败的执行时出错: executionId={}, cause={}, 收口失败原因={}",
                    execution.getId(), cause.toString(), failFailure.toString());
            return false;
        }
    }

    private Execution loadPersisted(Execution execution) {
        if (executionRepository == null || execution.getId() == null || execution.getId().isBlank()) {
            return null;
        }
        ExecutionRepository repository = executionRepository.getIfAvailable();
        return repository == null ? null : repository.findById(execution.getId()).orElse(null);
    }

    /**
     * 各角色真正能收口的状态。
     *
     * <p>{@link ExecutionLaunchRole#SUB_AGENT} 在仅有内存对象时只收 {@code CREATED}；
     * 若回读到持久化态仍停在未挂起态，说明框架未能完成提交，必须收口。</p>
     *
     * <p>{@link ExecutionLaunchRole#ROOT} 收 {@code CREATED}/{@code RUNNING}：挂起可恢复，
     * 终态已被框架收过，两者都不能碰。</p>
     *
     * <p>{@link ExecutionLaunchRole#RESUME} 连挂起也收：已批准但恢复没起步必须有个终态。</p>
     */
    private boolean closeable(ExecutionState state, ExecutionLaunchRole role, boolean persistedBacked) {
        if (ExecutionStateCodec.isTerminalState(state)) {
            return false;
        }
        return switch (role) {
            case ROOT -> state != ExecutionState.SUSPENDED;
            case SUB_AGENT -> persistedBacked ? state != ExecutionState.SUSPENDED : state == ExecutionState.CREATED;
            case RESUME -> true;
        };
    }
}
