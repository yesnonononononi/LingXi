package com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation;

import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchRole;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchSpec;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.ExecutorService;

/**
 * 协作式子执行（本地子代理与外部 ACP 子代理）共用的启动编排骨架。
 *
 * <p>两种子执行只在载荷与运行体上不同：准入（抢子登记）、构造 {@link ExecutionLaunchSpec}、
 * 未开跑即撤销（撤销登记 + 回收工具内预建的子会话行）、构造请求失败时的兜底撤销口径完全一致。
 * 各写一份必然漂移，统一收在这里。</p>
 */
@Slf4j
@RequiredArgsConstructor
class DelegationLaunchSupport {

    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final SubSessionResolver subSessionResolver;

    /**
     * 构造统一启动入口所需的启动请求。
     *
     * @param executionId  子执行标识
     * @param executor     子执行线程池（由提交器自持，测试可替换）
     * @param unstartedLog 未开跑日志的主体名称（子执行 / 外部子执行）
     */
    ExecutionLaunchSpec launchSpec(String executionId, ExecutorService executor, Long rootSessionId,
                                   Long subSessionId, SubSessionTarget target, Runnable body,
                                   String unstartedLog) {
        return new ExecutionLaunchSpec(
                ExecutionLaunchRole.SUB_AGENT,
                executor,
                null,
                () -> sessionExecutionRegistry.tryStartChild(executionId),
                () -> {
                    abandonUnstarted(rootSessionId, subSessionId, executionId, target);
                    log.info("{}未开跑（根已取消）: rootSessionId={}, subSessionId={}",
                            unstartedLog, rootSessionId, subSessionId);
                },
                body);
    }

    /** 撤销子登记：与根会话释放运行资格是两件事，混用会让还在跑的根被误判为已收尾。 */
    void revokeChild(Long rootSessionId, Long subSessionId, String executionId) {
        sessionExecutionRegistry.revokeChild(rootSessionId, subSessionId, executionId);
    }

    /** 未开跑即撤销：除撤销待启动登记外，还要收回工具内预建的那条子会话行（复用的行不删）。 */
    void abandonUnstarted(Long rootSessionId, Long subSessionId, String executionId, SubSessionTarget target) {
        revokeChild(rootSessionId, subSessionId, executionId);
        if (target != null && !target.reused()) {
            subSessionResolver.discardSubSession(subSessionId);
        }
    }

    /** 交接前（启动请求没构造出来）的兜底撤销：标识解析不出来时只能记日志。 */
    void revokeQuietly(Long rootSessionId, Long subSessionId, String executionId, SubSessionTarget target,
                       RuntimeException cause, String unstartedLog) {
        try {
            abandonUnstarted(rootSessionId, subSessionId, executionId, target);
            log.warn("{}启动请求构造失败，已撤销待启动子登记: rootSessionId={}, subSessionId={}",
                    unstartedLog, rootSessionId, subSessionId, cause);
        } catch (RuntimeException unresolvable) {
            log.error("{}启动请求构造失败且无法撤销子登记: rootSessionId={}, subSessionId={}",
                    unstartedLog, rootSessionId, subSessionId, cause);
        }
    }
}
