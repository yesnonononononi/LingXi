package com.summit.lx.workflow.application.runtime;

/**
 * 策略专属的运行期附件显式契约。
 *
 * <p>由 {@link RootAgentPreparationStrategy#prepareBinding} 解析并挂载到
 * {@link com.summit.lx.workflow.application.chat.RuntimeContext.AgentSelection}，
 * 供同一智能体类别在后续轮次留痕与执行阶段按具体类型安全取回，避免使用无类型 {@code Object}。</p>
 */
public interface AgentRuntimeAttachment {
}
