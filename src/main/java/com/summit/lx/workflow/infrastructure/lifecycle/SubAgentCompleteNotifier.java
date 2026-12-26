package com.summit.lx.workflow.infrastructure.lifecycle;

import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.email.application.command.MailRecipient;
import com.summit.lx.email.application.command.MailSendContext;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.block.ToolRequests;
import com.summit.lx.workflow.application.input.CommanderMailWakeService;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.harness.ExecutionStateCodec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 完成提醒归属原根执行，不能因团队配置变更而换收件人。 */
@Slf4j
@Component
public class SubAgentCompleteNotifier {

    private final ObjectProvider<ExecutionRepository> executionRepository;
    private final EmailService emailService;
    private final SubAgentChangeDigest changeDigest;
    private final CommanderMailWakeService commanderMailWakeService;

    @Autowired
    public SubAgentCompleteNotifier(ObjectProvider<ExecutionRepository> executionRepository,
                                    EmailService emailService,
                                    SubAgentChangeDigest changeDigest,
                                    CommanderMailWakeService commanderMailWakeService) {
        this.executionRepository = executionRepository;
        this.emailService = emailService;
        this.changeDigest = changeDigest;
        this.commanderMailWakeService = commanderMailWakeService;
    }

    /** 轻量单测构造重载（仅本地检查点场景）。 */
    public SubAgentCompleteNotifier(ObjectProvider<ExecutionRepository> executionRepository,
                                    EmailService emailService,
                                    SubAgentChangeDigest changeDigest) {
        this(executionRepository, emailService, changeDigest, null);
    }

    public void notifyCommander(Execution subExecution) {
        throwIf(subExecution == null || subExecution.getAgentRequest() == null, "子执行及其请求不能为空");

        throwIf(!ExecutionStateCodec.isTerminalState(subExecution.getExecutionState()), "只有已结束的子执行可以发送终结提醒");

        Long childExecutionId = ExecutionIdentity.numericOrNull(subExecution.getId());

        throwIf(childExecutionId == null, "子执行标识必须是数字");

        Map<String, Object> attributes = subExecution.getAgentRequest().runtimeParametersOrDefault().getAttributes();

        Long rootExecutionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.ROOT_EXECUTION_ID);

        Long rootSessionId = ExecutionAttributes.mailboxSessionId(attributes);

        Long senderAgentId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.AGENT_ID);

        Long teamId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.TEAM_ID);

        throwIf(rootExecutionId == null || rootSessionId == null, "子执行缺少协作根执行或根会话标识");

        throwIf(senderAgentId == null, "子执行未绑定业务成员");

        Long senderSessionId = ExecutionIdentity.sessionId(subExecution);
        throwIf(senderSessionId == null, "子执行缺少所在会话标识");

        // 失败或取消时可能停在工具轮次，不能把中间回复当作最终交付：带工具请求的响应不是最终答复。
        AiMessageEntity reply = subExecution.getAiMessage();
        String finalText = reply == null || !ToolRequests.of(reply).isEmpty()
                ? null : reply.text();
        String changeSection = resolveChangeSection(String.valueOf(childExecutionId));
        sendCommanderNotification(new CommanderNotice(
                rootExecutionId,
                rootSessionId,
                senderAgentId,
                teamId,
                "成员 @" + senderAgentId,
                senderSessionId,
                childExecutionId,
                subExecution.getExecutionState(),
                subExecution.getErrorMessage(),
                finalText,
                changeSection));
    }

    /**
     * 外部标准 ACP 子代理终结提醒：与本地子代理共用同一套主理人通知模板、去重键与收件人解析，
     * 仅发送者标识沿用主理人 ID（与 {@link #notifyAbandoned} 同口径，不伪造本地 agentId）。
     */
    public void notifyExternalCommander(Long rootExecutionId, Long rootSessionId,
                                        Long childSessionId, Long childExecutionId,
                                        String peerKey, String peerName,
                                        ExecutionState state, String errorMessage, String finalText) {
        throwIf(rootExecutionId == null || rootSessionId == null || childSessionId == null || childExecutionId == null,
                "外部子执行缺少协作归属标识");
        throwIf(!ExecutionStateCodec.isTerminalState(state), "只有已结束的子执行可以发送终结提醒");
        String label = (peerName == null || peerName.isBlank())
                ? "外部代理 " + peerKey
                : "外部代理 " + peerName + " (" + peerKey + ")";
        // 外部代理在隔离工作目录运行，本地 file_record 查不到它的改动，硬附只会是空段或误导，因此改动段传空串。
        sendCommanderNotification(new CommanderNotice(
                rootExecutionId, rootSessionId, null, null, label,
                childSessionId, childExecutionId, state, errorMessage, finalText, ""));
    }

    private String resolveChangeSection(String childExecutionId) {
        try {
            return changeDigest.digest(childExecutionId).orElse("");
        } catch (RuntimeException error) {
            log.warn("读取子代理改动清单异常，跳过改动段继续发送终结提醒: childExecutionId={}", childExecutionId, error);
            return "";
        }
    }

    private void sendCommanderNotification(CommanderNotice notice) {
        Long commanderRoleId;
        Long rootTeamId;
        if (commanderMailWakeService != null) {
            CommanderMailWakeService.RootIdentity identity = commanderMailWakeService
                    .resolveRoot(notice.rootExecutionId())
                    .orElseThrow(ClientException::new);
            commanderRoleId = identity.commanderRoleId();
            rootTeamId = identity.teamId();
        } else {
            Execution root = executionRepository.getObject().findById(String.valueOf(notice.rootExecutionId()))
                    .orElseThrow(ClientException::new);
            Map<String, Object> rootAttrs = root.getAgentRequest().runtimeParametersOrDefault().getAttributes();
            commanderRoleId = ExecutionAttributes.mailboxRoleId(rootAttrs);
            rootTeamId = ExecutionAttributes.readLong(rootAttrs, ExecutionAttributes.TEAM_ID);
        }
        throwIf(commanderRoleId == null, "协作根执行未绑定主理人");
        Long senderId = notice.explicitSenderAgentId() != null ? notice.explicitSenderAgentId() : commanderRoleId;
        Long teamId = notice.explicitTeamId() != null ? notice.explicitTeamId() : rootTeamId;

        String outcome = switch (notice.state()) {
            case COMPLETED -> "已完成";
            case FAILED -> "执行失败";
            case CANCELLED -> "已取消";
            default -> throw new ClientException("子执行尚未结束");
        };
        String content = String.format("【系统自动通知】%s 的子任务%s（子会话：%s，执行：%s）。请核验工作目录中的产物并继续后续安排。",
                notice.actorLabel(), outcome, notice.childSessionId(), notice.childExecutionId());
        if (notice.state() == ExecutionState.FAILED) {
            String detail = notice.errorMessage() == null || notice.errorMessage().isBlank()
                    ? "异常未提供详细信息" : notice.errorMessage();
            content += "\n异常信息：" + detail
                    + "\n请立即评估失败影响，检查现有产物，采取修复、补做或重新委派等措施；其他仍在执行的子任务无需重复委派。";
        }
        if (!notice.changeSection().isBlank()) {
            content += "\n\n" + notice.changeSection();
        }
        content += notice.finalText() == null || notice.finalText().isBlank()
                ? "\n\n本次执行未产生最终答复。"
                : "\n\n子 Agent 最终答复（系统转交原文）：\n" + notice.finalText();

        String dedupKey = "sub-agent-finished:" + notice.childExecutionId() + ":" + commanderRoleId;
        // 收件人是主理人所在根会话（邮箱归属会话，角色列只做快照）；发信会话就是发通知的那一路子会话。
        emailService.sendMailOnce(new MailRecipient(notice.rootSessionId(), commanderRoleId), content,
                new MailSendContext(notice.rootSessionId(), senderId, notice.childSessionId(), teamId), dedupKey);
    }

    /** 终结提醒内部投递参数：收敛正文拼装入参，外部代理分支的 {@code changeSection} 固定传空串。 */
    private record CommanderNotice(
            Long rootExecutionId,
            Long rootSessionId,
            Long explicitSenderAgentId,
            Long explicitTeamId,
            String actorLabel,
            Long childSessionId,
            Long childExecutionId,
            ExecutionState state,
            String errorMessage,
            String finalText,
            String changeSection
    ) {
    }

    /** 未建立执行时仍先投递失败事实，根才能安全解除等待。 */
    public void notifyAbandoned(Long rootExecutionId, Long childSessionId) {
        Execution root = executionRepository.getObject().findById(String.valueOf(rootExecutionId))
                .orElseThrow(ClientException::new);
        Map<String, Object> attributes = root.getAgentRequest().runtimeParametersOrDefault().getAttributes();
        Long commanderRoleId = ExecutionAttributes.mailboxRoleId(attributes);
        throwIf(commanderRoleId == null, "协作根执行未绑定主理人");
        Long rootSessionId = ExecutionIdentity.sessionId(root);
        emailService.sendMailOnce(new MailRecipient(rootSessionId, commanderRoleId),
                "子会话 " + childSessionId + " 未能建立执行，请检查受理失败原因。",
                new MailSendContext(rootSessionId, commanderRoleId, rootSessionId,
                        ExecutionAttributes.readLong(attributes, ExecutionAttributes.TEAM_ID)),
                "sub-agent-abandoned:" + rootExecutionId + ":" + childSessionId);
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

}
