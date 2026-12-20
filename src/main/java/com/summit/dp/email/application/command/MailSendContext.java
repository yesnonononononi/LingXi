package com.summit.dp.email.application.command;

/**
 * 发信的执行上下文：由调用方从<b>受控来源</b>解析后传入，模型无法指定。
 *
 * <p>发送者、协作根会话与团队快照一律由服务端从当前工具执行 / 循环上下文的受控属性解析，
 * 避免调用方（尤其是模型）伪造路由字段。</p>
 *
 * <p><b>发件方为什么有两个身份</b>：{@code senderSessionId} 是路由身份（回信落在谁的邮箱、来自哪个会话，
 * 按会话比对才不会在同根同 Agent 多路并行时串台）；{@code senderAgentId} 是展示角色（「@123 发来协作消息」）。</p>
 *
 * @param workflowExecutionId    本次协作的根会话 ID（根执行取自身会话，子执行取 {@code ROOT_SESSION_ID}）；列名保持历史命名，语义已是根会话
 * @param senderAgentId          发件角色（Agent id；裸根无 Agent 时为 {@code BARE_ROOT_MAILBOX_RECIPIENT_ID}）
 * @param senderSessionId        发件会话 ID（子执行取其子会话，主理人 / 裸根取根会话）
 * @param teamId                 本次协作轮次的团队 ID 快照；非团队会话为 null
 * @param awaitReplyExecutionId  登记「这封邮件在等主理人回信」的执行 id；null 表示普通投递（不登记等待）
 */
public record MailSendContext(Long workflowExecutionId, Long senderAgentId, Long senderSessionId,
                             Long teamId, Long awaitReplyExecutionId) {

    /**
     * 四参构造器：不登记等待回信。
     *
     * <p>等待位与邮件行同一次 INSERT 写入，因此「不等待」就是这一列为 null。</p>
     */
    public MailSendContext(Long workflowExecutionId, Long senderAgentId, Long senderSessionId, Long teamId) {
        this(workflowExecutionId, senderAgentId, senderSessionId, teamId, null);
    }
}
