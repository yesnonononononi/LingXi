package com.summit.lx.workflow.application.chat;

import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.execution.application.service.RuntimeConfigurationService;
import com.summit.lx.mcp.application.service.McpService;
import com.summit.lx.model.application.config.CompactionProperties;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.personalization.domain.repository.PersonalizationRepository;
import com.summit.lx.session.InMemorySessionAttachmentStore;
import com.summit.lx.session.application.port.SessionAttachmentStore;
import com.summit.lx.session.application.port.SessionDraftImageStore;
import com.summit.lx.session.application.port.SessionDraftStore;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.skill.application.service.RequiredSkillPreloader;
import com.summit.lx.skill.application.service.SkillBlockRenderer;
import com.summit.lx.skill.application.service.SkillQueryService;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.tools.ToolListProcessorTestSupport;
import com.summit.lx.tools.application.service.ToolListProcessor;
import com.summit.lx.turn.application.port.ActiveGoalQuery;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.lx.workflow.infrastructure.policy.SkillRootResolver;
import com.summit.lx.workflow.application.chat.schema.SchemaImageArchiver;
import com.summit.lx.workflow.application.chat.schema.formatter.ChatInputSchemaFormatter;
import com.summit.lx.workflow.application.chat.schema.formatter.CodeReviewFormatterStrategy;
import com.summit.lx.workflow.application.chat.schema.formatter.ImageReviewFormatterStrategy;
import com.summit.lx.workflow.application.runtime.ExternalRootAgentPreparationStrategy;
import com.summit.lx.workflow.application.runtime.LocalRootAgentPreparationStrategy;
import com.summit.lx.workflow.application.runtime.RootAgentPreparationRouter;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.lx.workspace.application.service.WorkspaceService;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link RequestPreparer} 的测试侧构造器（命名参数化）。
 *
 * <p><b>为什么必须有它：</b>{@code RequestPreparer} 是 Lombok {@code @RequiredArgsConstructor}，
 * 19 个必填依赖只能按位置传。历史上测试直接写
 * {@code new RequestPreparer(null, mock(...), null, null, null, null, ...)} —— 只要有人新增一个
 * 同类型字段、或调整两个字段顺序，编译器一句话都不会说，运行期才在某条分支上炸成 NPE
 * （{@code RuntimeConfigurationIntegrationTest} 的 {@code settingsProvider} 就是这么变成 null 的：
 * 参数个数没变，第 6 位一直是 null，字段却早就成了必填）。</p>
 *
 * <p><b>用法：</b>只覆盖本次用例真正关心的依赖，其余走安全默认（互相独立的 Mockito 桩 +
 * 「无设置行」的默认设置视图）。默认值集中在构造函数里，只在一处维护。</p>
 *
 * <p><b>装配点唯一：</b>整个测试源码树里只允许本类（{@code RequestPreparerTestSupport}）执行位置参数装配；
 * {@code RequestPreparerConstructionRatchetTest} 会扫描 {@code src/test/java} 守住这条，
 * 新增构造点要么改用本 builder，要么显式改基线（改基线这件事本身就在评审视野里）。</p>
 */
public final class RequestPreparerTestSupport {

    /**
     * 「无设置行」时的默认设置视图。
     *
     * <p>{@link SettingsProvider#current()} 的契约是<b>返回默认视图而不是 empty</b>
     * （empty 只留给读取异常），所以这里给一个各字段全 null 的视图：调用方各自走缺省。
     * {@code teamSize} 按契约不会为 null，且本类不读取它，取值只需非空。</p>
     */
    private static final SettingsView DEFAULT_SETTINGS = SettingsView.builder().teamSize(1).build();

    /** 与 application.yaml 的 {@code lingxi.chat.input-max-chars} 默认值一致，避免用例里出现第二套口径。 */
    private static final int DEFAULT_INPUT_MAX_CHARS = 200_000;

    /** 内置默认智能体的固定桩标识：未指定执行体的会话都由它承载。 */
    public static final long DEFAULT_AGENT_ID = 1L;

    private SessionService sessionService;
    private SessionRepository sessionRepository;
    private WorkspaceService workspaceService;
    private ModelService modelService;
    private WorkspaceConverter workspaceConverter;
    private SettingsProvider settingsProvider;
    private ToolListProcessor toolListProcessor;
    /** 上下文窗口压缩参数：与生产 yaml 同源（阈值 0.95、摘要尝试 2 次）。 */
    private CompactionProperties compactionProperties;
    private ConversationTranscriptService transcriptService;
    private ModelContextService modelContextService;
    private ChatTurnService chatTurnService;
    private ActiveGoalQuery activeGoalQuery;
    private AgentService agentService;
    private TeamService teamService;
    private McpService mcpService;
    private SkillRootResolver skillRootResolver;
    private RequiredSkillPreloader requiredSkillPreloader;
    private ChatImageResolver chatImageResolver;
    private ChatDocumentResolver chatDocumentResolver;
    private SessionAttachmentStore sessionAttachments;
    /** 输入长度上限：默认用与 application.yaml 相同的 200000，用例需要别的口径时显式设。 */
    private ChatInputRules chatInputRules;
    private LocalRootPromptComposer rootPromptComposer;
    private PersonalizationRepository personalizationRepository;
    private RuntimeConfigurationService runtimeConfigurations;
    private List<MemoryLoader> memoryLoaders;
    private SessionDraftStore sessionDraftStore;
    /** 草稿图存储：输入 Schema 归档器与格式化器未显式指定时默认用它。 */
    private SessionDraftImageStore sessionDraftImageStore;
    private SessionAutoNamer sessionAutoNamer;
    /** 输入 Schema 格式化器；未显式指定时按当前附件/草稿图存储现搭一份。 */
    private ChatInputSchemaFormatter chatInputSchemaFormatter;
    private AcpPeerRegistryService acpPeerRegistryService = mock(AcpPeerRegistryService.class);
    private ExecutorPermissionResolver executorPermissionResolver;

    private RequestPreparerTestSupport() {
        this.sessionService = mock(SessionService.class);
        this.sessionRepository = mock(SessionRepository.class);
        this.workspaceService = mock(WorkspaceService.class);
        this.modelService = mock(ModelService.class);
        this.workspaceConverter = mock(WorkspaceConverter.class);
        SettingsProvider provided = mock(SettingsProvider.class);
        when(provided.current()).thenReturn(Optional.of(DEFAULT_SETTINGS));
        this.settingsProvider = provided;
        this.toolListProcessor = ToolListProcessorTestSupport.create();
        this.compactionProperties = new CompactionProperties(0.95, 9);
        this.transcriptService = mock(ConversationTranscriptService.class);
        this.modelContextService = mock(ModelContextService.class);
        this.chatTurnService = mock(ChatTurnService.class);
        // 端口契约：没有进行中的目标返回 null。mock 对 Long 返回 0，那会被受理当成「目标 ID = 0」。
        this.activeGoalQuery = sessionId -> null;
        this.agentService = mock(AgentService.class);
        stubDefaultAgent(this.agentService);
        this.teamService = mock(TeamService.class);
        this.mcpService = mock(McpService.class);
        this.skillRootResolver = new SkillRootResolver("");
        this.requiredSkillPreloader = new RequiredSkillPreloader(mock(SkillQueryService.class), new SkillBlockRenderer());
        this.chatImageResolver = new ChatImageResolver(mock(SessionDraftImageStore.class));
        this.sessionDraftImageStore = mock(SessionDraftImageStore.class);
        this.sessionAutoNamer = mock(SessionAutoNamer.class);
        this.sessionAttachments = new InMemorySessionAttachmentStore();
        this.chatInputRules = new ChatInputRules(DEFAULT_INPUT_MAX_CHARS);
        this.rootPromptComposer = new LocalRootPromptComposer("");
        this.personalizationRepository = mock(PersonalizationRepository.class);
        this.runtimeConfigurations = mock(RuntimeConfigurationService.class);
        this.memoryLoaders = List.of();
        this.sessionDraftStore = mock(SessionDraftStore.class);
    }

    /**
     * 开一个 builder。
     *
     * @return 已装好安全默认值的 builder
     */
    public static RequestPreparerTestSupport builder() {
        return new RequestPreparerTestSupport();
    }

    /** 内置默认智能体的桩：跟随默认模型、出厂空人设、审批模式档位，未指定执行体的会话落到它身上。 */
    public static AgentVO defaultAgent() {
        AgentVO agent = new AgentVO();
        agent.setId(DEFAULT_AGENT_ID);
        agent.setName("默认智能体");
        agent.setPrompt("");
        agent.setFollowDefaultModel(true);
        agent.setKind(AgentKind.SYSTEM.name());
        agent.setBuiltinKey(Agent.BUILTIN_KEY_DEFAULT);
        agent.setPermissionMode(AgentPermissionMode.APPROVAL_REQUIRED.name());
        return agent;
    }

    /** 给任意 AgentService 桩装上默认智能体口径：自带 AgentService 桩的用例必须调它。 */
    public static void stubDefaultAgent(AgentService agentService) {
        AgentVO agent = defaultAgent();
        when(agentService.defaultAgent()).thenReturn(agent);
        when(agentService.findById(DEFAULT_AGENT_ID)).thenReturn(Result.success(agent));
    }

    /**
     * 带内置默认智能体桩的 AgentRepository：会话写侧归一（未指定执行体即默认智能体）要用到它。
     *
     * @return 已经能直接交给 {@code SessionServiceImpl} 的仓储桩
     */
    public static AgentRepository defaultAgentRepository() {
        AgentRepository repository = mock(AgentRepository.class);
        Agent agent = Agent.builder().id(DEFAULT_AGENT_ID).name("默认智能体").prompt("")
                .kind(AgentKind.SYSTEM).builtinKey(Agent.BUILTIN_KEY_DEFAULT).build();
        when(repository.requireDefault()).thenReturn(agent);
        when(repository.findById(DEFAULT_AGENT_ID)).thenReturn(Optional.of(agent));
        return repository;
    }

    public RequestPreparerTestSupport sessionService(SessionService value) {
        this.sessionService = value;
        return this;
    }

    public RequestPreparerTestSupport sessionRepository(SessionRepository value) {
        this.sessionRepository = value;
        return this;
    }

    public RequestPreparerTestSupport workspaceService(WorkspaceService value) {
        this.workspaceService = value;
        return this;
    }

    public RequestPreparerTestSupport modelService(ModelService value) {
        this.modelService = value;
        return this;
    }

    public RequestPreparerTestSupport workspaceConverter(WorkspaceConverter value) {
        this.workspaceConverter = value;
        return this;
    }

    public RequestPreparerTestSupport settingsProvider(SettingsProvider value) {
        this.settingsProvider = value;
        return this;
    }

    public RequestPreparerTestSupport toolListProcessor(ToolListProcessor value) {
        this.toolListProcessor = value;
        return this;
    }

    public RequestPreparerTestSupport compactionProperties(CompactionProperties value) {
        this.compactionProperties = value;
        return this;
    }

    public RequestPreparerTestSupport transcriptService(ConversationTranscriptService value) {
        this.transcriptService = value;
        return this;
    }

    public RequestPreparerTestSupport modelContextService(ModelContextService value) {
        this.modelContextService = value;
        return this;
    }

    public RequestPreparerTestSupport chatTurnService(ChatTurnService value) {
        this.chatTurnService = value;
        return this;
    }

    public RequestPreparerTestSupport activeGoalQuery(ActiveGoalQuery value) {
        this.activeGoalQuery = value;
        return this;
    }

    public RequestPreparerTestSupport agentService(AgentService value) {
        this.agentService = value;
        return this;
    }

    public RequestPreparerTestSupport teamService(TeamService value) {
        this.teamService = value;
        return this;
    }

    public RequestPreparerTestSupport mcpService(McpService value) {
        this.mcpService = value;
        return this;
    }

    public RequestPreparerTestSupport skillRootResolver(SkillRootResolver value) {
        this.skillRootResolver = value;
        return this;
    }

    public RequestPreparerTestSupport requiredSkillPreloader(RequiredSkillPreloader value) {
        this.requiredSkillPreloader = value;
        return this;
    }

    public RequestPreparerTestSupport chatImageResolver(ChatImageResolver value) {
        this.chatImageResolver = value;
        return this;
    }

    public RequestPreparerTestSupport chatDocumentResolver(ChatDocumentResolver value) {
        this.chatDocumentResolver = value;
        return this;
    }

    public RequestPreparerTestSupport sessionAttachments(SessionAttachmentStore value) {
        this.sessionAttachments = value;
        return this;
    }

    public RequestPreparerTestSupport chatInputRules(ChatInputRules value) {
        this.chatInputRules = value;
        return this;
    }

    public RequestPreparerTestSupport rootPromptComposer(LocalRootPromptComposer value) {
        this.rootPromptComposer = value;
        return this;
    }

    public RequestPreparerTestSupport personalizationRepository(PersonalizationRepository value) {
        this.personalizationRepository = value;
        return this;
    }

    public RequestPreparerTestSupport runtimeConfigurations(RuntimeConfigurationService value) {
        this.runtimeConfigurations = value;
        return this;
    }

    public RequestPreparerTestSupport memoryLoaders(List<MemoryLoader> value) {
        this.memoryLoaders = value;
        return this;
    }

    public RequestPreparerTestSupport sessionDraftStore(SessionDraftStore value) {
        this.sessionDraftStore = value;
        return this;
    }

    public RequestPreparerTestSupport sessionDraftImageStore(SessionDraftImageStore value) {
        this.sessionDraftImageStore = value;
        return this;
    }

    public RequestPreparerTestSupport chatInputSchemaFormatter(ChatInputSchemaFormatter value) {
        this.chatInputSchemaFormatter = value;
        return this;
    }

    public RequestPreparerTestSupport executorPermissionResolver(ExecutorPermissionResolver value) {
        this.executorPermissionResolver = value;
        return this;
    }

    public RequestPreparerTestSupport acpPeerRegistryService(AcpPeerRegistryService value) {
        this.acpPeerRegistryService = value;
        return this;
    }

    /**
     * 装配被测对象。
     *
     * <p>这是整个测试源码树里<b>唯一</b>一处按位置传参的地方：字段顺序若变化，
     * 参数类型不匹配会在这里编译失败；同类型相邻字段被换序则依赖
     * {@code RequestPreparerConstructionRatchetTest} 与本注释逐位标注。</p>
     *
     * @return 已装配的 RequestPreparer
     */
    public RequestPreparer build() {
        ChatDocumentResolver resolvedDocResolver = this.chatDocumentResolver != null
                ? this.chatDocumentResolver
                : ChatDocumentResolverFixtures.resolver(this.sessionAttachments, mock(DocumentExtractorRegistry.class),
                        this.chatInputRules);
        return new RequestPreparer(
                sessionService,              // 1  sessionService
                sessionRepository,           // 2  sessionRepository
                workspaceService,            // 3  workspaceService
                modelService,                // 4  modelService
                workspaceConverter,          // 5  workspaceConverter
                settingsProvider,            // 6  settingsProvider   ← 曾经被传成 null 的那个
                toolListProcessor,           // 7  toolListProcessor
                compactionProperties,        // 8  compactionProperties
                transcriptService,           // 9  transcriptService
                modelContextService,         // 10 modelContextService
                chatTurnService,             // 11 chatTurnService
                activeGoalQuery,             // 12 activeGoalQuery
                agentService,                // 13 agentService
                mcpService,                  // 14 mcpService
                skillRootResolver,           // 16 skillRootResolver
                requiredSkillPreloader,      // 17 requiredSkillPreloader
                chatImageResolver,           // 18 chatImageResolver
                resolvedDocResolver,         // 19 chatDocumentResolver
                chatInputRules,              // 20 chatInputRules
                rootPromptComposer,         // 21 rootPromptComposer
                personalizationRepository,   // 22 personalizationRepository
                runtimeConfigurations,       // 23 runtimeConfigurations
                memoryLoaders,               // 24 memoryLoaders
                sessionDraftStore,           // 25 sessionDraftStore
                sessionDraftImageStore,      // 26 sessionDraftImageStore
                sessionAttachments,          // 27 sessionAttachments
                sessionAutoNamer,            // 28 sessionAutoNamer
                formatter(),                 // 29 chatInputSchemaFormatter
                executorPermissionResolver != null
                        ? executorPermissionResolver
                        : new ExecutorPermissionResolver(agentService, teamService), // 30 executorPermissionResolver
                new RootAgentPreparationRouter(List.of(
                        new LocalRootAgentPreparationStrategy(modelService, agentService, mcpService, runtimeConfigurations),
                        new ExternalRootAgentPreparationStrategy(acpPeerRegistryService)))); // 31 preparationRouter
    }

    /** 默认格式化器：与生产同构的策略集，归档器共用这一份附件/草稿图存储。 */
    private ChatInputSchemaFormatter formatter() {
        if (chatInputSchemaFormatter != null) {
            return chatInputSchemaFormatter;
        }
        SchemaImageArchiver archiver = new SchemaImageArchiver(sessionAttachments, sessionDraftImageStore);
        return new ChatInputSchemaFormatter(List.of(new CodeReviewFormatterStrategy(),
                new ImageReviewFormatterStrategy(archiver)), new ChatInputRules(200_000));
    }
}
