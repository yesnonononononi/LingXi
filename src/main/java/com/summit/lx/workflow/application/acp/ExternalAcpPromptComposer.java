package com.summit.lx.workflow.application.acp;

import com.summit.lx.workflow.application.chat.RenderSyntaxPrompt;
import com.summit.lx.workflow.application.chat.SystemPromptComposer;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 外部 ACP 链路（外部智能体作根执行体 / 外部智能体被委派）的提示词拼装：
 * 只放当前渲染语法与该 Agent 的角色话术（人设 + 职责）。
 *
 * <p><b>为什么只有这两段</b>：外部 ACP 智能体自带自己的系统提示词与工作规范，本地的全局规则、
 * 用户偏好、项目记忆、产品文档、后端构建环境都是给本地模型的口径，塞过去只会和对方 harness
 * 的调教打架。唯一必须让外部模型知道的是「我们界面认哪几种 Markdown 写法」，以及它在这条
 * 链路上是谁、要对什么负责（角色话术由调用方按链路拼好）。</p>
 *
 * <p><b>结果去哪</b>：ACP 协议没有系统消息通道（{@code session/new} 只有 {@code cwd} 与
 * {@code mcpServers}），所以走 {@code SessionBootstrap#initialSystemPrefix}，由
 * {@code StdioAcpClient} 只在新建远端会话首轮前置到正文前，复用既有远端会话不重复注入。</p>
 */
@Component
public class ExternalAcpPromptComposer implements SystemPromptComposer<ExternalAcpPromptComposer.Request> {

    /**
     * 一次外部 ACP 执行的提示词输入。
     *
     * @param rolePrompt 角色话术（人设 + 职责），可为空 —— 空则只剩渲染语法段
     */
    public record Request(String rolePrompt) {
    }

    @Override
    public String compose(Request request) {
        String rolePrompt = Objects.toString(request.rolePrompt(), "").trim();
        return rolePrompt.isEmpty() ? RenderSyntaxPrompt.SECTION : RenderSyntaxPrompt.SECTION + "\n\n" + rolePrompt;
    }
}
