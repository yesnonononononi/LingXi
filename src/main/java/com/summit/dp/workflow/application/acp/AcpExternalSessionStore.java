package com.summit.dp.workflow.application.acp;

import com.summit.dp.acp.domain.AcpPeer;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地根会话与远端外部 ACP 会话的绑定表（方案 A：不改数据库表结构）。
 *
 * <p>同一个 LingXi 主会话多次委派同一个外部 Agent 时，自动续接既有的 {@code remoteSessionId}，
 * 保留外部 Agent 侧的多轮上下文。</p>
 */
@Component
public class AcpExternalSessionStore {

    private final Map<String, String> remoteSessionByKey = new ConcurrentHashMap<>();

    public Optional<String> find(Long rootSessionId, String peerKey) {
        String key = compositeKey(rootSessionId, peerKey);
        return key == null ? Optional.empty() : Optional.ofNullable(remoteSessionByKey.get(key));
    }

    public void bind(Long rootSessionId, String peerKey, String remoteSessionId) {
        String key = compositeKey(rootSessionId, peerKey);
        if (key != null && remoteSessionId != null && !remoteSessionId.isBlank()) {
            remoteSessionByKey.put(key, remoteSessionId);
        }
    }

    public void clear(Long rootSessionId, String peerKey) {
        String key = compositeKey(rootSessionId, peerKey);
        if (key != null) {
            remoteSessionByKey.remove(key);
        }
    }

    private static String compositeKey(Long rootSessionId, String peerKey) {
        String normalized = AcpPeer.normalizePeerKey(peerKey);
        if (rootSessionId == null || normalized.isEmpty()) {
            return null;
        }
        return rootSessionId + ":" + normalized;
    }
}
