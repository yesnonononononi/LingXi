package com.summit.dp.shared.event;

/**
 * 全局上下文窗口档位变更事件：用户在设置中修改上下文窗口并落库后发布，
 * 供运行中的执行把内存窗口同步到新预算，并在下一次边界检查点按新预算判定压缩时机。
 *
 * <p>位于 {@code shared.event} 避免 {@code user_configs} 模块反向依赖 {@code workflow}。</p>
 *
 * @param inputTokens 生效后的单次模型请求输入 token 预算
 */
public record ContextWindowChangedEvent(int inputTokens) {
}
