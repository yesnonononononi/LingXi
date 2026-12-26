package com.summit.lx.workflow.application.acp;

import com.summit.lx.shared.model.AgentPermissionMode;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 外部 ACP 团队指挥者的会话级回调 MCP 令牌登记表。
 *
 * <p>为每个由外部 ACP 智能体担任指挥者的协作根会话签发 256-bit 随机 Bearer 令牌，
 * 供本机回环 HTTP MCP 端点（{@code /internal/acp-team-mcp}）鉴权并还原当前轮次的团队与执行上下文。</p>
 *
 * <p>同一 {@code (rootSessionId, teamId)} 在多轮对话中复用同一个令牌，仅原地刷新 {@code executionId}/{@code turnId}，
 * 避免远端 ACP 会话复用期间因令牌轮换导致工具调用返回 401；切换团队或清理会话时撤销旧令牌。</p>
 */
@Component
public class ExternalTeamMcpRegistry {

    /** 绑定在单个会话级回调 MCP 令牌上的权威上下文快照。 */
    public record TeamMcpBinding(
            long rootSessionId,
            long teamId,
            long commanderAgentId,
            String executionId,
            Long turnId,
            String cwd,
            AgentPermissionMode permissionMode
    ) {
    }

    private final SecureRandom random = new SecureRandom();
    private final Map<String, TeamMcpBinding> byToken = new ConcurrentHashMap<>();
    private final Map<Long, String> tokenByRootSession = new ConcurrentHashMap<>();

    /**
     * 为协作根会话登记或原地刷新回调令牌。
     *
     * @param binding 当前轮次的外部指挥者上下文
     * @return 用于 {@code Authorization: Bearer <token>} 的随机令牌
     */
    public synchronized String registerOrUpdate(TeamMcpBinding binding) {
        String existingToken = tokenByRootSession.get(binding.rootSessionId());
        if (existingToken != null) {
            TeamMcpBinding previous = byToken.get(existingToken);
            if (previous != null && previous.teamId() == binding.teamId()
                    && previous.commanderAgentId() == binding.commanderAgentId()) {
                byToken.put(existingToken, binding);
                return existingToken;
            }
            byToken.remove(existingToken);
        }
        String token = generateToken();
        byToken.put(token, binding);
        tokenByRootSession.put(binding.rootSessionId(), token);
        return token;
    }

    /** 按 Bearer 令牌查找绑定上下文。 */
    public Optional<TeamMcpBinding> resolve(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(byToken.get(token.trim()));
    }

    /** 撤销指定根会话的回调令牌（会话重置或删除时调用）。 */
    public synchronized void revokeSession(long rootSessionId) {
        String token = tokenByRootSession.remove(rootSessionId);
        if (token != null) {
            byToken.remove(token);
        }
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
