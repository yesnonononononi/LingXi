package com.summit.dp.workflow.application.acp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.acp.application.AcpPeerRegistryService;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.acp.domain.AcpPeerHealth;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 方案 A 外部 Agent 委派编排服务：零表结构改动，按登记册准入并驱动远端 ACP 会话。
 *
 * <p>仅允许委派「已登记 + 已启用 + 在线」的外部 Peer；委派入参与结果直接落主会话的工具消息，
 * 远端会话标识由 {@link AcpExternalSessionStore} 缓存续接。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExternalAgentDelegationService {

    private final AcpPeerRegistryService registry;
    private final AcpClient acpClient;
    private final AcpExternalSessionStore sessionStore;
    private final ObjectMapper objectMapper;

    public record DelegationResult(boolean success, String payload) {
    }

    public DelegationResult delegate(Long rootSessionId, String rawPeerKey, String task,
                                     String extraPrompt, String workDir) {
        AcpPeer peer = registry.findByPeerKey(rawPeerKey).orElse(null);
        if (peer == null) {
            return new DelegationResult(false, "未找到已登记的外部 Agent: " + rawPeerKey);
        }
        if (!peer.isEnabled()) {
            return new DelegationResult(false, "外部 Agent 已被禁用，无法委派: " + peer.getPeerKey());
        }
        AcpPeerHealth health = registry.healthOf(peer.getPeerKey());
        if (!health.isOnline()) {
            return new DelegationResult(false,
                    "外部 Agent 当前不在线（状态: " + health.status() + "），请先在「外部连接」确认连通: "
                            + peer.getPeerKey());
        }

        String remoteSessionId = sessionStore.find(rootSessionId, peer.getPeerKey())
                .orElseGet(() -> {
                    String created = acpClient.createSession(peer, workDir, "LingXi #" + rootSessionId);
                    sessionStore.bind(rootSessionId, peer.getPeerKey(), created);
                    return created;
                });

        String fullPrompt = buildPromptText(task, extraPrompt, workDir);
        AcpClient.PromptOutcome outcome = acpClient.promptAndStream(peer, remoteSessionId, fullPrompt, event -> {
            if ("permission_request".equals(event.type()) || "elicitation_request".equals(event.type())) {
                log.info("外部 ACP Agent 发起交互请求: peerKey={}, remoteSessionId={}, interactionId={}, title={}",
                        peer.getPeerKey(), remoteSessionId, event.interactionId(), event.title());
            }
        });

        return new DelegationResult(outcome.isSuccess(), renderReceipt(peer, outcome));
    }

    private static String buildPromptText(String task, String extraPrompt, String workDir) {
        StringBuilder sb = new StringBuilder();
        sb.append(task.trim());
        if (extraPrompt != null && !extraPrompt.isBlank()) {
            sb.append("\n\n").append(extraPrompt.trim());
        }
        if (workDir != null && !workDir.isBlank()) {
            sb.append("\n\n[workDir] ").append(workDir.trim());
        }
        return sb.toString();
    }

    private String renderReceipt(AcpPeer peer, AcpClient.PromptOutcome outcome) {
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("source", "external_acp");
        receipt.put("peerKey", peer.getPeerKey());
        receipt.put("peerName", peer.getName());
        receipt.put("remoteSessionId", outcome.remoteSessionId());
        receipt.put("stopReason", outcome.stopReason());
        receipt.put("output", outcome.output());
        if (outcome.errorMessage() != null && !outcome.errorMessage().isBlank()) {
            receipt.put("error", outcome.errorMessage());
        }
        if (outcome.interactionCount() > 0) {
            receipt.put("interactionCount", outcome.interactionCount());
        }
        try {
            return objectMapper.writeValueAsString(receipt);
        } catch (Exception e) {
            return outcome.output() == null ? "" : outcome.output();
        }
    }
}
