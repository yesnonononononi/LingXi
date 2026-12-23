package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.AgentRequest;
import com.summit.core.conf.SensitiveDataSpec;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.execution.application.service.RuntimeConfigurationService;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.turn.domain.model.ChatTurnStatus;
import com.summit.lx.turn.domain.model.TurnAcceptSnapshot;
import com.summit.lx.turn.domain.model.TurnModelSnapshot;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * 子会话轮次落账：把一次子执行记成<b>可见事实</b> —— 建子轮次、把执行事件归属元数据指向它、追加用户任务消息。
 *
 * <p>委派与工作流节点是同一类子执行，落账面逐项相同：帧事件投影与消息库查询依赖 {@code chat_turn} 与带
 * {@code turnId} 的事件元数据，缺任一步时子会话面板能看到会话头与用量却显示「暂无消息」。
 * 记录口径只在本类定义一次，调用方只说清「这次子执行归谁、属于哪一代际」，不各自拼记录。</p>
 *
 * <p><b>两条时序约束：</b>必须先建轮次、再写消息 —— 消息要带 {@code turn_id}，反过来写不出正确归属；
 * 消息没写成时把刚建的轮次收口为失败终态，不留孤立 ACCEPTED 行。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubSessionTurnRecorder {

    private final ChatTurnService chatTurnService;
    private final ConversationTranscriptService transcriptService;
    private final RuntimeConfigurationService runtimeConfigurations;

    /**
     * 记录一次子执行：建子轮次 → 挂事件元数据 → 追加用户任务消息。
     *
     * @param turn 本次子执行的归属信息与请求
     * @return 新建的子轮次 id（用量与消息归属都以它为准）
     * @throws RuntimeException 消息没写成时原样上抛，轮次已在本方法内收口为失败终态
     */
    public long record(ChildTurn turn) {
        SensitiveDataSpec modelSpec = turn.request().getModelConfigSpec();
        TextModelConfig model = modelSpec == null
                ? null
                : runtimeConfigurations.resolveModel(modelSpec.getId(), modelSpec.getVersion());
        long childTurnId = acceptChildTurn(turn.rootSessionId(), turn.subSessionId(), turn.parentTurnId(),
                turn.request().getExecutionId(),
                // 子执行不是用户直接发起的请求：没有发送意图，也不挂在调用方的目标上。
                // 轮次行记本轮生效强度：请求声明了就用它，未声明才看模型配置上的全局设置。
                // 框架配置不再带 provider 名，新轮次的提供方如实留空。
                TurnModelSnapshot.of(model == null ? null : model.getModelName(), null, childReasoningEffort(turn, model)));

        // 子执行自己的事件归属：会话是子会话、轮次是刚建的子轮次，根会话与代际由调用方给定。
        turn.request().runtimeParametersOrDefault().setEventMetaData(ExecutionEventMetadata.ofSubAgent(
                turn.rootSessionId(),
                turn.subSessionId(),
                childTurnId,
                turn.parentTurnId(),
                turn.historyRevision(),
                agentId(turn),
                agentName(turn)));

        appendTaskMessage(turn.rootSessionId(), turn.subSessionId(), childTurnId,
                turn.request().getExecutionId(), turn.task());
        return childTurnId;
    }

    /**
     * 记录一次外部标准 ACP 子代理执行：与本地子执行共用同一条「建轮次 → 写用户任务消息 → 失败收口」口径，
     * 区别仅在于没有本地 {@link AgentRequest}（模型快照取外部节点配置的默认模型或留空）。
     */
    public long recordExternal(long rootSessionId, long subSessionId, Long parentTurnId,
                               String executionId, String modelName, String task) {
        long childTurnId = acceptChildTurn(rootSessionId, subSessionId, parentTurnId, executionId,
                TurnModelSnapshot.of(modelName, null, null));
        appendTaskMessage(rootSessionId, subSessionId, childTurnId, executionId, task);
        return childTurnId;
    }

    /** 子执行轮次上的思考强度：请求声明的强度压过模型配置上的全局设置。 */
    private static String childReasoningEffort(ChildTurn turn, TextModelConfig model) {
        String declared = turn.request().getReasoningEffort();
        if (declared != null) return declared;
        return model == null ? null : model.getReasoningEffort();
    }

    /** 建子轮次：两条子执行入口共用同一份接受快照口径。 */
    private long acceptChildTurn(long rootSessionId, long subSessionId, Long parentTurnId, String executionId,
                                 TurnModelSnapshot modelSnapshot) {
        return chatTurnService.acceptTurn(
                subSessionId,
                rootSessionId,
                parentTurnId,
                ExecutionIdentity.numericOrNull(executionId),
                TurnAcceptSnapshot.plain(modelSnapshot));
    }

    /** 追加用户任务消息：消息没写成时把刚建的轮次收口为失败终态，不留孤立 ACCEPTED 行。 */
    private void appendTaskMessage(long rootSessionId, long subSessionId, long childTurnId,
                                   String executionId, String task) {
        try {
            transcriptService.appendUser(subSessionId, rootSessionId, childTurnId, UserMessageEntity.from(task));
        } catch (RuntimeException error) {
            markTerminalQuietly(rootSessionId, executionId, ChatTurnStatus.FAILED);
            throw error;
        }
    }

    /**
     * 收口一条还没跑起来就被放弃的子轮次，避免库里留下永远 ACCEPTED 的孤立行。
     *
     * <p>收口本身失败只告警：原始异常更重要，不能因为清理动作再抛一个把原因盖掉。</p>
     *
     * @param rootSessionId 根会话标识
     * @param executionId   子执行的执行标识；非数字标识无从收口，直接跳过
     * @param status        要落的终态
     */
    public void markTerminalQuietly(long rootSessionId, String executionId, ChatTurnStatus status) {
        if (ExecutionIdentity.numericOrNull(executionId) == null) {
            return;
        }
        try {
            chatTurnService.markTerminal(executionId, status, null, null, null, Instant.now(), rootSessionId);
        } catch (RuntimeException markFailure) {
            log.warn("收口子轮次失败: executionId={}, status={}, reason={}",
                    executionId, status, markFailure.toString());
        }
    }

    /** 委派侧拿不到 Agent（历史路径与只验模型快照的用例）时身份如实留空，不阻断落账。 */
    private static Long agentId(ChildTurn turn) {
        return turn.agent() == null ? null : turn.agent().getId();
    }

    private static String agentName(ChildTurn turn) {
        return turn.agent() == null ? null : turn.agent().getName();
    }

    /**
     * 一次子执行的落账输入：归属来源由调用方负责，记录口径归本类。
     *
     * @param rootSessionId   根会话标识
     * @param subSessionId    子会话标识
     * @param parentTurnId    发起这次子执行的父轮次，可为空
     * @param historyRevision 根会话的历史代际（子执行继承父代际，不得自行推进）
     * @param request         即将建立执行的子执行请求
     * @param agent           子执行的 Agent，可为空
     * @param task            交给子执行的任务正文
     */
    public record ChildTurn(long rootSessionId, long subSessionId, Long parentTurnId, long historyRevision,
                            AgentRequest request, AgentVO agent, String task) {
    }
}
