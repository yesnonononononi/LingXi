package com.summit.dp.workflow.application.acp;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.acp.application.AcpPeerRegistryService;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 外部标准 ACP Agent 委派编排服务：按登记册准入并通过 {@link AcpClient} 驱动标准 ACP 子进程，
 * 同一根会话多次委派同一节点时自动复用子进程与远端会话上下文，结果落回主会话工具消息。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExternalAgentDelegationService {

    private final AcpPeerRegistryService registry;
    private final AcpClient acpClient;
    private final ObjectMapper objectMapper;

    /** 一次委派请求：根会话、执行与轮次身份、目标节点、任务正文、附加约束与工作目录。 */
    public record DelegationCommand(
            Long rootSessionId,
            Long executionId,
            Long turnId,
            String peerKey,
            String task,
            String prompt,
            String workDir
    ) {
    }

    public record DelegationResult(boolean success, String payload) {
    }

    /** 落主会话工具消息的结构化回执：空字段不进 JSON，字段名即对外契约。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DelegationReceipt(
            String source,
            String peerKey,
            String peerName,
            String remoteSessionId,
            String stopReason,
            String output,
            String error,
            Integer interactionCount
    ) {
    }

    public DelegationResult delegate(DelegationCommand command) {
        AcpPeer peer;
        try {
            peer = registry.requireDelegatable(command.peerKey());
        } catch (ClientException e) {
            return new DelegationResult(false, e.getMessage());
        }

        String promptText = buildPromptText(command.task(), command.prompt());
        try {
            AcpClient.PromptOutcome outcome = acpClient.prompt(new AcpClient.PromptCommand(
                    command.rootSessionId(),
                    command.executionId(),
                    command.turnId(),
                    peer,
                    command.workDir(),
                    promptText));
            return new DelegationResult(outcome.isSuccess(), renderReceipt(peer, outcome));
        } catch (RuntimeException e) {
            log.warn("外部 ACP Agent 委派执行失败: peerKey={}, rootSessionId={}, error={}",
                    peer.getPeerKey(), command.rootSessionId(), e.toString());
            return new DelegationResult(false, e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    public AcpPeer requireDelegatable(String peerKey) {
        return registry.requireDelegatable(peerKey);
    }

    public static String buildPromptText(String task, String extraPrompt) {
        String trimmedTask = task == null ? "" : task.trim();
        if (extraPrompt == null || extraPrompt.isBlank()) {
            return trimmedTask;
        }
        return trimmedTask + "\n\n" + extraPrompt.trim();
    }

    private String renderReceipt(AcpPeer peer, AcpClient.PromptOutcome outcome) {
        DelegationReceipt receipt = new DelegationReceipt(
                "external_acp",
                peer.getPeerKey(),
                peer.getName(),
                outcome.remoteSessionId(),
                outcome.stopReason(),
                outcome.output(),
                blankToNull(outcome.errorMessage()),
                outcome.interactionCount() > 0 ? outcome.interactionCount() : null);
        try {
            return objectMapper.writeValueAsString(receipt);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("外部委派回执序列化失败: " + e.getMessage(), e);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
