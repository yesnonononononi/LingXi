package com.summit.lx.toolcall.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.summit.lx.toolcall.application.port.LiveExternalPermissionChecker;
import com.summit.lx.toolcall.application.service.CardAvailabilityPolicy.ExecutionGate;
import com.summit.lx.toolcall.application.service.CardAvailabilityPolicy.KindRule;
import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.toolcall.domain.model.ToolCallStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 持久化状态相同，执行可用性也可能已变化，按钮不能只看 pending。
 *
 * <p>判定原语（形态规则、执行存活闸门）委托给 {@link CardAvailabilityPolicy}，
 * 本类只负责「按什么顺序解释这些原语」以及对外的原因文案。</p>
 */
@Service
@RequiredArgsConstructor
public class ToolCallActionResolver {

    private final CardAvailabilityPolicy policy;

    @Autowired(required = false)
    private LiveExternalPermissionChecker externalPermissionChecker;

    public Availability resolveActions(ToolCall tool, ToolCallKind kind, JsonNode content) {
        if (tool.getExecutionId() == null) {
            return new Availability(List.of(), "互动数据不可用，请刷新状态");
        }
        PreCheck preCheck = preCheck(tool, kind, content);
        if (preCheck.shortCircuit() != null) {
            return preCheck.shortCircuit();
        }
        // 顺序有意保持「活跃 → 查不到 → 非挂起」：活跃时不查库，避免给正在跑的执行补一次无谓查询。
        ExecutionGate gate = policy.resolveExecutionGate(String.valueOf(tool.getExecutionId()));
        return fromGate(preCheck.rule(), gate);
    }

    /**
     * 纯计算入口：执行侧闸门由调用方提供，<b>不查执行表也不查活跃状态</b>。
     *
     * <p>用于「提交事件」与 bootstrap 批量视图组装场景；若卡片属于正在等待决策的外部 ACP 权限请求，
     * 即使主执行处于 ACTIVE，按钮仍应保持可用。</p>
     *
     * @param gate 调用方已解析的执行侧闸门（通常由批量读取的执行摘要得出）
     */
    public Availability resolveActions(ToolCall tool, ToolCallKind kind, JsonNode content, ExecutionGate gate) {
        PreCheck preCheck = preCheck(tool, kind, content);
        if (preCheck.shortCircuit() != null) {
            return preCheck.shortCircuit();
        }
        return fromGate(preCheck.rule(), gate);
    }

    private record PreCheck(KindRule rule, Availability shortCircuit) {
        static PreCheck resolved(Availability availability) {
            return new PreCheck(null, availability);
        }

        static PreCheck proceed(KindRule rule) {
            return new PreCheck(rule, null);
        }
    }

    /** 两个重载共享的前置校验：状态过滤 → 内容完整性 → 外部 ACP 实时挂起放行。 */
    private PreCheck preCheck(ToolCall tool, ToolCallKind kind, JsonNode content) {
        if (!policy.isUnresolved(tool)) return PreCheck.resolved(new Availability(List.of(), null));
        if (tool.getStatus() == ToolCallStatus.PREPARING) return PreCheck.resolved(new Availability(List.of(), "互动正在准备，请稍候"));
        if (tool.getStatus() == ToolCallStatus.IN_PROGRESS) return PreCheck.resolved(new Availability(List.of(), "互动正在处理中"));
        if (kind == null || content == null || kind == ToolCallKind.EXECUTE) {
            return PreCheck.resolved(new Availability(List.of(), "互动数据不可用，请刷新状态"));
        }
        KindRule rule = policy.resolveRule(kind);
        if (!policy.hasRequiredContent(rule, content)) {
            return PreCheck.resolved(new Availability(List.of(), "互动内容缺失，无法提交决策"));
        }
        if (externalPermissionChecker != null && externalPermissionChecker.isPending(tool.getId())) {
            return PreCheck.resolved(new Availability(rule.allowedActions(), null));
        }
        return PreCheck.proceed(rule);
    }

    /** 执行闸门 → 可用性结论；查询侧与纯计算侧共用同一映射。 */
    private static Availability fromGate(KindRule rule, ExecutionGate gate) {
        return switch (gate) {
            case ACTIVE -> new Availability(List.of(), "执行仍在运行或退出，请稍候");
            case UNKNOWN -> new Availability(List.of(), "执行数据不可用，请刷新状态");
            case NOT_SUSPENDED -> new Availability(List.of(), "执行当前不可接受决策");
            case SUSPENDED -> new Availability(rule.allowedActions(), null);
        };
    }

    public record Availability(List<String> allowedActions, String unavailableReason) { }
}
