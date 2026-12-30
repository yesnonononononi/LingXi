package com.summit.lx.workflow.infrastructure.tools.sub_agent.communication;

import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.email.application.command.MailRecipient;
import com.summit.lx.email.application.command.MailSendContext;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.input.CommanderMailWakeService;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.tools.arguments.SendMailArgument;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 发信工具：把一封邮件投递到「本次协作轮次里、收件会话的邮箱」。
 *
 * <p>模型提供 {@code mailContent}、复制定位 {@code subSessionId}（写给某一路子会话或主理人所在根会话）
 * 与可选的 {@code wait}。发送者角色与会话、协作根会话 ID（邮箱业务键）与协作根执行 ID（唤醒目标）由服务端从当前 {@link ToolExecution}
 * 的受控属性解析：根会话 / 根执行在根执行上回落各自的自身值，在子执行上分别取 {@code ROOT_SESSION_ID} / {@code ROOT_EXECUTION_ID}。
 * 因此模型无法伪造路由字段，也不会出现「发送者 ID 形态不一致」（历史上曾直接强转 Long，
 * 而主/子执行写入的是字符串）。</p>
 *
 * <p><b>收件人就是会话</b>：同根同 Agent 可以有多路并行子会话（{@code session.seq}），邮箱归属收件会话。
 * 因此定位不用 agentId（它定不了唯一一路），只认 {@code subSessionId}：主理人发给队员用委派回执里的
 * subSessionId，队员给主理人发信用提示词里的主理人 subSessionId。</p>
 *
 * <p>{@code wait} 只是语义位，不携带任何路由身份：登记等待的执行 id 取自本次工具执行的 id，
 * 而「这封邮件是否真的在等回信」要同时满足「子执行 → 绑定主理人」，都由受控上下文判定。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Tool(
    id = ToolCatalog.SEND_MAIL_TO_AGENT,
    name = ToolCatalog.SEND_MAIL_TO_AGENT,
    executor = SendMailToAgentTool.class,
    description = """
        Send an asynchronous mail to one sub-session: a teammate's sub-session or the commander's session.
        Use it to coordinate shared files or workspaces directly with teammates: agree on edit scope, order, and hand-offs without notifying the commander.
        The commander can mail running teammates supplementary requirements, constraints, or findings.
        Escalate only unresolved conflicts, task-scope changes, or blockers that require the commander's decision.
        Do not use this tool to send final delivery results or completion notices: the system automatically forwards your final response to the commander when you finish, and the commander assesses workspace artifacts and validation records even without email.
        Delivery is asynchronous: the recipient reads this mail at the start of ITS next model round,
        not immediately. There is no reply channel on this call, so sending does not return an answer.
        After a successful send, continue with your own work, or if you have nothing left to do,
        end your turn; never resend the same content because no reply arrived yet.
        Mail does not start or resume a teammate that has not registered a reply wait. If a shared edit requires agreement, work on independent items until agreement arrives; do not assume silence grants permission to overwrite changes.
        Only mail addressed to the commander may wake the root execution; teammate mail does not notify or wake the commander.
        Wait for a reply (wait=true): only a teammate's mail addressed to the commander registers a reply wait; passing wait from the commander, or between two teammates, is ignored and the mail is delivered as usual. With a registered wait your execution is suspended for input at the end of this model round instead of completing, and the commander's reply resumes it, with the reply read at the start of your next model round. Do not keep working in this same round on anything that depends on that decision: end your turn instead. The wait is still not a reply channel on this call and never allows resending the same content.
        Intended for code-collaboration hand-offs, not for real-time back-and-forth chat.
        The target sub-session must belong to this collaboration session: a commander addresses a teammate's sub-session by the subSessionId from its call_sub_agent receipt, and a teammate addresses the commander by the commander subSessionId given in its role prompt. Several sub-sessions of the same agent are addressed independently, each by its own subSessionId.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "subSessionId", value = @Value(
                type = ValueType.STRING,
                description = "Sub-session id of the recipient: a teammate's subSessionId from a call_sub_agent receipt (or from a mail it sent you), or the commander subSessionId from your role prompt.")),
            @ToolProperty(key = "mailContent", value = @Value(
                type = ValueType.STRING,
                description = "The mail body. Write it as a complete, self-contained message; the recipient cannot ask clarifying questions synchronously.")),
            @ToolProperty(key = "wait", value = @Value(
                type = ValueType.BOOLEAN,
                description = "Set true to wait for the commander's reply: only a teammate's mail addressed to the commander registers the wait. Defaults to false."))
        },
        required = {"subSessionId", "mailContent"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 20_000,
    timeout = 60_000L)
public class SendMailToAgentTool implements ToolExecutor {

    private final EmailService emailService;
    /** 只唤醒邮件的实际收件主理人，队员互发与主理人补充信息不触发根执行。 */
    private final CommanderMailWakeService commanderMailWakeService;
    /** 收件人定位靠会话反查与歧义判定（同根同 Agent 可有多路子会话）。 */
    private final SessionRepository sessionRepository;
    /**
     * 唤醒误用判定：主理人拿邮件叫一个没有在跑的队员时，在回执里当场点出来。
     *
     * <p>提示词已经禁止这种用法，但那是软约束。回执里那句「对方会在它自己的下一轮读到」在这种
     * 情况下是假话 —— 模型看不到投递结果，只会以为自己已经安排下去了。</p>
     */
    private final MailWakeMisuseDetector wakeMisuseDetector;

    /**
     * 传了 {@code wait} 却没登记等待时的回执补充：说明为什么没等，而不是把它当成投递失败。
     *
     * <p>主理人发信、队员互传都不构成「等主理人回信」；不适用时退化为普通投递。
     * 报 err 会让模型怀疑投递失败而重发同一封。</p>
     */
    private static final String WAIT_IGNORED_NOTE = " wait was ignored: only a teammate's mail addressed to the commander registers a reply wait.";
    private static final String WAIT_REGISTER_FAILED_NOTE = " wait was not registered: failed to resolve the reply wait; the mail was delivered as usual.";

    private enum WaitRegistrationStatus {
        NOT_REQUESTED,
        REGISTERED,
        IGNORED_INELIGIBLE,
        FAILED
    }

    private record WaitRegistration(WaitRegistrationStatus status, Long executionId) {
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            // 模型只提供收件定位、正文与可选的等待开关。
            SendMailArgument argument = ToolArgumentReader.read(toolExecution.getArgs(), SendMailArgument.class);

            String mailContent = argument.getMailContent();
            Long subSessionId = argument.getSubSessionId();
            if (mailContent == null || mailContent.isBlank()) return ToolExecuteResult.err("Email content cannot be empty");
            if (subSessionId == null) return ToolExecuteResult.err("subSessionId is required to send mail: commanders use the sub-session id from the delegation receipt, teammates use the commander's subSessionId");

            // 路由身份由受控执行属性确定。
            Map<String, Object> attributes = toolExecution.getAttributes();
            Long senderAgentId = requireSenderRoleId(toolExecution);
            Long senderSessionId = ExecutionAttributes.mailboxOwnerSessionId(attributes);
            if (senderSessionId == null) return ToolExecuteResult.err("Cannot resolve the current execution's session; unable to send mail");
            // 邮箱业务键 = 协作根会话 id；唤醒目标是协作根执行 id —— 两者身份不同，不可混用。
            Long mailboxSessionId = requireMailboxSessionId(toolExecution);
            Long rootExecutionId = requireRootExecutionId(toolExecution);
            Long teamId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.TEAM_ID);

            // 收件人按收件<b>会话</b>落地：agentId 定不了唯一一路，只认 subSessionId。
            MailRecipient recipient = recipientOfSubSession(subSessionId, mailboxSessionId, rootExecutionId);

            // 等待位只在这里登记：登记失败退化为普通投递，不能把已经投出的邮件反报成发信失败。
            boolean waitRequested = Boolean.TRUE.equals(argument.getWait());
            WaitRegistration wait = waitRequested
                    ? resolveWaitRegistration(toolExecution, recipient.sessionId(), mailboxSessionId)
                    : new WaitRegistration(WaitRegistrationStatus.NOT_REQUESTED, null);
            Long awaitReplyExecutionId = wait.executionId();

            // 邮件落库后再尝试唤醒，避免恢复时读不到正文；等待位与邮件行同一次 INSERT 写入。
            emailService.sendMail(recipient, mailContent,
                    new MailSendContext(mailboxSessionId, senderAgentId, senderSessionId, teamId, awaitReplyExecutionId));

            // 仅收件是主理人（收件会话 = 根会话）时登记根执行唤醒，队员协调不能产生保留唤醒。
            // 唤醒失败只告警：邮件已经投出去了，不能把「唤醒没成功」报成「发信失败」——
            // 下面的回执文案明确要求模型不要重发，工具回 err 会让它怀疑投递失败而重发同一封。
            try {
                commanderMailWakeService.wakeIfRecipient(rootExecutionId, recipient.sessionId());
            } catch (RuntimeException e) {
                log.warn("邮件投递后唤醒协作根执行失败: rootExecutionId={}, cause={}",
                        rootExecutionId, e.toString());
            }
            // 收件是子会话时唤醒它挂起的执行；已登记等待时收件人必然是主理人，跳过一次必然查空的唤醒。
            if (awaitReplyExecutionId == null && !mailboxSessionId.equals(recipient.sessionId())) {
                commanderMailWakeService.wakeWaiter(recipient.sessionId());
            }

            // 回执必须与工具 description 同口径：讲明「已投递 + 对方下一轮才读到 + 无回复通道 + 别重发」。
            // 模型看不到投递结果，含糊的回执会让它怀疑没发出去而重发同一封
            String receipt = wait.status() == WaitRegistrationStatus.REGISTERED
                    ? waitingReceipt(recipient)
                    : deliveredReceipt(recipient, wait.status());
            // 主理人用邮件叫一个没有在跑的队员时，上面「对方下一轮读到」是假话 —— 追加提醒纠正，
            // 否则模型会以为任务已经安排下去（提示词里的禁令是软约束，这里给运行期反馈）。
            String reminder = wakeMisuseDetector.detect(attributes, recipient.sessionId(), mailboxSessionId).orElse(null);
            return ToolExecuteResult.success(reminder == null ? receipt : receipt + "\n" + reminder);

        } catch (Exception e) {
            return ToolExecuteResult.err(e.getMessage());
        }
    }

    /** 按 subSessionId 定位：必须是本次协作里的会话（根会话即主理人，其余为子会话）；外部 ACP 子会话没有本地邮箱。 */
    private MailRecipient recipientOfSubSession(Long subSessionId, Long rootSessionId, Long rootExecutionId) {
        Session session = sessionRepository.findById(subSessionId)
                .orElseThrow(() -> new RuntimeException("subSessionId " + subSessionId + " does not exist"));
        boolean isRootSession = session.getId().equals(rootSessionId);
        if (!rootSessionId.equals(session.ownerRootSessionId())) {
            throw new RuntimeException("subSessionId " + subSessionId + " does not belong to the current collaboration session; unable to send mail");
        }
        if (isRootSession) {
            return new MailRecipient(rootSessionId, requireCommanderRoleId(rootExecutionId));
        }
        if (session.getAgentId() == null) {
            throw new RuntimeException("Sub-session " + subSessionId + " is an external ACP agent without a local mailbox; unable to send mail");
        }
        return new MailRecipient(session.getId(), session.getAgentId());
    }

    private @NonNull Long requireCommanderRoleId(@NonNull Long rootExecutionId) {
        Long commanderRoleId = commanderMailWakeService.commanderRoleId(rootExecutionId);
        if (commanderRoleId == null) {
            throw new RuntimeException("Root collaboration execution is not bound to a commander; cannot determine recipient");
        }
        return commanderRoleId;
    }

    /**
     * 解析「等待主理人回信」的登记：只有「子执行 → 主理人」的邮件能把本次执行登记成等待者。
     *
     * <p>三个前置缺一不可：① 发信执行是子执行（带 {@code ROOT_EXECUTION_ID}）；
     * ② 收件会话就是主理人所在根会话；③ 当前执行 id 可解析成数值（等待位落在数值列上）。
     * 角色不适用返回 {@link WaitRegistrationStatus#IGNORED_INELIGIBLE}，解析异常或非数字执行 id
     * 返回 {@link WaitRegistrationStatus#FAILED}；两者均<b>不报错</b> ——
     * 报错会让模型怀疑投递失败而重发同一封。</p>
     *
     * @param toolExecution      当前工具执行（提供受控属性与本次执行 id）
     * @param recipientSessionId 收件会话 id
     * @param rootSessionId      协作根会话 id（主理人所在会话）
     * @return 等待登记结果与要写入请求邮件行的执行 id
     */
    private WaitRegistration resolveWaitRegistration(@NonNull ToolExecution toolExecution, @NonNull Long recipientSessionId,
                                                     @NonNull Long rootSessionId) {
        if (ExecutionAttributes.readLong(toolExecution.getAttributes(), ExecutionAttributes.ROOT_EXECUTION_ID) == null) {
            return new WaitRegistration(WaitRegistrationStatus.IGNORED_INELIGIBLE, null);
        }
        if (!rootSessionId.equals(recipientSessionId)) {
            return new WaitRegistration(WaitRegistrationStatus.IGNORED_INELIGIBLE, null);
        }
        Long executionId = ExecutionIdentity.numericOrNull(toolExecution.getExecutionId());
        if (executionId == null) {
            return new WaitRegistration(WaitRegistrationStatus.FAILED, null);
        }
        return new WaitRegistration(WaitRegistrationStatus.REGISTERED, executionId);
    }

    /** 普通投递回执：已投递 + 对方下一轮才读到 + 无回复通道 + 别重发。 */
    private String deliveredReceipt(MailRecipient recipient, WaitRegistrationStatus waitStatus) {
        String receipt = String.format(
                "Mail delivered to agent %d (sub-session %d). It will be read at the start of that sub-session's next model round, if it runs again. Mail does not start or resume a teammate. "
                        + "This call returns no reply, so continue your own work or end your turn; do not resend the same content.",
                recipient.agentId(), recipient.sessionId());
        return switch (waitStatus) {
            case IGNORED_INELIGIBLE -> receipt + WAIT_IGNORED_NOTE;
            case FAILED -> receipt + WAIT_REGISTER_FAILED_NOTE;
            case NOT_REQUESTED, REGISTERED -> receipt;
        };
    }

    /**
     * 登记了等待回信的回执：本轮结束即挂起、回信到达后恢复。
     *
     * <p>末句是运行时约束：{@code wait} 不会立刻中断当前模型轮，要等本轮 {@code onBeforeComplete}
     * 才挂起，而本工具是 CONCURRENT 的、同一轮里还能继续调工具。不把这句写死，模型会基于猜测
     * 在同一轮继续推进依赖该决策的改动。</p>
     */
    private String waitingReceipt(MailRecipient recipient) {
        return String.format(
                "Mail delivered to agent %d (sub-session %d) and registered as awaiting that sub-session's reply. "
                        + "Your execution is suspended for input at the end of this model round instead of completing; "
                        + "a mail from that sub-session resumes it, and the reply is read at the start of your next model round. "
                        + "This call returns no reply, so do not resend the same content. "
                        + "Do not continue working in this same round on anything that depends on that decision; end your turn.",
                recipient.agentId(), recipient.sessionId());
    }

    private @NonNull Long requireSenderRoleId(@NonNull ToolExecution toolExecution) {
        Long senderRoleId = ExecutionAttributes.mailboxRoleId(toolExecution.getAttributes());
        if (senderRoleId == null) {
            throw new RuntimeException("Current execution has no sender role bound; unable to send mail");
        }
        return senderRoleId;
    }

    /** 邮箱业务键：协作根会话 id（子执行取 ROOT_SESSION_ID，根执行回落自身 SESSION_ID）。 */
    private @NonNull Long requireMailboxSessionId(@NonNull ToolExecution toolExecution){
        Long mailboxSessionId = ExecutionAttributes.mailboxSessionId(toolExecution.getAttributes());
        if (mailboxSessionId == null) {
            throw new RuntimeException("Cannot resolve collaboration root session ID; unable to send mail");
        }
        return mailboxSessionId;
    }

    /** 唤醒目标：协作根执行 id（子执行取 ROOT_EXECUTION_ID，根执行回落自身 executionId）。 */
    private @NonNull Long requireRootExecutionId(@NonNull ToolExecution toolExecution){
        Long rootExecutionId = ExecutionAttributes.workflowExecutionId(toolExecution.getAttributes(), toolExecution.getExecutionId());
        if (rootExecutionId == null) {
            throw new RuntimeException("Cannot resolve collaboration root execution ID; unable to send mail");
        }
        return rootExecutionId;
    }
}
