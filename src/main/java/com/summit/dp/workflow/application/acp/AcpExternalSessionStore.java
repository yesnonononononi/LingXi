package com.summit.dp.workflow.application.acp;

import com.summit.dp.acp.domain.AcpPeer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地根会话与远端外部 ACP 会话的绑定表。
 *
 * <p>同一个 LingXi 主会话多次委派同一个外部 Agent 时，自动续接既有的 {@code remoteSessionId}，
 * 保留外部 Agent 侧的多轮上下文。绑定只在内存中驻留：超过 {@link #BINDING_TTL} 视为失效，
 * 条目总数超过 {@link #MAX_BINDINGS} 时淘汰最早绑定的条目；远端会话失效由调用方显式 {@link #clear}。
 * 进程重启后绑定清零，下一次委派自动新建远端会话。</p>
 */
@Component
public class AcpExternalSessionStore {

    static final Duration BINDING_TTL = Duration.ofHours(24);
    static final int MAX_BINDINGS = 1000;

    private record Binding(String remoteSessionId, Instant boundAt) {
    }

    private final Map<String, Binding> bindings = new ConcurrentHashMap<>();

    public Optional<String> find(Long rootSessionId, String peerKey) {
        String key = compositeKey(rootSessionId, peerKey);
        if (key == null) {
            return Optional.empty();
        }
        Binding binding = bindings.get(key);
        if (binding == null) {
            return Optional.empty();
        }
        if (Instant.now().isAfter(binding.boundAt().plus(BINDING_TTL))) {
            bindings.remove(key);
            return Optional.empty();
        }
        return Optional.of(binding.remoteSessionId());
    }

    public void bind(Long rootSessionId, String peerKey, String remoteSessionId) {
        String key = compositeKey(rootSessionId, peerKey);
        if (key == null || remoteSessionId == null || remoteSessionId.isBlank()) {
            return;
        }
        evictOldestIfFull();
        bindings.put(key, new Binding(remoteSessionId, Instant.now()));
    }

    public void clear(Long rootSessionId, String peerKey) {
        String key = compositeKey(rootSessionId, peerKey);
        if (key != null) {
            bindings.remove(key);
        }
    }

    int size() {
        return bindings.size();
    }

    private void evictOldestIfFull() {
        if (bindings.size() < MAX_BINDINGS) {
            return;
        }
        bindings.entrySet().stream()
                .min(Comparator.comparing(entry -> entry.getValue().boundAt()))
                .ifPresent(oldest -> bindings.remove(oldest.getKey(), oldest.getValue()));
    }

    private static String compositeKey(Long rootSessionId, String peerKey) {
        String normalized = AcpPeer.normalizePeerKey(peerKey);
        if (rootSessionId == null || normalized.isEmpty()) {
            return null;
        }
        return rootSessionId + ":" + normalized;
    }
}
