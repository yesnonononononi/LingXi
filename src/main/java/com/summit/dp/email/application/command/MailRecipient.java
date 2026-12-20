package com.summit.dp.email.application.command;

/**
 * 邮箱收件人：<b>收件会话</b>是路由身份，{@code agentId} 只是角色快照。
 *
 * <p>两种身份不可混用：建箱与查箱只认 {@code sessionId}（主理人 / 裸根模型取根会话，子执行取它所在的
 * 子会话）；{@code agentId} 仅落入邮箱的角色列，供展示与回执使用（裸根无 Agent 时为
 * {@code ExecutionAttributes.BARE_ROOT_MAILBOX_RECIPIENT_ID}）。</p>
 *
 * @param sessionId 收件会话 id
 * @param agentId   收件角色（Agent id，裸根为 {@code 0}）
 */
public record MailRecipient(Long sessionId, Long agentId) {
}
