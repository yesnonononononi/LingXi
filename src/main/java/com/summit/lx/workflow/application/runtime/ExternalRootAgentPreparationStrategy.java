package com.summit.lx.workflow.application.runtime;

import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.session.domain.model.SkillSchema;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.turn.domain.model.TurnModelSnapshot;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;

/**
 * 外部 ACP 智能体（{@link AgentKind#EXTERNAL}）根会话准备策略。
 *
 * <p>负责外部智能体的能力边界校验（团队指挥者 HTTP MCP 探测、暂不支持 /plan 与内置浏览器技能、
 * 重发、无人值守）、跳过本地基座模型解析与配置冻结，并在轮次留痕中记录远端默认模型。</p>
 */
@Component
public class ExternalRootAgentPreparationStrategy implements RootAgentPreparationStrategy {

    private static final Set<AgentKind> SUPPORTED = EnumSet.of(AgentKind.EXTERNAL);

    private final AcpPeerRegistryService acpPeerRegistryService;

    @Autowired
    public ExternalRootAgentPreparationStrategy(@Autowired(required = false) AcpPeerRegistryService acpPeerRegistryService) {
        this.acpPeerRegistryService = acpPeerRegistryService;
    }

    @Override
    public Set<AgentKind> supportedKinds() {
        return SUPPORTED;
    }

    @Override
    public BindingPreparation prepareBinding(BindingPrepareInput input) {
        AgentVO executor = input.executor();
        if (input.teamId() != null) {
            if (acpPeerRegistryService == null || !acpPeerRegistryService.supportsMcpHttp(executor.getExternalPeerKey())) {
                throw new ClientException("外部智能体「" + executor.getName()
                        + "」尚未通过 HTTP MCP 能力探测，暂不支持担任团队指挥者；请先在「外部连接」中测试连接");
            }
        }
        if (input.command().plan()) {
            throw new ClientException("外部智能体暂不支持 /plan 规划模式");
        }
        if (SkillSchema.containsBrowserControl(input.command().inputSchemas())) {
            throw new ClientException("外部智能体暂不支持内置浏览器技能（browser-control）");
        }
        if (input.hasResendSnapshot()) {
            throw new ClientException("外部智能体会话暂不支持编辑重发");
        }
        if (input.unattended()) {
            throw new ClientException("外部智能体暂不支持无人值守任务");
        }
        if (acpPeerRegistryService == null) {
            throw new ClientException("外部 ACP 服务未就绪");
        }
        AcpPeer peer = acpPeerRegistryService.requireDelegatable(executor.getExternalPeerKey());
        return new BindingPreparation(true, new ExternalAcpAttachment(peer));
    }

    @Override
    public RuntimeContext.RunProfile.ModelBinding resolveModelBinding(ModelBindingInput input) {
        // 外部智能体不由本地基座模型驱动，图片能力由 ACP 握手协商校验。
        return new RuntimeContext.RunProfile.ModelBinding(null, true);
    }

    @Override
    public TurnModelSnapshot resolveTurnModelSnapshot(RuntimeContext context) {
        AcpPeer peer = context.requireAttachment(ExternalAcpAttachment.class).peer();
        return TurnModelSnapshot.of(peer.effectiveDefaultModel(), null, null);
    }
}
