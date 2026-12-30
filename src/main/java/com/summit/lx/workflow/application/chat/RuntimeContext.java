package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.Execution;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.workflow.application.runtime.AgentRuntimeAttachment;
import com.summit.lx.workflow.application.runtime.ExternalAcpAttachment;
import com.summit.lx.session.domain.model.ChatInputSchema;
import com.summit.lx.session.domain.model.MessageAttachment;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.shared.model.AgentPermissionMode;

import java.util.List;

/**
 * 一次运行需要的上下文，按语义分成五组：身份、Agent 绑定、会话与工作区、运行档位、上下文载荷。
 *
 * <p><b>为什么分组而不是十四个平级字段</b>：平级字段的构造器是十四个位置参数，其中
 * 五六对是相邻的同行类型（两个 ID、两个布尔、两段消息）。加字段时靠「数第几个」填参，
 * 填错位置编译器不会说话，运行期才在某个分支上炸。分组后新增字段只落在自己的子记录里，
 * 主构造器不再变长。</p>
 *
 * <p><b>扁平访问器只为存量调用点保留</b>：{@code context.turnId()} 等价于
 * {@code context.session().turnId()}。新写的代码请直接用子对象，别再往上加扁平字段。</p>
 *
 * <p>身份不走 ThreadLocal（HC-1），由 {@link ExecutionContext} 显式随调用链传播。</p>
 */
public record RuntimeContext(
        ExecutionContext executionContext,
        AgentSelection agent,
        SessionBinding sessionBinding,
        RunProfile profile,
        ContextPayload payload
) {

    /**
     * 谁在跑：团队优先于单 Agent；同时携带智能体分类与策略专属的运行期附件，
     * 编排层按 {@link #effectiveKind()} 路由到对应策略，不再硬编码分支判定。
     */
    public record AgentSelection(Long agentId, Long teamId, AgentKind kind, AgentRuntimeAttachment runtimeAttachment) {

        public AgentSelection {
            kind = kind == null ? AgentKind.CUSTOM : kind;
        }

        /** 本地 Agent 或协作团队（默认归类为 {@link AgentKind#CUSTOM}）。 */
        public AgentSelection(Long agentId, Long teamId) {
            this(agentId, teamId, AgentKind.CUSTOM, null);
        }

        /** 兼容存量调用点的外部 ACP 构造：携带 peer 时自动标记为 {@link AgentKind#EXTERNAL}。 */
        public AgentSelection(Long agentId, Long teamId, AcpPeer externalPeer) {
            this(agentId, teamId,
                    externalPeer != null ? AgentKind.EXTERNAL : AgentKind.CUSTOM,
                    externalPeer != null ? new ExternalAcpAttachment(externalPeer) : null);
        }

        /** 裸模型：没有绑定的 Agent，也没有协作团队。 */
        public static AgentSelection none() {
            return new AgentSelection(null, null, AgentKind.CUSTOM, null);
        }

        /** 返回生效的智能体来源分类（紧凑构造器已保证非空）。 */
        public AgentKind effectiveKind() {
            return kind;
        }

        /** 按具体类型获取策略专属的运行期附件；缺失或类型不匹配时明确失败，不静默返回空。 */
        public <T extends AgentRuntimeAttachment> T requireAttachment(Class<T> type) {
            if (runtimeAttachment == null) {
                throw new IllegalStateException("缺少运行期附件: kind=" + kind + ", expected=" + type.getSimpleName());
            }
            if (!type.isInstance(runtimeAttachment)) {
                throw new IllegalStateException("运行期附件类型不匹配: kind=" + kind
                        + ", expected=" + type.getSimpleName()
                        + ", actual=" + runtimeAttachment.getClass().getSimpleName());
            }
            return type.cast(runtimeAttachment);
        }

        /** 外部智能体对应的 ACP 节点；非外部执行为 {@code null}。 */
        public AcpPeer externalPeer() {
            return runtimeAttachment instanceof ExternalAcpAttachment(AcpPeer peer) ? peer : null;
        }

        /** 是否由外部 ACP 智能体执行。 */
        public boolean isExternal() {
            return kind == AgentKind.EXTERNAL;
        }
    }

    /**
     * 跑在哪个会话与工作区，以及受理后才有归属的轮次与执行。
     *
     * <p>{@code turnId} / {@code execution} 在受理事务里填上：解析阶段它们还不存在，
     * 所以只能由 {@code withTurnId} / {@code withExecution} 逐步补齐，不能一次性构造。</p>
     */
    public record SessionBinding(SessionVO session, WorkspaceSpec workspace, Long turnId, Execution execution) {

        /** 受理前：轮次与执行都还没有。 */
        public static SessionBinding beforeAdmission(SessionVO session, WorkspaceSpec workspace) {
            return new SessionBinding(session, workspace, null, null);
        }

        public SessionBinding withTurnId(Long turnId) {
            return new SessionBinding(session, workspace, turnId, execution);
        }

        public SessionBinding withExecution(Execution execution) {
            return new SessionBinding(session, workspace, turnId, execution);
        }
    }

    /**
     * 运行档位：模型连接、本轮指令与调度归属。
     *
     * <p><b>为什么这一层还要再分组</b>：{@code RuntimeContextShapeTest} 守着「每个语义组不超过
     * 四个组件」。定时任务把「无人值守」与「任务标识」加进来后，平铺的档位组变成六个组件，
     * 又回到「什么都往里塞」的老路。所以按语义收成三组：模型连接与能力、意图与放行档位、
     * 调度归属。</p>
     */
    public record RunProfile(ModelBinding model, IntentProfile intent, ScheduleBinding schedule) {

        /** 模型连接、识图声明、动态请求头模板与本轮 Agent 声明的思考强度（请求级覆盖）：前三者来自同一次配置读取，模板不参与 ModelConfig 冻结。 */
        public record ModelBinding(TextModelConfig modelConfig, boolean vision,
                                   RuntimeModel.HeaderTemplates headerTemplates, String reasoningEffort) {
            public ModelBinding {
                headerTemplates = headerTemplates == null ? RuntimeModel.HeaderTemplates.EMPTY : headerTemplates;
            }

            /** 兼容存量三参构造：不声明思考强度，由框架缺省或模型配置上的全局设置生效。 */
            public ModelBinding(TextModelConfig modelConfig, boolean vision,
                               RuntimeModel.HeaderTemplates headerTemplates) {
                this(modelConfig, vision, headerTemplates, null);
            }

            /** 兼容存量调用点的两参构造：无动态请求头模板。 */
            public ModelBinding(TextModelConfig modelConfig, boolean vision) {
                this(modelConfig, vision, RuntimeModel.HeaderTemplates.EMPTY, null);
            }
        }

        /**
         * 本轮指令与放行档位。
         *
         * <p>{@code permissionMode} 此处已是**生效档位**（/plan 轮次在受理前已收口为只读访问），
         * 下游不再回看 {@code plan} 重算权限；{@code plan} 只决定 {@code create_plan} 的取舍。</p>
         *
         * <p>{@code worktreeIntent} 是首条命令声明的工作树创建意图：只影响受理事务内的建树与
         * cwd 迁移，模型与组装阶段不读它。</p>
         */
        public record IntentProfile(AgentPermissionMode permissionMode, boolean plan,
                                    ChatCommand.WorktreeIntent worktreeIntent) {

            /** 兼容存量调用点的两参构造：不带工作树意图。 */
            public IntentProfile(AgentPermissionMode permissionMode, boolean plan) {
                this(permissionMode, plan, null);
            }
        }

        /** 调度归属：交互入口提交时用 {@link #interactive()}，定时任务提交时带上任务标识。 */
        public record ScheduleBinding(boolean unattended, Long scheduledTaskId) {

            /** 交互入口：有人值守，也不属于任何定时任务。 */
            public static ScheduleBinding interactive() {
                return new ScheduleBinding(false, null);
            }
        }

        /** 兼容交互入口与存量单测的四参构造：默认非无人值守。 */
        public RunProfile(TextModelConfig modelConfig, boolean vision,
                          AgentPermissionMode permissionMode, boolean plan) {
            this(new ModelBinding(modelConfig, vision), new IntentProfile(permissionMode, plan),
                    ScheduleBinding.interactive());
        }

        // ---- 扁平访问器：仅为存量调用点保留，新代码请直接用上面的子对象 ----

        public TextModelConfig modelConfig() {
            return model.modelConfig();
        }

        public boolean vision() {
            return model.vision();
        }

        public RuntimeModel.HeaderTemplates headerTemplates() {
            return model.headerTemplates();
        }

        public AgentPermissionMode permissionMode() {
            return intent.permissionMode();
        }

        public boolean plan() {
            return intent.plan();
        }

        /** 首条命令的新工作树意图；{@code null} 表示本轮不在新工作树中启动。 */
        public ChatCommand.WorktreeIntent worktreeIntent() {
            return intent.worktreeIntent();
        }

        public boolean unattended() {
            return schedule.unattended();
        }

        public Long scheduledTaskId() {
            return schedule.scheduledTaskId();
        }
    }

    /**
     * 本轮交给模型的东西：历史消息、还没落库的用户消息、重发要复现的上下文规格，以及落库提交所需展示/收尾产物。
     *
     * @param resendSnapshot  重发专用：目标轮次当时的系统提示词与记忆段；普通请求为 {@code null}
     * @param commitArtifacts 落展示转录用的用户消息（不含模型指令）、文件附件元数据、待清理草稿图片标识与归档态输入 Schema
     */
    public record ContextPayload(List<Message> messageList, UserMessageEntity pendingUserMessage,
                                 ResendSnapshot resendSnapshot, CommitArtifacts commitArtifacts) {

        /** 事务提交时的展示写入与草稿收尾产物（与模型上下文隔离）。 */
        public record CommitArtifacts(UserMessageEntity displayUserMessage,
                                      List<MessageAttachment> userAttachments,
                                      List<String> draftImageIds,
                                      List<ChatInputSchema> inputSchemas) {

            public CommitArtifacts {
                userAttachments = userAttachments == null ? List.of() : List.copyOf(userAttachments);
                draftImageIds = draftImageIds == null ? List.of() : List.copyOf(draftImageIds);
                inputSchemas = inputSchemas == null ? List.of() : List.copyOf(inputSchemas);
            }

            public static CommitArtifacts empty() {
                return new CommitArtifacts(null, List.of(), List.of(), List.of());
            }

            /** 兼容既有三参构造：不带输入 Schema（普通文本消息）。 */
            public CommitArtifacts(UserMessageEntity displayUserMessage, List<MessageAttachment> userAttachments,
                                   List<String> draftImageIds) {
                this(displayUserMessage, userAttachments, draftImageIds, List.of());
            }
        }

        /** 兼容既有四参构造：仅传草稿图片标识，展示消息复用模型消息、文件附件置空。 */
        public ContextPayload(List<Message> messageList, UserMessageEntity pendingUserMessage,
                              ResendSnapshot resendSnapshot, List<String> draftImageIds) {
            this(messageList, pendingUserMessage, resendSnapshot,
                    new CommitArtifacts(pendingUserMessage, List.of(), draftImageIds));
        }

        public ContextPayload {
            commitArtifacts = commitArtifacts == null ? CommitArtifacts.empty() : commitArtifacts;
        }

        public UserMessageEntity displayUserMessage() {
            return commitArtifacts.displayUserMessage() != null
                    ? commitArtifacts.displayUserMessage()
                    : pendingUserMessage;
        }

        public List<MessageAttachment> userAttachments() {
            return commitArtifacts.userAttachments();
        }

        public List<String> draftImageIds() {
            return commitArtifacts.draftImageIds();
        }

        /** 本轮已归档的输入 Schema：随展示转录一起落库，前端直接据它渲染。 */
        public List<ChatInputSchema> inputSchemas() {
            return commitArtifacts.inputSchemas();
        }

        public ContextPayload withResendSnapshot(ResendSnapshot resendSnapshot) {
            return new ContextPayload(messageList, pendingUserMessage, resendSnapshot, commitArtifacts);
        }
    }

    public RuntimeContext withTurnId(Long turnId) {
        return new RuntimeContext(executionContext, agent, sessionBinding.withTurnId(turnId), profile, payload);
    }

    public RuntimeContext withExecution(Execution execution) {
        return new RuntimeContext(executionContext, agent, sessionBinding.withExecution(execution), profile, payload);
    }

    /** 重发：挂上目标轮次的上下文规格，其余分组原样不动。 */
    public RuntimeContext withResendSnapshot(ResendSnapshot resendSnapshot) {
        return new RuntimeContext(executionContext, agent, sessionBinding, profile,
                payload.withResendSnapshot(resendSnapshot));
    }

    /**
     * 首条命令建出工作树后迁移工作目录：执行身份与会话绑定同步指向新目录，其余分组原样不动。
     *
     * <p>执行身份里的 {@code cwd} 会写进框架 attributes，会话绑定的工作区规格决定工具与沙箱的
     * 落点 —— 两者漏改一个，本轮就会一半跑在工作树、一半跑在原目录。</p>
     *
     * @param cwd       新工作目录（已归一的工作树路径）
     * @param session   已按新目录重建的会话视图
     * @param workspace 已按新目录重建的工作区规格
     */
    public RuntimeContext withRelocatedWorkspace(String cwd, SessionVO session, WorkspaceSpec workspace) {
        ExecutionContext relocated = new ExecutionContext(executionContext.sessionId(),
                executionContext.rootSessionId(), executionContext.executionId(), executionContext.rootExecutionId(),
                cwd, executionContext.modelConfigId(), executionContext.permissionMode());
        return new RuntimeContext(relocated, agent,
                new SessionBinding(session, workspace, sessionBinding.turnId(), sessionBinding.execution()),
                profile, payload);
    }

    // ---- 扁平访问器：仅为存量调用点保留，新代码请用上面的子对象 ----

    public Long agentId() {
        return agent.agentId();
    }

    public Long teamId() {
        return agent.teamId();
    }

    /** 当前运行体所属的智能体分类（供策略路由按类分发，缺省为 {@link AgentKind#CUSTOM}）。 */
    public AgentKind agentKind() {
        return agent == null ? AgentKind.CUSTOM : agent.effectiveKind();
    }

    /** 按具体类型获取策略专属的运行期附件；缺失或类型不匹配时明确失败。 */
    public <T extends AgentRuntimeAttachment> T requireAttachment(Class<T> type) {
        if (agent == null) {
            throw new IllegalStateException("缺少 AgentSelection，无法读取运行期附件: " + type.getSimpleName());
        }
        return agent.requireAttachment(type);
    }

    /** 是否由外部智能体执行。 */
    public boolean isExternal() {
        return agent != null && agent.isExternal();
    }

    /**
     * 是否外部 ACP 团队指挥者上下文（外部智能体 + 团队）。
     *
     * <p>指挥者收到队员邮件后的自动续跑准入与轮次收尾的待投递输入唤醒共用本判据，
     * 避免同一条件在两处各写一遍。</p>
     */
    public boolean isExternalTeamCommander() {
        return isExternal() && teamId() != null;
    }

    /**
     * 是否外部 ACP 非团队单聊上下文（外部智能体 + 无团队），供通用委派唤醒与自动续跑共用判据。
     */
    public boolean isExternalGeneralDelegation() {
        return isExternal() && teamId() == null;
    }

    /** 外部智能体对应的 ACP 节点；本地执行为 {@code null}。 */
    public AcpPeer externalPeer() {
        return agent == null ? null : agent.externalPeer();
    }

    public SessionVO session() {
        return sessionBinding.session();
    }

    public WorkspaceSpec workspace() {
        return sessionBinding.workspace();
    }

    public Long turnId() {
        return sessionBinding.turnId();
    }

    public Execution execution() {
        return sessionBinding.execution();
    }

    public TextModelConfig modelConfig() {
        return profile.modelConfig();
    }

    public boolean vision() {
        return profile.vision();
    }

    public AgentPermissionMode permissionMode() {
        return profile.permissionMode();
    }

    /** 本轮是否 {@code /plan} 快捷命令：决定 {@code create_plan} 的取舍，权限收口已在上游完成。 */
    public boolean plan() {
        return profile.plan();
    }

    /** 首条命令的新工作树意图；{@code null} 表示本轮不在新工作树中启动。 */
    public ChatCommand.WorktreeIntent worktreeIntent() {
        return profile.worktreeIntent();
    }

    public boolean unattended() {
        return profile.unattended();
    }

    public Long scheduledTaskId() {
        return profile.scheduledTaskId();
    }

    public List<Message> messageList() {
        return payload.messageList();
    }

    public UserMessageEntity pendingUserMessage() {
        return payload.pendingUserMessage();
    }

    public ResendSnapshot resendSnapshot() {
        return payload.resendSnapshot();
    }

    /** 落展示转录用的用户消息（不含模型指令与附件围栏）。 */
    public UserMessageEntity displayUserMessage() {
        return payload.displayUserMessage();
    }

    /** 落展示转录用的文件附件元数据列表。 */
    public List<MessageAttachment> userAttachments() {
        return payload.userAttachments();
    }

    /** 本轮引用的草稿图片标识：受理事务提交后要按它清理草稿目录。 */
    public List<String> draftImageIds() {
        return payload.draftImageIds();
    }

    /** 本轮已归档的输入 Schema：与用户消息同事务落库。 */
    public List<ChatInputSchema> inputSchemas() {
        return payload.inputSchemas();
    }
}
