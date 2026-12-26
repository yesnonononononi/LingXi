package com.summit.lx.workflow.application.chat;

import cn.hutool.core.util.IdUtil;
import com.summit.core.agent.*;
import com.summit.core.conf.McpConfig;
import com.summit.core.conf.SkillConfig;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.message.ContextSectionKind;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.conversation.message.content.ImageContent;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.runtime.conversation.ContextDynamicAssembler;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.execution.application.service.RuntimeConfigurationService;
import com.summit.lx.mcp.application.service.McpService;
import com.summit.lx.model.application.config.CompactionProperties;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelRetrySettings;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.model.domain.ModelNoFoundException;
import com.summit.lx.personalization.application.convert.PersonalizationConvert;
import com.summit.lx.personalization.application.vo.PersonalizationVO;
import com.summit.lx.personalization.domain.repository.PersonalizationRepository;
import com.summit.lx.session.application.convert.TranscriptRecordAssembler;
import com.summit.lx.session.application.convert.UserImageViewAssembler;
import com.summit.lx.session.application.port.SessionAttachmentStore;
import com.summit.lx.session.application.port.SessionDraftImageStore;
import com.summit.lx.session.application.port.SessionDraftStore;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.session.domain.model.ChatInputSchema;
import com.summit.lx.session.domain.model.ImageReviewSchema;
import com.summit.lx.session.domain.model.MessageAttachment;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionExecutionBinding;
import com.summit.lx.session.domain.model.SessionNameRules;
import com.summit.lx.session.domain.model.SkillSchema;
import com.summit.lx.skill.application.service.RequiredSkillPreloader;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.AccessDeniedException;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.local.LocalInstance;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import com.summit.lx.shared.model.WorkspaceType;
import com.summit.lx.shared.utils.UploadRules;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.shared.vo.WorkspaceVO;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.tools.application.service.OrchestrationRole;
import com.summit.lx.tools.application.service.ToolListProcessor;
import com.summit.lx.tools.application.service.ToolProcessingContext;
import com.summit.lx.turn.application.port.ActiveGoalQuery;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.turn.domain.model.TurnAcceptSnapshot;
import com.summit.lx.turn.domain.model.TurnModelSnapshot;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.chat.schema.formatter.ChatInputSchemaFormatter;
import com.summit.lx.workflow.application.image.ModelImageEncoder;
import com.summit.lx.workflow.domain.pending.model.PendingTask;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.policy.SkillRootResolver;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.lx.workspace.application.service.WorkspaceService;
import jakarta.annotation.Nullable;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/**
 * 聊天请求准备器：把一次 {@link ChatCommand} 解析成可直接执行的 {@link RuntimeContext}。
 *
 * <p><b>身份显式流动（HC-1）</b>：本类不读任何 ThreadLocal 身份；执行身份在 prepare 末尾
 * 固化为 {@link ExecutionContext}，随 RuntimeContext / attributes 显式下行，
 * 在异步线程与子 Agent 线程上同样有效。</p>
 *
 * <p><b>档位与模型缺省</b>：本地单实例下统一取自 {@link SettingsProvider}（user_configs 单例行），
 * 不再有「当前用户的配置」这一维度。Agent 绑定与模型回落在本类内完成（team → 指挥者；
 * 单 Agent → 显式请求或会话覆写；未指定执行体即内置默认智能体；model：协作模式强制指挥者预设，
 * 单 Agent 直聊由其预设驱动且硬校验），编排器拿到的是已生效的上下文。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RequestPreparer {

    private final SessionService sessionService;
    private final SessionRepository sessionRepository;
    private final WorkspaceService workspaceService;
    private final ModelService modelService;
    private final WorkspaceConverter workspaceConverter;
    private final SettingsProvider settingsProvider;
    private final ToolListProcessor toolListProcessor;
    /** 压缩阈值与摘要尝试次数的真源：改档位只改输入预算，它们不变。 */
    private final CompactionProperties compactionProperties;
    private final ConversationTranscriptService transcriptService;
    private final ModelContextService modelContextService;
    private final ChatTurnService chatTurnService;
    /** 受理轮次时读会话当前目标（只取 ID，不把目标服务拖进本类）。 */
    private final ActiveGoalQuery activeGoalQuery;
    private final AgentService agentService;
    private final TeamService teamService;
    private final McpService mcpService;
    /** Skill 根目录（框架按它渲染 Skill 提示词、read_skill 也按它做越界校验）。 */
    private final SkillRootResolver skillRootResolver;
    /** 智能体预置技能 → 本轮 {@code SKILL_BODY} 动态段的正文块。 */
    private final RequiredSkillPreloader requiredSkillPreloader;
    private final ChatImageResolver chatImageResolver;
    private final ChatDocumentResolver chatDocumentResolver;
    /** 输入长度上限的唯一来源（新消息与重发共用同一个拦截点）。 */
    private final ChatInputRules chatInputRules;

    private final BusinessSystemPromptBuilder systemPromptBuilder;
    private final PersonalizationRepository personalizationRepository;
    private final RuntimeConfigurationService runtimeConfigurations;
    /** 记忆正文来源，按 {@code @Order} 拼接（公约在前、目录在后）；与子 Agent 共用同一入口。 */
    private final List<MemoryLoader> memoryLoaders;
    /** 草稿文件：首条消息把会话转正之后，草稿文件不再有任何读者，提交后删掉。 */
    private final SessionDraftStore sessionDraftStore;
    /** 草稿图片：图片字节已经随用户消息落库，提交后整目录删。 */
    private final SessionDraftImageStore sessionDraftImages;
    /** 会话统一附件存储：图片与文件附件原件均随会话保留，供前端展示、默认打开及重发复用。 */
    private final SessionAttachmentStore sessionAttachments;
    /** 首条消息受理后的模型命名：异步、失败降级，与受理事务无关。 */
    private final SessionAutoNamer sessionAutoNamer;
    /** 输入 Schema 的统一格式化入口：把代码评论与图片评论翻译成模型文本与有序图片。 */
    private final ChatInputSchemaFormatter chatInputSchemaFormatter;
    /** 外部标准 ACP Agent 登记册：存在已启用的外部节点时向根会话开放 call_sub_agent。 */
    private final AcpPeerRegistryService acpPeerRegistryService;
    /** 执行体身份与真实权限档位的共享解析器（与计划获批解禁共用同一份判据）。 */
    private final ExecutorPermissionResolver executorPermissionResolver;

    /** {@code /plan} 轮次仅追加到模型消息的规划指引，不改写用户展示原文与 systemPrompt。 */
    private static final String PLAN_ROUND_GUIDANCE = """
            
            ---
            [规划模式指引]
            本次请求由 `/plan` 发起：计划获批前按只读访问档位执行。请按以下要求工作：
            1. 先充分阅读相关代码并调研现状，不要在未读代码前拍脑袋出方案。
            2. 阻塞方案设计的前置疑问，先调用 `require_choice` 向用户澄清。
            3. 方案成型后必须调用 `create_plan` 提交计划书审批，不要只在回复正文里贴计划。
            4. 方案中尚有需要用户拍板的实现分支时，把问题与候选项放进 `create_plan` 的 `decisions` 字段。
            5. 计划获批后以批准结论为准直接进入实施，不要再次调用 `create_plan`。""";

    /**
     * 解析本轮生效的模型：显式 modelId → 单例设置 {@code user_configs.model_id} → 无则报错。
     *
     * <p>应用级模型配置已从框架下线（不再有 {@code chatModelConfig} 这类 bean），
     * 业务侧也就没有可回落的 YAML 分支。</p>
     */
    private RuntimeModel rootModel(Long modelId, SettingsView settings) {
        Long selected = modelId != null ? modelId : settings == null ? null : settings.modelId();
        if (selected == null) {
            throw new ClientException("未配置可用的模型连接");
        }
        RuntimeModel model = modelService.resolveRuntimeConfig(selected, settings);
        model.requireChatModel();
        return model;
    }

    /** Agent 上声明的思考强度（预设或自定义强度）；没有 Agent 身份或它没声明时为 {@code null}，沿用全局设置。 */
    private String agentReasoningEffort(Long agentId) {
        if (agentId == null) return null;
        AgentVO agent = agentService.findById(agentId).getData();
        return agent == null ? null : agent.getReasoningEffort();
    }

    /**
     * 目标判定闸门：有进行中目标的会话，每轮收尾都要由旁路模型裁判判定是否达成。
     *
     * <p><b>为什么在受理前拒</b>：判据与只读裁判同源（{@code settings.bypass().modelId()}），
     * 目标判定不回落主对话模型，缺旁路模型就没有裁判。放行只会得到「受理成功、每轮收尾挂起」，
     * 用户白发一条消息还看不懂原因；提前拒掉才能说清缺什么以及怎么恢复。</p>
     */
    private static void requireGoalJudgeModel(SettingsView settings) {
        if (settings != null && settings.bypass().modelId() != null) {
            return;
        }
        throw new ClientException("该会话有进行中的目标，但未配置旁路模型：目标判定只认旁路模型，"
                + "请先在设置中配置旁路模型，或撤销该会话目标后再发送");
    }

    /**
     * 解析一次聊天请求：会话（必要时新建）、工作空间、档位、模型、执行身份与模型上下文。
     *
     * <p><b>本方法不写任何「请求已被接受」的消息副作用</b>（2026-09-30 改造）：用户消息只在
     * {@link #commitUserMessage(RuntimeContext)} 里落库，由调用方在取得会话运行资格之后调用。
     * 否则并发请求会在被单飞校验拒绝之前先把用户消息写进历史，留下「有提问、无执行、无错误」的孤行。</p>
     *
     * <p>执行身份（{@code executionId}）在本方法内生成并固化进 {@link RuntimeContext}，
     * 后续 {@link #buildRequest} 直接复用，不再另生成。</p>
     */
    public RuntimeContext prepare(ChatCommand command) {
        return resolve(command, new ResolveSpec(null, null, null, ExecutionOverrides.NONE, null));
    }

    /**
     * 外部预占执行标识的准备入口：受理方先在 {@code control:} 闸门内生成并登记执行标识，
     * 出闸门后再解析上下文。
     *
     * <p><b>为什么要外部传入</b>：登记运行资格需要 executionId，而解析上下文本身很重
     * （会话、模型、工具、记忆、系统提示词）。在解析内部生成执行标识等于把整段解析塞进闸门，
     * 用户点停止时只能排队等它跑完。执行标识是纯生成、无外部依赖，可以前置到闸门外。</p>
     *
     * @param executionId 已预占的执行标识；为空则按原逻辑自行生成
     */
    public RuntimeContext prepare(ChatCommand command, String executionId) {
        return resolve(command, new ResolveSpec(null, null, null, ExecutionOverrides.NONE, executionId));
    }

    /**
     * 定时任务专用准备入口：使用任务自己的独立权限档位与无沙箱工作区口径，
     * 并注入无人值守标记以禁用交互工具与人工审批挂起。
     */
    public RuntimeContext prepareForScheduled(ChatCommand command, List<Image> images,
                                              ExecutionOverrides overrides, String executionId) {
        throwIf(command == null || command.sessionId() == null, "定时任务必须指定独立会话");
        return resolve(command, new ResolveSpec(null, images, null, overrides, executionId));
    }

    /**
     * 重发准备：与 {@link #prepare} 同一条解析链路，只是模型上下文、附件与快照由重发目标给定。
     *
     * <p>重发要复现「目标轮次当时看到的上下文」，而会话当前上下文里还带着即将被回滚掉的尾部。
     * 会话必须已存在 —— 重发是对一条历史提问的重做，不建会话。</p>
     *
     * <p><b>附件只走会话附件标识一条通道</b>：保留的原附件按原序在前，本次新上传的按上传序在后；
     * 图片与 Office 文档 / 纯文本同在一份序列里 —— 各自怎么进模型（图片进图片位、文档抽正文、
     * PDF 出索引卡）由 {@code buildUserMessageWithAttachments} 按类别统一分派，这里不再有第二条图片通道。</p>
     *
     * <p><b>额度先算后存</b>：图片张数（含原提问留下的评论图）、文档数量与单文件体积在落盘前判完 ——
     * 先存后判会让一次被拒的重发在会话附件目录里留下一批无主文件。</p>
     *
     * <p><b>系统提示词与记忆段也来自那一刻的快照</b>：这两段逐字进前缀缓存，若按「现在」重建，
     * 旧历史里的动态上下文块与新的记忆段对不上，缓存从该点整段作废 —— 那正是「重发一次、
     * 上下文全价重算」的来源。代价是重发期间改过的 Agent 人设不生效，这与「复现当时」一致。</p>
     *
     * @return 上下文与本次新落盘的附件标识；受理没走成时由调用方按后者回收字节
     */
    public PreparedResend prepareForResend(ResendCommand command, ResendTargetResolver.ResendTarget target) {
        throwIf(command == null || command.sessionId() == null, "重发必须指定会话");
        throwIf(target == null, "重发缺少目标轮次");
        throwIf(target.resendSnapshot() == null, "重发缺少目标轮次的上下文快照");
        long sessionId = command.sessionId();
        List<UploadedAttachment> uploads = readUploads(command.attachments());
        checkAttachmentBudgets(target, uploads);
        List<String> storedAttachmentIds = storeAttachments(sessionId, uploads);

        List<String> attachmentIds = new ArrayList<>(target.keptAttachmentIds());
        attachmentIds.addAll(storedAttachmentIds);

        // 重发只复现那条提问本身：/plan 是不落库的单轮指令，重发按普通轮次走。
        ChatCommand effective = new ChatCommand(command.input(),
                new ChatCommand.Target(sessionId, null, null, command.messageId()), false,
                ChatCommand.Attachments.of(List.of(), List.of(), attachmentIds), target.inputSchemas(), null);
        try {
            return new PreparedResend(resolve(effective, new ResolveSpec(target.baseline(), null,
                    target.resendSnapshot(), ExecutionOverrides.NONE, null)), storedAttachmentIds);
        } catch (RuntimeException | LinkageError failure) {
            // 解析没走完（超限、提取失败、模型不识图…）：这批字节只属于这一次请求，留着就是无主文件。
            discardAttachments(sessionId, storedAttachmentIds);
            throw failure;
        }
    }

    /** 新上传附件的分类与逐个体积校验；类别只由 {@link UploadRules} 的白名单判定，请求不声明类型。 */
    private List<UploadedAttachment> readUploads(List<MultipartFile> files) {
        List<UploadedAttachment> uploads = new ArrayList<>(files.size());
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) {
                continue;
            }
            UploadRules.ResolvedAttachmentType type =
                    UploadRules.requireSupportedAttachment(file.getOriginalFilename(), file.getContentType());
            byte[] data = bytesOf(file);
            if (type.kind() == UploadRules.AttachmentKind.IMAGE) {
                UploadRules.ensureImageSize(data.length);
            } else {
                UploadRules.ensureDocumentSize(data.length);
            }
            uploads.add(new UploadedAttachment(file.getOriginalFilename(), type, data));
        }
        return uploads;
    }

    private static byte[] bytesOf(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException failure) {
            throw new ClientException("读取上传附件失败");
        }
    }

    /** 合计额度：保留的原附件 + 新上传 + 原提问留下的评论图共用图片张数上限，文档另算。 */
    private static void checkAttachmentBudgets(ResendTargetResolver.ResendTarget target,
                                               List<UploadedAttachment> uploads) {
        long keptImages = target.keptAttachments().stream().filter(MessageAttachment::isImage).count();
        long keptDocuments = target.keptAttachments().size() - keptImages;
        int newImages = (int) uploads.stream().filter(UploadedAttachment::isImage).count();
        int newDocuments = uploads.size() - newImages;
        UploadRules.ensureImageCount((int) keptImages + newImages
                + PendingTask.schemaImageCount(target.inputSchemas()));
        UploadRules.ensureDocumentCount((int) keptDocuments + newDocuments);
    }

    /** 落盘新附件；中途失败立刻回收已写的那几个，不给调用方留下「拿到异常还欠着文件」的局面。 */
    private List<String> storeAttachments(long sessionId, List<UploadedAttachment> uploads) {
        List<String> storedIds = new ArrayList<>(uploads.size());
        try {
            for (UploadedAttachment upload : uploads) {
                storedIds.add(sessionAttachments.store(sessionId, upload.type(), upload.name(), upload.data()).id());
            }
            return storedIds;
        } catch (RuntimeException | LinkageError failure) {
            discardAttachments(sessionId, storedIds);
            throw failure;
        }
    }

    /** 丢弃本次新落盘的附件：受理事务没有提交时，这批字节没有任何读者。 */
    public void discardAttachments(long sessionId, List<String> attachmentIds) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        sessionAttachments.delete(sessionId, attachmentIds);
    }

    /** 一次重发准备的结果：已解析的上下文，以及本次新落盘、还没随受理事务提交的附件标识。 */
    public record PreparedResend(RuntimeContext context, List<String> storedAttachmentIds) {

        public PreparedResend {
            storedAttachmentIds = storedAttachmentIds == null ? List.of() : List.copyOf(storedAttachmentIds);
        }
    }

    /** 已分类、已校验体积、尚未落盘的新上传附件。 */
    private record UploadedAttachment(String name, UploadRules.ResolvedAttachmentType type, byte[] data) {

        boolean isImage() {
            return type.kind() == UploadRules.AttachmentKind.IMAGE;
        }
    }

    private record ResolveSpec(List<Message> baseline, List<Image> images, ResendSnapshot resendSnapshot,
                               ExecutionOverrides overrides, String executionId) {
    }

    private RuntimeContext resolve(ChatCommand command, ResolveSpec specInput) {
        List<Message> baseline = specInput.baseline();
        List<Image> images = specInput.images();
        ResendSnapshot resendSnapshot = specInput.resendSnapshot();
        ExecutionOverrides overrides = specInput.overrides() == null ? ExecutionOverrides.NONE : specInput.overrides();
        String executionId = specInput.executionId();
        boolean hasDocuments = command != null && command.hasDocumentAttachments();
        boolean hasImages = (images != null && !images.isEmpty())
                || (command != null && (!command.draftImageIds().isEmpty() || !command.imageUrl().isEmpty()));
        boolean hasSchemas = command != null && !command.inputSchemas().isEmpty();
        throwIf(command == null || ((command.input() == null || command.input().isBlank())
                && !hasDocuments && !hasImages && !hasSchemas),
                "聊天内容不能为空");
        // 新消息受理与重发都经过这里，长度校验只此一处。
        chatInputRules.check(command.input());

        // 单例设置：模型缺省的唯一来源；查询失败按无设置处理（各项走各自缺省）。
        SettingsView settings = settingsProvider.current().orElse(null);

        // 会话自带 workspaceId / teamId：workspaceId 创建后不可变（改写会把会话引到另一个宿主机目录），
        // teamId 可变但只经 PUT /session/{id}/execution-binding 变更 —— 两条路径都只读取，聊天请求不回写。
        SessionVO session = requireSession(command.sessionId());

        // 执行绑定一次性解析：身份（团队指挥者 > 会话执行体 > 默认智能体）与档位（任务覆写 > 执行体的权限档位；/plan 轮次收口为只读访问）。
        ResolvedBinding binding = resolveBinding(session, overrides, command.plan());
        Long effectiveTeamId = session == null ? null : session.getTeamId();
        AgentVO executor = binding.agentId() == null ? null : agentService.findById(binding.agentId()).getData();
        boolean externalRoot = executor != null && executor.isExternal();
        AcpPeer externalPeer = null;
        if (externalRoot) {
            throwIf(effectiveTeamId != null, "外部智能体暂不支持作为团队指挥者执行");
            throwIf(command.plan(), "外部智能体暂不支持 /plan 规划模式");
            throwIf(resendSnapshot != null, "外部智能体会话暂不支持编辑重发");
            throwIf(overrides.unattended(), "外部智能体暂不支持无人值守任务");
            throwIf(acpPeerRegistryService == null, "外部 ACP 服务未就绪");
            externalPeer = acpPeerRegistryService.requireDelegatable(executor.getExternalPeerKey());
        }

        // 绑定执行身份并回落模型：外部智能体不由本地基座模型驱动，跳过本地模型解析。
        ChatCommand effective = externalRoot
                ? command
                : effectiveCommand(command, session, settings, binding, effectiveTeamId);

        String cwd;
        if (session == null) {
            // 唯一允许建立会话的时机：会话还不存在，此刻由请求指定工作目录。
            Result<SessionVO> ensureRes = sessionService.ensureDraft(effective.input(), effective.cwd(),
                    SessionExecutionBinding.empty());
            session = ensureRes.getData();
            if (session == null)
                throw new ClientException(Objects.toString(ensureRes.getErrMsg(), "会话初始化失败"));
            cwd = session.getCwd();
        } else {
            // 已有会话一律以库中记录为准，忽略请求带来的 cwd。
            cwd = session.getCwd();
        }

        // 有进行中目标的会话不许在缺旁路模型时受理：目标判定只在旁路模型上跑，缺它必然每轮挂起。
        if (activeGoalQuery.findActiveGoalId(session.getId()) != null) {
            requireGoalJudgeModel(settings);
        }

        // 运行类型优先采用执行覆写（如定时任务绕开沙箱走 LOCAL）；无工作目录时无可执行目录。
        boolean hasCwd = cwd != null && !cwd.isBlank();
        WorkspaceType workspaceType = !hasCwd
                ? WorkspaceType.NONE
                : (overrides.workspaceType() != null ? overrides.workspaceType() : workspaceConverter.resolveType());
        // 档位已在 resolveBinding 里算完（任务覆写 > 执行体的权限档位，/plan 轮次收口为只读访问），这里只取结果。
        AgentPermissionMode permissionMode = binding.permissionMode();
        WorkspaceSpec spec = workspaceConverter.toSpec(cwd, workspaceType);

        // 模型上下文是可变的、也可能已被压缩；查不到上下文即视为新会话。
        // 只有展示用的 transcript 是只追加的，它任何时候都不会回喂给模型。
        Long preparedSessionId = session.getId();
        // 用户消息在会话确定之后才构造：草稿图片按 sessionId 组织，会话还不存在时无从解析。
        BuiltUserMessage built = buildUserMessageWithAttachments(effective, images, preparedSessionId);
        UserMessageEntity modelUserMessage = built.modelEntity();
        // 模型连接与识图声明只解析一次：外部智能体跳过本地模型与本地识图校验（图片能力由 ACP 握手协商校验）。
        RuntimeContext.RunProfile.ModelBinding modelBinding;
        if (externalRoot) {
            modelBinding = new RuntimeContext.RunProfile.ModelBinding(null, true);
        } else {
            RuntimeModel runtimeModel = rootModel(effective.modelId(), settings);
            // Agent 声明的思考强度随请求透传（请求值压过模型配置里的全局设置），不进冻结的模型配置修订。
            String reasoningEffort = agentReasoningEffort(binding.agentId());
            requireVisionForImages(runtimeModel.vision(), modelUserMessage);
            modelBinding = new RuntimeContext.RunProfile.ModelBinding(runtimeModel.textConfig(), runtimeModel.vision(),
                    runtimeModel.headerTemplates(), reasoningEffort);
        }
        // 重发：基线来自目标轮次的历史快照；常规请求：基线来自当前模型上下文。
        List<Message> messageList = baseline != null
                ? new ArrayList<>(baseline)
                : modelContextService.find(preparedSessionId).map(ArrayList::new).orElseGet(ArrayList::new);
        messageList.add(modelUserMessage);

        // 执行身份在 prepare 内就固化（而不是等 buildRequest）：
        // 这样「用户消息落库」与「执行记录」从第一刻起共享同一个 executionId，
        // 历史接口才能按它把这一轮的消息与统计装配到一起。
        // 受理方已预占时沿用它的标识 —— 那是运行资格登记用的同一个值，不能另生成。
        String resolvedExecutionId = executionId == null || executionId.isBlank()
                ? String.valueOf(IdUtil.getSnowflakeNextId())
                : executionId;
        ExecutionContext executionContext = ExecutionContext.root(
                preparedSessionId, resolvedExecutionId, cwd, effective.modelId(), permissionMode);

        return new RuntimeContext(
                executionContext,
                // （子代理委派赖以解析的 lingxi.team_id 因此在新执行快照中不缺）；
                // 执行身份已在 resolveBinding 里定下：未指定执行体就是内置默认智能体。
                new RuntimeContext.AgentSelection(binding.agentId(), effectiveTeamId, externalPeer),
                RuntimeContext.SessionBinding.beforeAdmission(session, spec),
                // 模型连接与识图声明来自同一份配置快照；意图与调度各自成组。
                new RuntimeContext.RunProfile(
                        modelBinding,
                        new RuntimeContext.RunProfile.IntentProfile(permissionMode, effective.plan()),
                        new RuntimeContext.RunProfile.ScheduleBinding(overrides.unattended(), overrides.scheduledTaskId())),
                // 用户消息此刻**还没有落库**：调用方先取运行资格，再调 commitUserMessage。
                new RuntimeContext.ContextPayload(messageList, modelUserMessage, resendSnapshot,
                        new RuntimeContext.ContextPayload.CommitArtifacts(
                                built.displayEntity(), built.attachments(), draftImageIds(effective),
                                built.inputSchemas()))
        );
    }

    /**
     * 本轮要清理的草稿图片标识：请求自带的草稿图，加上输入 Schema 里引用的草稿图。
     *
     * <p>评论图在格式化时已归档成会话附件，草稿目录里的原文件不再有用；不把它们算进来，
     * 残留文件会一直占着本会话的上传张数额度。</p>
     */
    private static List<String> draftImageIds(ChatCommand command) {
        List<String> ids = new ArrayList<>(command.draftImageIds());
        for (ChatInputSchema schema : command.inputSchemas()) {
            if (schema instanceof ImageReviewSchema review) {
                collectDraftImageId(ids, review.primaryImage());
                review.items().forEach(item -> collectDraftImageId(ids, item.cropImage()));
            }
        }
        return ids.stream()
                .filter(id -> id != null && !id.isBlank())
                .toList();
    }

    /** 只收仍指向草稿目录的引用：已归档的引用（重发与排队派发）没有草稿图要清。 */
    private static void collectDraftImageId(List<String> ids, ImageReviewSchema.ImageRef ref) {
        if (ref != null && ref.draftImageId() != null) {
            ids.add(ref.draftImageId());
        }
    }

    /**
     * 把本轮用户消息写入 append-only transcript，并返回新建的业务轮次 ID。
     *
     * <p><b>为什么必须与 {@link #prepare} 分开：</b>「同一会话单飞」的运行资格校验必须先解析出
     * 会话（而解析就是 prepare 的职责），但校验本身可能失败。若在 prepare 里顺手写用户消息，
     * 就会出现「消息已经入库、执行却被拒绝」——用户看到自己发出去的话永远没有回复，
     * 也没有任何错误提示。因此约定：<b>prepare 只解析，调用方拿到运行资格后再调本方法</b>。</p>
     *
     * <p><b>执行行不在这里登记</b>：执行行由框架在受理事务内创建（见
     * {@code PreparedChatExecutor#admit}）—— 那一步需要编排器解析人设与工具清单，
     * 放在本类会构成 {@code RequestPreparer ↔ 编排器} 的循环依赖。</p>
     */
    @Transactional
    public Long commitUserMessage(RuntimeContext context) {
        return commitUserMessage(context, null, null);
    }

    /**
     * 带命令身份的提交：命令 ID 与请求摘要随轮次同事务落库。
     *
     * <p><b>为什么必须同事务</b>：命令身份是幂等判定的唯一依据。若轮次先落库、命令身份后补，
     * 两者之间进程崩溃会留下一条「没有 commandId 的已受理轮次」—— 重试查不回它，
     * 同一命令会被受理第二次，用户看到两条一样的提问。</p>
     *
     * <p>本方法须被受理事务包裹（{@code admit} 上的 {@code @Transactional}）：轮次与用户消息
     * 要么一起可见、要么都不可见，且与执行行同为一个事务。事务内不做任何模型调用。</p>
     *
     * @param commandId     命令受理身份；为 {@code null} 时与 {@link #commitUserMessage(RuntimeContext)} 完全等价
     * @param commandDigest 请求摘要
     */
    @Transactional
    public Long commitUserMessage(RuntimeContext context, String commandId, String commandDigest) {
        if (context == null || context.pendingUserMessage() == null) {
            return context == null ? null : context.turnId();
        }
        ExecutionContext executionContext = context.executionContext();
        Long executionId = ExecutionIdentity.numericOrNull(executionContext.executionId());
        if (executionId == null) {
            throw new IllegalStateException(
                    "缺少可落库的 executionId：执行身份必须在 prepare 阶段固化为雪花 ID");
        }

        TextModelConfig modelConfig = context.modelConfig();
        // 轮次行记本轮生效强度：Agent 声明压过模型配置上的全局设置，两者都没有就留空。
        String declaredEffort = context.profile().model().reasoningEffort();
        String reasoningEffort = declaredEffort != null ? declaredEffort
                : modelConfig == null ? null : modelConfig.getReasoningEffort();
        // 外部智能体按远端默认模型留痕；本地执行保持原有模型名口径。
        TurnModelSnapshot model = context.isExternal()
                ? TurnModelSnapshot.of(context.externalPeer().effectiveDefaultModel(), null, null)
                : (modelConfig == null
                        ? TurnModelSnapshot.of(null, null, null)
                        : TurnModelSnapshot.of(modelConfig.getModelName(), null, reasoningEffort));

        long rootSessionId = executionContext.sessionId();
        // 目标在受理这一刻定死：之后目标被重设，不影响这条消息的历史归属。
        TurnAcceptSnapshot snapshot = new TurnAcceptSnapshot(model,
                activeGoalQuery.findActiveGoalId(rootSessionId));
        long turnId = chatTurnService.acceptTurn(rootSessionId, rootSessionId, null, executionId,
                snapshot, commandId, commandDigest);

        transcriptService.appendUser(executionContext.sessionId(), rootSessionId, turnId,
                context.displayUserMessage(),
                new TranscriptRecordAssembler.UserMessagePayload(context.userAttachments(),
                        context.inputSchemas()));

        // 首条消息落库＝草稿转正：改名 + 清 draft_key，与轮次同事务。
        promoteDraftIfNeeded(executionContext.sessionId(), context.displayUserMessage(), context.userAttachments());
        // 草稿图片字节已经进了这条用户消息，事务提交后清理临时目录；会话文件附件保留在盘上供点击打开。
        if (!context.draftImageIds().isEmpty()) {
            deleteDraftImagesAfterCommit(executionContext.sessionId());
        }
        return turnId;
    }

    /**
     * 把草稿会话转正：清掉草稿键，能起名时顺手用首条提问起名，并删掉草稿文件。
     *
     * <p><b>为什么在 commitUserMessage 而不是 prepare</b>：prepare 只解析，之后还可能被「同一会话
     * 单飞」的运行资格校验否掉；在 prepare 改名会让一次被拒绝的请求改掉会话名。</p>
     *
     * <p><b>「清标记」与「改名」是两个独立条件</b>：首条消息一落库，会话就必须转正（draft_key 置 NULL），
     * 否则同一工作空间的草稿键被永久占住 —— 用户再点「新会话」会拿回这条已经聊过的会话。
     * 改名才是要看条件的部分：用户手动改过名（{@code name_auto = FALSE}）时保留现有名字，只清标记；
     * 纯图片提问按张数命名（{@link SessionNameRules#toName(String, int)}），否则侧栏会攒出一堆同名的
     * 「新会话」，用户分不清哪条是哪条。</p>
     *
     * <p><b>这里写的是兜底名</b>：先在事务内写下立即可读的截断名，旁路模型的命名在提交后异步覆盖
     * （见 {@link SessionAutoNamer}），旁路未启用或失败就继续用它。</p>
     *
     * <p><b>为什么天然幂等</b>：判据是库里的 {@code draft_key} 是否为空。首条消息之后它已是 NULL，
     * 重发与后续轮次在第一行就返回。</p>
     */
    private void promoteDraftIfNeeded(Long sessionId, UserMessageEntity displayUserMessage,
                                      List<MessageAttachment> userAttachments) {
        if (sessionId == null) {
            return;
        }
        Optional<Session> stored = sessionRepository.findById(sessionId);
        if (stored.isEmpty()) {
            return;
        }
        Session session = stored.get();
        if (session.getDraftKey() == null) {
            // 已经转正：重发、后续轮次、以及并发的第二笔受理都在这里跳出。
            return;
        }
        String text = displayUserMessage == null || displayUserMessage.text() == null
                ? "" : displayUserMessage.text();
        int imageCount = (userAttachments == null ? 0 : (int) userAttachments.stream()
                .filter(MessageAttachment::isImage)
                .count())
                + UserImageViewAssembler.resolveImages(displayUserMessage).size();
        List<String> attachmentNames = userAttachments == null ? List.of() : userAttachments.stream()
                .filter(attachment -> !attachment.isImage())
                .map(MessageAttachment::name)
                .toList();
        if (session.isNameAuto() && SessionNameRules.canName(text, imageCount, attachmentNames.size())) {
            // 名字还归系统所有且有内容可用：改名 + 清标记一条语句完成。
            sessionRepository.promoteDraft(sessionId, SessionNameRules.toName(text, imageCount, attachmentNames));
            // 截断名先落库（侧栏立刻可读），模型命名在事务提交后异步覆盖它。
            scheduleAutoNaming(sessionId, text);
        } else {
            // 用户改过名，或确实没有任何内容：只清标记，名字保持原样。
            sessionRepository.releaseDraftKey(sessionId);
        }
        deleteDraftFileAfterCommit(sessionId);
    }

    /**
     * 自动命名挂在事务提交之后：受理被否（事务回滚）时不该为一次没有落库的提问消耗模型请求。
     *
     * <p>模型调用本身在 {@link SessionAutoNamer} 的虚拟线程上跑，这里只做提交排队，不阻塞受理。</p>
     */
    private void scheduleAutoNaming(Long sessionId, String text) {
        if (sessionId == null || text == null || text.isBlank()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            sessionAutoNamer.schedule(sessionId, text);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sessionAutoNamer.schedule(sessionId, text);
            }
        });
    }

    /** 草稿文件跟着事务结果收尾：事务回滚时它还该留着（用户那口输入并没有被受理）。 */
    private void deleteDraftFileAfterCommit(Long sessionId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            sessionDraftStore.delete(List.of(sessionId));
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sessionDraftStore.delete(List.of(sessionId));
            }
        });
    }

    /** 草稿图片跟着事务结果收尾：事务回滚时它们还得留着（用户那几张图并没有被受理）。 */
    private void deleteDraftImagesAfterCommit(Long sessionId) {
        if (sessionId == null) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            sessionDraftImages.deleteSession(sessionId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sessionDraftImages.deleteSession(sessionId);
            }
        });
    }

    /**
     * 绑定有效 Agent 并回落模型：
     * <ul>
     *   <li>协作模式（会话绑定了团队）：会话与执行都挂在指挥者名下，与首轮行为一致。
     *       入参是会话的团队绑定——聊天请求已不携带 teamId，因此「二次进入团队会话」
     *       必然走同一条指挥者回落链路。<b>模型强制指挥者预设</b>（agent 驱动，显式 modelId
     *       不参与）：否则指挥者的预设模型在协作链路上没有任何消费点（成员子执行各用各的预设、
     *       指挥者不能委派给自己），字段悬空误导用户；成员子执行仍各用各的预设
     *       （{@code SubAgentRequestFactory#resolveChildModel}）；</li>
     *   <li>单 Agent（含未指定时的内置默认智能体）：会话级模型覆写优先，其次按 Agent 记录解析。
     *       Agent 驱动的预设是硬约束：Agent 不存在、绑定的模型已被删除、既未绑定模型也未显式
     *       跟随默认模型都直接报错，不回落单例设置 —— 静默回落只会掩盖已经跑不起来的 Agent
     *       配置；只有显式勾选了「跟随默认模型」的 Agent 才取单例设置里的默认模型（连它都没选
     *       才报错）。内置默认智能体出厂即跟随默认模型，所以没选过 Agent 的会话用的就是设置里的
     *       默认模型。「用哪个 Agent」的真源是服务端记录：会话绑了团队就是指挥者，否则取会话的
     *       {@code executor_agent_id}，为空即内置默认智能体（见 {@link #resolveBinding}）；</li>
     * </ul>
     *
     * <p><b>模型的真源是服务端记录，不是请求</b>：{@code command.modelId()} 现在只可能来自定时任务
     * （任务配置里显式保存的模型），聊天请求已不携带（{@code ChatRequest} 没有这个字段）——
     * 输入栏选择器的展示回落值不得变成本轮的真实选择。</p>
     */
    private ChatCommand effectiveCommand(ChatCommand command, SessionVO session, SettingsView settings,
                                         ResolvedBinding binding, Long effectiveTeamId) {
        Long agentId = binding.agentId();
        boolean teamDriven = effectiveTeamId != null;

        Long modelId = command.modelId();
        if (teamDriven) {
            modelId = requireAgentPresetModel(agentId, settings);
        } else if (modelId == null) {
            Long sessionModelId = session == null ? null : session.getModelId();
            modelId = sessionModelId != null ? sessionModelId : requireAgentPresetModel(agentId, settings);
        }
        if (Objects.equals(modelId, command.modelId())) {
            return command;
        }
        return new ChatCommand(command.input(),
                new ChatCommand.Target(command.sessionId(), modelId, command.cwd(), command.messageId()),
                command.plan(), command.attachments(), command.inputSchemas(),
                command.commandId());
    }

    /**
     * Agent 驱动的预设模型解析（协作模式指挥者 / 显式选择的 Agent）。
     *
     * <p>agent.model_id 没有外键：删除模型不会级联清空引用，预设指向已删除模型是常态可能。
     * 两种坏形状（Agent 不存在 / 预设已被删除）都直接报错 —— Agent 驱动模式下静默回落单例设置，
     * 等于用另一个模型冒充用户的 Agent 配置。</p>
     *
     * <p>「跟随默认模型」是 Agent 上显式勾选的开关（领域字段 {@code followDefaultModel}），
     * 不是「模型留空」的别名：两者都空是「未配置模型」故障态，当场报错让用户知道该去哪配。</p>
     */
    private Long requireAgentPresetModel(Long agentId, SettingsView settings) {
        AgentVO agent = agentService.findById(agentId).getData();
        if (agent == null) throw new ClientException("未找到指定的 Agent: " + agentId);
        if (Boolean.TRUE.equals(agent.getFollowDefaultModel())) {
            Long fallback = settings == null ? null : settings.modelId();
            if (fallback == null) {
                throw new ClientException("Agent「" + agent.getName() + "」跟随默认模型，但尚未选择默认模型："
                        + "请在设置里选择默认模型，或取消跟随并为其绑定一个基座模型");
            }
            return fallback;
        }
        if (agent.getModelId() == null) {
            throw new ClientException("Agent「" + agent.getName() + "」未配置基座模型："
                    + "请在「智能体」设置里为它选择基座模型，或勾选「跟随默认模型」");
        }
        try {
            if (modelService.findById(agent.getModelId()).getData() == null) {
                throw presetModelDeleted(agent);
            }
        } catch (ModelNoFoundException e) {
            throw presetModelDeleted(agent);
        }
        return agent.getModelId();
    }

    /**
     * 执行绑定的读侧单点：一次性解析本轮的执行身份与权限档位。
     *
     * <p><b>身份与真实档位</b>统一委托给 {@link ExecutorPermissionResolver}（团队指挥者 &gt;
     * 会话执行体 &gt; 内置默认智能体；任务覆写 &gt; 执行体自定义档位 &gt; 默认智能体档位）。</p>
     *
     * <p><b>{@code /plan} 轮次</b>是本方法唯一的读写例外：它要的是「先出方案再动手」，因此本轮以
     * 只读访问档位执行（沙箱只读、无写工具与终端，委派目标也必须是只读的），另由工具加工层按
     * {@code plan} 放行 {@code create_plan}。执行体本身配为只读访问档时同样允许 {@code /plan}：
     * 出计划书并获批后保持只读，由模型提醒用户切档位；其他档位在计划获批后解除临时只读压制并恢复真实档位。</p>
     *
     * <p>不碰模型与思考强度：它们仍由 {@link #rootModel} 与 Agent 记录决定。</p>
     *
     * @param session   会话视图；为空表示本轮还没有会话（本轮同样按默认智能体跑）
     * @param overrides 本轮执行覆写（定时任务）；未覆写时取执行体自己的档位
     * @param plan      本轮是否 {@code /plan} 快捷命令
     * @return 本轮的执行体与生效档位
     */
    private ResolvedBinding resolveBinding(SessionVO session, ExecutionOverrides overrides, boolean plan) {
        ExecutorPermissionResolver.ResolvedExecutor resolved =
                executorPermissionResolver.resolve(session, overrides.permissionMode());
        AgentPermissionMode effectiveMode = plan ? AgentPermissionMode.READ_ONLY_REVIEW : resolved.permissionMode();
        return new ResolvedBinding(resolved.agentId(), effectiveMode);
    }

    /** 本轮的执行身份与生效权限档位（{@link #resolveBinding} 的产出）。 */
    private record ResolvedBinding(Long agentId, AgentPermissionMode permissionMode) {
    }

    private static ClientException presetModelDeleted(AgentVO agent) {
        return new ClientException("Agent「" + agent.getName() + "」绑定的模型已被删除，请重新为其选择基座模型");
    }

    /**
     * 取会话；{@code sessionId} 为空表示「本次对话还没有会话」，由 {@link #prepare} 走创建分支，
     * 属于正常路径。非空但取不到（不存在）必须拒绝。
     */
    public SessionVO requireSession(Long sessionId) {
        if (sessionId == null || sessionId <= 0) return null;
        SessionVO session = sessionService.findById(sessionId).getData();
        if (session == null) throw new AccessDeniedException("会话不存在: " + sessionId);
        return session;
    }

    /** 取工作空间；不存在时拒绝。 */
    public @Nullable WorkspaceVO requireWorkspace(Long workspaceId) {
        if (workspaceId == null || workspaceId <= 0) return null;
        WorkspaceVO workspace = workspaceService.findById(workspaceId).getData();
        if (workspace == null) throw new AccessDeniedException("工作空间不存在: " + workspaceId);
        return workspace;
    }

    /** 运行配置必须在受理前冻结并提交，恢复只能引用已提交的配置版本；外部智能体跳过本地模型与 MCP 冻结。 */
    public void freezeRuntimeConfigurations(RuntimeContext context) {
        throwIf(context == null || context.executionContext() == null, "运行上下文不能为空");
        if (context.isExternal()) {
            return;
        }
        runtimeConfigurations.freezeModel(context.executionContext().modelConfigId(), context.modelConfig());
        runtimeConfigurations.freezeMcp(mcpService.currentConfig());
    }

    /**
     * 本轮执行体的配置快照：人设、工具清单与预置技能。
     *
     * <p>团队指挥者的人设是拼过团队话术的，不等于记录上的 {@code prompt}；三个字段来自同一份
     * 执行体解析结果，分三次传入就无法保证它们属于同一个智能体。</p>
     *
     * @param agentName      展示名，报错文案里点名用
     * @param prompt         本次生效的人设
     * @param toolList       工具清单
     * @param requireSkills  预喂给模型的技能名（最多 3 项）
     * @param deferRareTools 是否将低频工具下沉为按需披露（仅内置默认智能体为真）
     * @param maxSteps       本 Agent 声明的单次执行最大轮数；{@code null} 表示沿用框架默认
     */
    public record ExecutorProfile(String agentName, String prompt, List<String> toolList,
                                  List<String> requireSkills, boolean deferRareTools, Integer maxSteps) {

        public ExecutorProfile {
            toolList = toolList == null ? List.of() : List.copyOf(toolList);
            requireSkills = requireSkills == null ? List.of() : List.copyOf(requireSkills);
        }

        /** 未声明轮数的调用方：走框架默认。 */
        public ExecutorProfile(String agentName, String prompt, List<String> toolList,
                               List<String> requireSkills, boolean deferRareTools) {
            this(agentName, prompt, toolList, requireSkills, deferRareTools, null);
        }
    }

    public AgentRequest buildRequest(ExecutorProfile profile, RuntimeContext context) {
        String agentPrompt = profile.prompt();
        List<String> toolList = profile.toolList();
        // 执行身份在 prepare 阶段已生成（HC-2 执行链身份闭环）：用户消息、执行记录、
        // 框架执行实例共用同一个 executionId，不再在这里另生成一个。
        String executionId = context.executionContext().executionId();
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalStateException("RuntimeContext 缺少 executionId：执行身份必须在 prepare 阶段固化");
        }

        // 请求级 MCP：每次执行重新读库组装，管理端改动下一轮即生效。
        // 无启用服务时为 null，框架侧按「无 MCP」处理，仍走 McpToolScope.EMPTY。
        McpConfig mcpConfig = mcpService.currentConfig();

        // Skill 根目录清单在启动时就绪（见 SkillRootResolver）；清单为空表示能力关闭，
        // 框架据此跳过 Skill 提示词段，read_skill 也不再下发。
        List<Path> skillRoots = skillRootResolver.roots();

        // 预置技能的名字当场按技能目录解析正文：技能是文件，不存快照（重发同样现读，避免快照与磁盘脱节）。
        // 缺一篇就报错短路，不静默跳过——用户配置的条件没满足，比少了流程说明更该被看见。
        // 历史中已有有效 SKILL_BODY 段时不再因本轮手选同名技能而清空预置段，避免下轮被框架 diff 判定变更并重复追加。
        List<String> alreadySelected = hasPreloadedSkillBodyInHistory(context.messageList())
                ? List.of()
                : selectedSkillNames(context);
        List<String> skillBodies = requiredSkillPreloader.preload(
                profile.agentName(), profile.requireSkills(), alreadySelected);

        // 一次执行只读一次设置：图像判据与重试口径必须来自同一份快照，
        // 分两次读等于留一个「读之间被改」的窗口，两处口径就对不上了。
        SettingsView settings = settingsProvider.current().orElse(null);
        boolean imageGeneration = settings != null && settings.imageModelId() != null
                && settings.imageGenerationMaxCalls() != null && settings.imageGenerationMaxCalls() > 0;
        List<AcpPeer> externalPeers = (!context.unattended() && acpPeerRegistryService != null)
                ? acpPeerRegistryService.listDelegatablePeers()
                : List.of();
        boolean hasExternalPeers = !externalPeers.isEmpty();
        ToolSpec toolSpec = toolListProcessor.processSpec(toolList, ToolProcessingContext.builder()
                .imageGeneration(imageGeneration)
                // 根执行恒为 ROOT：子执行身份只能由委派方显式给出，根执行不会误判成子档。
                .role(OrchestrationRole.ROOT)
                .delegationEnabled(!context.unattended()
                        && ((settings != null && settings.subAgentMode()) || hasExternalPeers))
                .agentId(context.agentId()).teamId(context.teamId()).vision(context.vision())
                .permissionMode(context.permissionMode()).plan(context.plan())
                .mcpConfig(mcpConfig).projectMemory(context.workspace() != null)
                .unattended(context.unattended())
                .deferRareTools(profile.deferRareTools()).build());

        // 重发：系统提示词与记忆段一律取目标轮次快照（见 prepareForResend），不再读现时偏好与记忆 ——
        // 这两段是前缀缓存的锚点，按「现在」重建会让旧历史里的动态上下文块判定为已改写。
        ResendSnapshot snapshot = context.resendSnapshot();
        String systemPrompt;
        List<String> memory;
        if (snapshot != null) {
            systemPrompt = snapshot.systemPrompt();
            memory = snapshot.memory();
        } else {
            // 每轮读最新偏好；未设置时不创建配置，也不向提示词插入空段。
            PersonalizationVO personalization = personalizationRepository.findById(LocalInstance.SETTINGS_ROW_ID)
                    .map(PersonalizationConvert::toVO).orElse(null);
            String effectiveAgentPrompt = toolSpec.grants(ToolCatalog.CALL_SUB_AGENT)
                    ? TeamPromptComposer.appendExternalPeers(agentPrompt, externalPeers)
                    : agentPrompt;
            systemPrompt = systemPromptBuilder.buildRootPrompt(
                    effectiveAgentPrompt, personalization, context.workspace(), toolSpec);
            memory = MemoryLoader.resolve(memoryLoaders, context.workspace(), context.messageList());
        }

        ExecutionContext executionContext = context.executionContext();
        ModelHeaderTemplates.HeaderContext headerContext = ModelHeaderTemplates.HeaderContext.of(
                executionContext.sessionId(), executionContext.rootSessionId(), executionId);
        RuntimeModel.HeaderTemplates headerTemplates = context.profile().headerTemplates();
        // 未声明轮数的执行体不写请求，交由框架默认（500）兑底；声明的则原样下发。
        int maxSteps = profile.maxSteps() == null ? AgentRequest.DEFAULT_MAX_STEPS : profile.maxSteps();

        return AgentRequest
                .builder()
                .executionId(executionId)
                .maxSteps(maxSteps)
                .contextSpec(ContextSpec.builder()
                        .context(context.messageList())
                        .systemPrompt(systemPrompt)
                        // 记忆正文不进系统提示词：框架把记忆渲染成每轮的动态上下文（user 消息），
                        // 系统提示词必须逐字稳定，否则整段前缀缓存与 thinking 签名一起作废。
                        .memory(memory)
                        // 预置技能正文同一个道理：放动态段，技能改了现行多一个新块，不打死缓存前缀。
                        .skillBodies(skillBodies)
                        // 输入预算随设置行的上下文窗口档位下发；运行中改档位会经事件同步并在下个检查点生效。
                        .contextWindow(compactionProperties.contextWindow(settings))
                        .build())
                .workspaceSpec(context.workspace())
                .workspaceOptions(context.permissionMode().workspaceOptions())
                .toolSpec(toolSpec)
                .modelConfigSpec(runtimeConfigurations.freezeModel(executionContext.modelConfigId(), context.modelConfig()))
                .reasoningEffort(context.profile().model().reasoningEffort())
                .requestHeaders(headerTemplates.renderPrimary(headerContext))
                .compactRequestHeaders(headerTemplates.renderCompact(headerContext))
                .retryConfig(ModelRetrySettings.toRequestConfig(settings))
                .mcpConfigSpec(runtimeConfigurations.freezeMcp(mcpConfig))
                .skillConfig(skillRoots.isEmpty() ? null : new SkillConfig(skillRoots))
                .runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(attributes(executionContext, context))
                        .eventMetaData(executionEventMetadata(context))
                        .build())
                .build();
    }

    /**
     * 构造本次执行的完整事件归属：根会话、自身会话、轮次与历史代际。
     *
     * <p><b>为什么在此处读一次库</b>：historyRevision 是根会话的历史代际，只能从会话行取。
     * 这是设计允许的<b>低频冷路径</b>读 —— 只在请求准备（每个执行一次）发生，随执行检查点保存，
     * 事件端不再回查。根会话取不到时按代际 1 处理（会话默认值），因为拿不到代际不能阻塞受理。</p>
     *
     * <p>{@code parentTurnId} 恒为 {@code null}：普通用户提问不是任何轮次的子委派；子执行的
     * 归属由 {@code DelegationRecorder} 单独构造。</p>
     */
    /** 本轮用户已显式点名的技能：它们的正文已随用户消息进上下文，预置技能不再发第二遍。 */
    private static List<String> selectedSkillNames(RuntimeContext context) {
        return context.inputSchemas().stream()
                .filter(SkillSchema.class::isInstance)
                .map(SkillSchema.class::cast)
                .map(SkillSchema::name)
                .toList();
    }

    /** 历史中是否已有有效（非空且未被清空）的 {@code SKILL_BODY} 动态段；口径与 {@link MemoryLoader#resolve} 一致。 */
    private static boolean hasPreloadedSkillBodyInHistory(List<Message> history) {
        if (history == null || history.isEmpty()) {
            return false;
        }
        String existing = ContextDynamicAssembler.latestSections(history, history.size())
                .get(ContextSectionKind.SKILL_BODY);
        return existing != null && !existing.isBlank() && !ContextDynamicAssembler.CLEARED_BODY.equals(existing);
    }

    private Map<String, Object> executionEventMetadata(RuntimeContext context) {
        ExecutionContext executionContext = context.executionContext();
        long sessionId = executionContext.sessionId();
        long rootSessionId = executionContext.rootSessionId();
        return ExecutionEventMetadata.of(rootSessionId, sessionId, context.turnId(), null,
                rootHistoryRevision(rootSessionId));
    }

    /**
     * 根会话的历史代际。
     *
     * <p>会话行缺失（刚建的会话尚未可见等异常）时回落到 1 —— 与 {@code Session} 的默认代际一致，
     * 不因一次旁路读失败而拒绝整个请求。</p>
     */
    private long rootHistoryRevision(long rootSessionId) {
        Session root = sessionRepository.findById(rootSessionId).orElse(null);
        Long revision = root == null ? null : root.getHistoryRevision();
        return revision == null || revision <= 0L ? 1L : revision;
    }

    /** 命令 → 用户消息实体：图片按命令里的草稿标识与地址解析。 */
    public UserMessageEntity buildUserMessage(ChatCommand chatCommand, long sessionId) {
        return buildUserMessage(chatCommand, null, sessionId);
    }

    /**
     * 命令 → 用户消息实体；{@code images} 非空时以它为准（待发送队列 / 重发的已定图片）。
     *
     * <p>{@code sessionId} 必须已经是最终会话：草稿图片按会话目录读取，用请求里那个可能为空的
     * 标识去读，会把「刚兜底建出来的会话」的图读丢。</p>
     */
    public UserMessageEntity buildUserMessage(ChatCommand chatCommand, List<Image> images, long sessionId) {
        return buildUserMessageWithAttachments(chatCommand, images, sessionId).modelEntity();
    }

    private BuiltUserMessage buildUserMessageWithAttachments(ChatCommand chatCommand, List<Image> preloadedImages,
                                                             long sessionId) {
        List<Image> modelImages = new ArrayList<>();
        List<Image> displayImages = new ArrayList<>();
        List<MessageAttachment> imageAttachments = new ArrayList<>();
        List<String> documentAttachmentIds = new ArrayList<>();

        if (chatCommand.attachmentIds() != null) {
            for (String id : chatCommand.attachmentIds()) {
                if (id == null || id.isBlank()) {
                    continue;
                }
                Optional<SessionAttachmentStore.AttachmentFile> located = sessionAttachments.locate(sessionId, id);
                if (located.isPresent()
                        && UploadRules.AttachmentKind.IMAGE.code().equals(located.get().meta().kind())) {
                    SessionAttachmentStore.AttachmentContent content = sessionAttachments.readBytes(sessionId, id)
                            .orElseThrow(() -> new ClientException("图片附件已失效，请重新上传"));
                    modelImages.add(ModelImageEncoder.encode(content.data(), content.meta().mime()));
                    imageAttachments.add(MessageAttachment.fromStored(content.meta(), null));
                } else {
                    documentAttachmentIds.add(id);
                }
            }
        }

        if (preloadedImages != null) {
            modelImages.addAll(preloadedImages);
            displayImages.addAll(preloadedImages);
        } else {
            List<ChatImageResolver.ResolvedImage> resolvedImages = chatImageResolver.resolveDetailed(
                    sessionId, chatCommand.draftImageIds(), chatCommand.imageUrl());
            for (ChatImageResolver.ResolvedImage item : resolvedImages) {
                if (item instanceof ChatImageResolver.UploadedImage uploaded) {
                    UploadRules.ResolvedAttachmentType type = UploadRules.requireSupportedImage(uploaded.mime());
                    SessionAttachmentStore.StoredAttachment stored = sessionAttachments.store(
                            sessionId, type, uploaded.name(), uploaded.bytes());
                    modelImages.add(ModelImageEncoder.encode(uploaded.bytes(), type.mime()));
                    imageAttachments.add(MessageAttachment.fromStored(stored, null));
                } else if (item instanceof ChatImageResolver.ExternalImage external) {
                    modelImages.add(external.image());
                    displayImages.add(external.image());
                }
            }
        }

        ChatDocumentResolver.ResolvedDocuments docs = chatDocumentResolver.resolve(
                sessionId, chatCommand.input(), documentAttachmentIds);
        // 输入 Schema 统一在这里格式化：文本与有序图片一次性产出，评论图只归档为会话附件引用。
        ChatInputSchemaFormatter.FormattedResult formatted = chatInputSchemaFormatter.format(
                sessionId, docs.modelText(), modelImages.size(), chatInputSchemas(chatCommand));
        modelImages.addAll(formatted.extraImages());

        // 三类判据都在格式化之后一次过：图片张数、最终正文长度（评论渲染进来后才知道多长）、
        // 内容非空（Schema 本身就是内容，纯图片评论不算空消息）。
        UploadRules.ensureImageCount(modelImages.size());
        if (!chatCommand.inputSchemas().isEmpty()) {
            chatInputRules.check(formatted.finalModelText());
        }
        String modelInput = formatted.finalModelText();
        throwIf((modelInput == null || modelInput.isBlank()) && modelImages.isEmpty()
                && formatted.persistedSchemas().isEmpty(), "聊天内容不能为空");
        String displayInput = docs.displayText() == null ? "" : docs.displayText();
        if (chatCommand.plan()) {
            // 只向发给模型的用户消息追加规划指引，保持展示消息与 systemPrompt 前缀不变。
            modelInput = (modelInput == null ? "" : modelInput) + PLAN_ROUND_GUIDANCE;
        }
        List<MessageAttachment> allAttachments = new ArrayList<>(imageAttachments.size() + docs.attachments().size());
        allAttachments.addAll(imageAttachments);
        allAttachments.addAll(docs.attachments());

        UserMessageEntity modelEntity = !modelImages.isEmpty()
                ? UserMessageEntity.from(modelInput, modelImages)
                : UserMessageEntity.from(modelInput);
        UserMessageEntity displayEntity = !displayImages.isEmpty()
                ? UserMessageEntity.from(displayInput, displayImages)
                : UserMessageEntity.from(displayInput);
        return new BuiltUserMessage(modelEntity, displayEntity, List.copyOf(allAttachments),
                formatted.persistedSchemas());
    }

    /** 本轮输入 Schema（非 null）。 */
    private static List<ChatInputSchema> chatInputSchemas(ChatCommand chatCommand) {
        return chatCommand.inputSchemas() == null ? List.of() : chatCommand.inputSchemas();
    }

    private record BuiltUserMessage(UserMessageEntity modelEntity, UserMessageEntity displayEntity,
                                    List<MessageAttachment> attachments,
                                    List<ChatInputSchema> inputSchemas) {
    }

    /**
     * 随请求下行的不透明属性：框架只搬运，由业务侧的准入策略与循环钩子解释。
     *
     * <p>执行身份（SESSION_ID / ROOT_EXECUTION_ID / WORKSPACE_ID / MODEL_CONFIG_ID / 两个档位）
     * 统一来自 {@link ExecutionContext#toAttributes()}；这里只补充业务参数（AGENT_ID / TEAM_ID，
     * teamId 为 null 的 single/default 模式不携带）。命令批准仅由互动决策接口在恢复执行时授予。</p>
     */
    private Map<String, Object> attributes(ExecutionContext executionContext, RuntimeContext context) {
        Map<String, Object> attributes = new HashMap<>(executionContext.toAttributes());
        if (context.agentId() != null) {
            attributes.put(ExecutionAttributes.AGENT_ID, context.agentId().toString());
        }
        if (context.teamId() != null) {
            attributes.put(ExecutionAttributes.TEAM_ID, context.teamId().toString());
        }
        attributes.put(ExecutionAttributes.MODEL_VISION, context.vision());
        if (context.unattended()) {
            attributes.put(ExecutionAttributes.UNATTENDED, Boolean.TRUE);
        }
        if (context.plan()) {
            attributes.put(ExecutionAttributes.PLAN_MODE, Boolean.TRUE);
        }
        if (context.scheduledTaskId() != null) {
            attributes.put(ExecutionAttributes.SCHEDULED_TASK_ID, context.scheduledTaskId().toString());
        }
        return Map.copyOf(attributes);
    }

    /**
     * 带图请求必须落在声明了识图的模型上。
     *
     * <p><b>为什么必须在受理阶段拦</b>：像素只随用户消息下发，模型没有识图能力时图片既进不了它的
     * 输入，也不会报错 —— 历史里只留一条模型看不见的附件，模型还会自行到磁盘上找图。
     * 这属于「说了也不通」的请求，明确失败比静默丢图更有用，且草稿图仍在，改完设置可直接重发。</p>
     *
     * <p><b>判据取自本轮装配出的模型消息</b>：草稿图、会话附件里的图片、地址图与重发快照最终
     * 都会成为 {@link ImageContent}，一处判定即覆盖全部来源；识图声明复用本次请求已解析的模型快照，
     * 不为校验再查一次配置。</p>
     *
     * @param vision       本轮模型的识图声明
     * @param modelMessage 本轮用户消息（模型通道）
     */
    private void requireVisionForImages(boolean vision, UserMessageEntity modelMessage) {
        if (vision) return;
        boolean carriesImage = modelMessage.getContent().stream().anyMatch(ImageContent.class::isInstance);
        throwIf(carriesImage, "当前模型未开启识图，无法接收图片；请在模型设置中为它开启识图，或改用支持图片输入的模型");
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
