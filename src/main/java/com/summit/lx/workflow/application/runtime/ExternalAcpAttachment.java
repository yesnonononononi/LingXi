package com.summit.lx.workflow.application.runtime;

import com.summit.lx.acp.domain.AcpPeer;

import java.util.Objects;

/**
 * 外部 ACP 智能体（{@link com.summit.lx.agent.domain.model.AgentKind#EXTERNAL}）的运行期附件。
 */
public record ExternalAcpAttachment(AcpPeer peer) implements AgentRuntimeAttachment {

    public ExternalAcpAttachment {
        Objects.requireNonNull(peer, "外部 ACP 节点配置不能为空");
    }
}
