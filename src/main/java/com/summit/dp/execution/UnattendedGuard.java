package com.summit.dp.execution;

import com.summit.core.tool.ToolExecuteResult;

import java.util.Map;

/**
 * 无人值守执行的统一闸门：凡是「需要有人在场才能继续」的动作，都在这里一次性拒绝。
 *
 * <p>为什么要有这个类：无人值守（定时任务等）下发起人工审批或交互提问，没有人在场应答，
 * 执行会挂到超时为止白跑一轮。此前每个工具/策略各写一段判断与文案，既容易漏、又让通用策略层
 * 被迫认识「定时任务」这个具体业务。拒绝文案统一只说「无人值守」，与具体触发来源解耦。</p>
 *
 * <p>判定依据是运行时属性 {@link ExecutionAttributes#UNATTENDED}，由
 * {@code RequestPreparer} 在无人值守入口写入 {@code runtimeParameters.attributes}。</p>
 */
public final class UnattendedGuard {

    private UnattendedGuard() {
    }

    /**
     * @param attributes 本次执行的运行时属性
     * @param action     被拒绝的动作描述（会拼进错误文案，便于模型与用户看懂停在哪一步）
     * @return 需要拒绝时返回失败结果；允许继续时返回 {@code null}
     */
    public static ToolExecuteResult reject(Map<String, Object> attributes, String action) {
        if (!ExecutionAttributes.isUnattended(attributes)) {
            return null;
        }
        return ToolExecuteResult.err("Unattended execution does not support " + action + "; rejected.");
    }
}
