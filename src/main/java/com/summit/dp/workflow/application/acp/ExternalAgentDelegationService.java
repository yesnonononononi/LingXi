package com.summit.dp.workflow.application.acp;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.acp.application.AcpPeerRegistryService;
import com.summit.dp.acp.contract.AcpEvent;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * 外部 Agent 委派编排服务：按登记册准入并驱动远端 ACP 会话，委派入参与结果直接落主会话的工具消息。
 *
 * <p>同一个根会话多次委派同一节点时续接既有的远端会话；远端会话失效（HTTP 404）时清除绑定、
 * 新建会话并重试一次。远端发起的权限审批或结构化提问一律自动拒绝并回传，避免远端等到超时，
 * 自动拒绝的次数随回执一并返回。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExternalAgentDelegationService {

    private static final String INTERACTION_REJECT_MESSAGE = "外部委派当前不支持人工审批，已自动拒绝";
    private static final String INTERACTION_REJECT_ACTION = "reject";

    private final AcpPeerRegistryService registry;
    private final AcpClient acpClient;
    private final AcpExternalSessionStore sessionStore;
    private final ObjectMapper objectMapper;

    /** 一次委派请求：根会话、目标节点、任务正文、附加约束与工作目录。 */
    public record DelegationCommand(
            Long rootSessionId,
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
            Optional<String> bound = sessionStore.find(command.rootSessionId(), peer.getPeerKey());
            boolean reused = bound.isPresent();
            String remoteSessionId = bound.orElseGet(() -> openRemoteSession(peer, command));
            AcpClient.PromptOutcome outcome = runPrompt(peer, remoteSessionId, promptText);
            if (outcome.remoteSessionLost() && reused) {
                sessionStore.clear(command.rootSessionId(), peer.getPeerKey());
                remoteSessionId = openRemoteSession(peer, command);
                outcome = runPrompt(peer, remoteSessionId, promptText);
            }
            return new DelegationResult(outcome.isSuccess(), renderReceipt(peer, outcome));
        } catch (IllegalStateException e) {
            return new DelegationResult(false, e.getMessage());
        }
    }

    private String openRemoteSession(AcpPeer peer, DelegationCommand command) {
        String created = acpClient.createSession(peer, command.workDir(), "LingXi #" + command.rootSessionId());
        sessionStore.bind(command.rootSessionId(), peer.getPeerKey(), created);
        return created;
    }

    private AcpClient.PromptOutcome runPrompt(AcpPeer peer, String remoteSessionId, String promptText) {
        Consumer<AcpEvent> onEvent = event -> {
            if (event instanceof AcpEvent.PermissionRequest request) {
                rejectInteraction(peer, remoteSessionId, request.interactionId(), request.title());
            } else if (event instanceof AcpEvent.ElicitationRequest request) {
                rejectInteraction(peer, remoteSessionId, request.interactionId(), request.prompt());
            }
        };
        return acpClient.promptAndStream(peer, remoteSessionId, promptText, onEvent);
    }

    private void rejectInteraction(AcpPeer peer, String remoteSessionId, String interactionId, String title) {
        try {
            acpClient.respondInteraction(peer, remoteSessionId, interactionId,
                    INTERACTION_REJECT_ACTION, INTERACTION_REJECT_MESSAGE);
            log.info("外部 ACP Agent 发起交互请求并已自动拒绝: peerKey={}, remoteSessionId={}, interactionId={}, title={}",
                    peer.getPeerKey(), remoteSessionId, interactionId, title);
        } catch (RuntimeException e) {
            log.warn("回传外部 ACP 交互拒绝失败，转为中断远端轮次: peerKey={}, interactionId={}, error={}",
                    peer.getPeerKey(), interactionId, e.toString());
            acpClient.cancelSession(peer, remoteSessionId);
        }
    }

    private static String buildPromptText(String task, String extraPrompt) {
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
