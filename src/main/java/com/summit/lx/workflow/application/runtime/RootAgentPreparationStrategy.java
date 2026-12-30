package com.summit.lx.workflow.application.runtime;

import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.turn.domain.model.TurnModelSnapshot;
import com.summit.lx.workflow.application.chat.ChatCommand;
import com.summit.lx.workflow.application.chat.RuntimeContext;

/**
 * 根会话准备与配置冻结策略。
 *
 * <p>由 {@link com.summit.lx.workflow.application.chat.RequestPreparer} 按目标智能体的
 * {@link com.summit.lx.agent.domain.model.AgentKind} 分发，封装不同类别智能体在
 * 能力准入校验、模型绑定、轮次模型留痕与配置冻结上的差异；会话初始化、附件解析与
 * 用户消息落库等通用流程仍留在编排底座中。</p>
 */
public interface RootAgentPreparationStrategy extends AgentKindStrategy {

    /**
     * 校验该类智能体在当前请求条件下的能力边界，并解析其运行期附件。
     *
     * @param input 绑定校验输入
     * @return 解析结果（包含是否跳过本地模型命令回落及策略专属的运行期附件）
     */
    BindingPreparation prepareBinding(BindingPrepareInput input);

    /**
     * 解析本轮模型连接与识图声明。
     *
     * @param input 模型解析输入
     * @return 本轮模型绑定
     */
    RuntimeContext.RunProfile.ModelBinding resolveModelBinding(ModelBindingInput input);

    /**
     * 构造本轮落库所需的模型留痕快照。
     *
     * @param context 已准备好的运行上下文
     * @return 轮次模型快照
     */
    TurnModelSnapshot resolveTurnModelSnapshot(RuntimeContext context);

    /** 受理前冻结本轮运行配置；不需要本地配置冻结的类别沿用默认空实现。 */
    default void freezeConfigurations(RuntimeContext context) {
    }

    /** 绑定校验输入：{@code command} 由调用方非空保证（受理入口先查空再分发到策略）。 */
    record BindingPrepareInput(
            AgentVO executor,
            ChatCommand command,
            Long teamId,
            boolean hasResendSnapshot,
            boolean unattended
    ) {
    }

    /** 绑定校验与附件解析产物。 */
    record BindingPreparation(boolean skipLocalCommandResolution, AgentRuntimeAttachment runtimeAttachment) {

        /** 本地通用路径：走本地命令/模型回落，无额外运行期附件。 */
        public static BindingPreparation localDefault() {
            return new BindingPreparation(false, null);
        }
    }

    /** 模型绑定解析输入。 */
    record ModelBindingInput(
            Long agentId,
            Long requestedModelId,
            SettingsView settings,
            UserMessageEntity modelUserMessage
    ) {
    }
}
