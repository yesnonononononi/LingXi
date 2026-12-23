package com.summit.lx.workflow.infrastructure.tools.arguments;

import lombok.Data;

/**
 * {@code send_mail_to_agent} 的工具参数。
 *
 * <p>只承载「发给哪个子会话」「发什么」与可选的「是否等主理人回信」三件事，字段名与 {@code ToolConfig} 注册的
 * JSON Schema 严格一致。收件人是<b>子会话</b>：同根同 Agent 可以有多路并行子会话，按 Agent 定位会撞车。</p>
 *
 * <p>发送者角色与会话、协作根会话与团队快照都不由模型提供，一律由服务端从受控上下文解析——模型无法指定
 * 邮箱 id 或任何路由字段。</p>
 */
@Data
public class SendMailArgument {
    /** 收件子会话 id（委派回执或收到的邮件里给出的 subSessionId）。 */
    private Long subSessionId;
    private String mailContent;
    /** 是否等主理人回信：{@code true} 时本轮结束即挂起，回信到达后恢复；缺省 {@code false}（普通投递）。 */
    private Boolean wait;
}
