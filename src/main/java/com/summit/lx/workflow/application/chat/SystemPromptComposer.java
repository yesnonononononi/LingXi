package com.summit.lx.workflow.application.chat;

/**
 * 一条执行链路的系统提示词拼装契约：每条链路一份实现，往提示词里放什么只由那份实现决定。
 *
 * <p>本地链路（{@link LocalRootPromptComposer} / {@link LocalMemberPromptComposer}）把结果放进
 * 框架系统消息（{@code ContextSpec#systemPrompt}）；外部 ACP 链路没有系统消息通道
 * （{@code session/new} 只有 {@code cwd} 与 {@code mcpServers}），结果走
 * {@code SessionBootstrap#initialSystemPrefix}，由 {@code StdioAcpClient} 只在新建远端会话首轮
 * 前置到正文前。</p>
 *
 * <p>不做按 {@code AgentKind} 的动态路由：四个调用点（根请求准备、本地委派、外部协作引导、
 * 外部委派策略）静态就知道自己在哪条链路，直接注入对应实现即可。</p>
 *
 * @param <C> 该链路自己的入参记录（调用方自己 {@code new}，不会传 {@code null}）
 */
public interface SystemPromptComposer<C> {

    /** 返回这条链路喂给模型的提示词正文；空段不产生分隔符。 */
    String compose(C context);
}
