package com.summit.lx.workflow.application.acp;

import com.summit.lx.session.application.event.SessionsPurgedEvent;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.tools.application.port.ToolCatalog;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 外部 ACP 协作根会话的回调 MCP 令牌登记表。
 *
 * <p>为外部 ACP 团队指挥者（4 个协作工具）与开启通用委派的外部单聊根会话（2 个委派控制工具）
 * 签发 256-bit 随机 Bearer 令牌，供本机回环 HTTP MCP 端点（{@link #ENDPOINT_PATH}）鉴权并还原当前轮次的执行上下文。</p>
 *
 * <p>同一 {@code (rootSessionId, scope, teamId, commanderAgentId)} 在多轮对话中复用同一个令牌，仅原地刷新
 * {@code executionId}/{@code turnId}/{@code historyRevision}；切换团队、切换协作档位或更换执行者时撤销旧令牌并签发新令牌，
 * 配合 {@code SessionBootstrap#mcpSignature} 中的请求头摘要自动触发远端 ACP 会话重建；
 * 会话清理/删除、退出团队且关闭通用委派时由调用方撤销对应令牌。</p>
 */
@Component
public class ExternalTeamMcpRegistry {

    /** 本机回环回调 MCP 统一端点路径（应用层与 API 层共用单一真源）。 */
    public static final String ENDPOINT_PATH = "/internal/acp-collab-mcp";

    /** 外部 ACP 协作回调 MCP 的授权档位，严格对齐 {@code ToolListProcessor#collaborationTools}。 */
    public enum CollaborationScope {
        /** 团队指挥者：暴露委派、邮件、窥探、终止 4 个工具。 */
        TEAM_COMMANDER(List.of(
                ToolCatalog.CALL_SUB_AGENT,
                ToolCatalog.SEND_MAIL_TO_AGENT,
                ToolCatalog.PEEK_TEAMMATE_STATE,
                ToolCatalog.TERMINATE_SUB_AGENT)),
        /** 单 Agent 通用委派：仅暴露委派与终止 2 个工具。 */
        GENERAL_DELEGATION(List.of(
                ToolCatalog.CALL_SUB_AGENT,
                ToolCatalog.TERMINATE_SUB_AGENT));

        private final List<String> allowedTools;
        private final Set<String> allowedToolSet;

        CollaborationScope(List<String> allowedTools) {
            this.allowedTools = List.copyOf(allowedTools);
            this.allowedToolSet = Set.copyOf(allowedTools);
        }

        public List<String> allowedTools() {
            return allowedTools;
        }

        public boolean allows(String toolName) {
            return toolName != null && allowedToolSet.contains(toolName);
        }
    }

    /** 绑定在单个会话级回调 MCP 令牌上的权威上下文快照。 */
    public record TeamMcpBinding(
            long rootSessionId,
            Long teamId,
            long commanderAgentId,
            String executionId,
            Long turnId,
            String cwd,
            AgentPermissionMode permissionMode,
            long historyRevision,
            CollaborationScope scope
    ) {
        public TeamMcpBinding {
            scope = scope != null
                    ? scope
                    : (teamId != null ? CollaborationScope.TEAM_COMMANDER : CollaborationScope.GENERAL_DELEGATION);
        }

        public TeamMcpBinding(long rootSessionId,
                              Long teamId,
                              long commanderAgentId,
                              String executionId,
                              Long turnId,
                              String cwd,
                              AgentPermissionMode permissionMode,
                              long historyRevision) {
            this(rootSessionId, teamId, commanderAgentId, executionId, turnId, cwd, permissionMode, historyRevision,
                    teamId != null ? CollaborationScope.TEAM_COMMANDER : CollaborationScope.GENERAL_DELEGATION);
        }
    }

    private final SecureRandom random = new SecureRandom();
    private final Map<String, TeamMcpBinding> byToken = new ConcurrentHashMap<>();
    private final Map<Long, String> tokenByRootSession = new ConcurrentHashMap<>();

    /**
     * 为协作根会话登记或原地刷新回调令牌。
     *
     * @param binding 当前轮次的外部协作上下文
     * @return 用于 {@code Authorization: Bearer <token>} 的随机令牌
     */
    public synchronized String registerOrUpdate(TeamMcpBinding binding) {
        String existingToken = tokenByRootSession.get(binding.rootSessionId());
        if (existingToken != null) {
            TeamMcpBinding previous = byToken.get(existingToken);
            if (previous != null
                    && previous.scope() == binding.scope()
                    && Objects.equals(previous.teamId(), binding.teamId())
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

    /** 撤销指定根会话的回调令牌（会话重置、删除、退出团队或关闭通用委派时调用）。 */
    public synchronized void revokeSession(long rootSessionId) {
        String token = tokenByRootSession.remove(rootSessionId);
        if (token != null) {
            byToken.remove(token);
        }
    }

    /** 批量撤销已清理会话的回调令牌。 */
    public synchronized void revokeSessions(Collection<Long> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return;
        }
        for (Long sessionId : sessionIds) {
            if (sessionId != null) {
                revokeSession(sessionId);
            }
        }
    }

    /** 监听会话附属数据清理事件，撤销对应会话的回调令牌。 */
    @EventListener
    public void onSessionsPurged(SessionsPurgedEvent event) {
        if (event != null) {
            revokeSessions(event.sessionIds());
        }
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
