package com.summit.lx.workflow.application.chat.impl;

import cn.hutool.core.util.IdUtil;
import com.summit.core.agent.Execution;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.execution.application.service.ExecutionLocator;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.ChatInputSchemaVO;
import com.summit.lx.shared.vo.MessageAttachmentVO;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.turn.domain.model.ChatTurn;
import com.summit.lx.workflow.application.chat.*;
import com.summit.lx.workflow.application.chat.ConversationRollbackService.ResendAdmission;
import com.summit.lx.workflow.application.chat.ResendTargetResolver.ResendTarget;
import com.summit.lx.workflow.application.input.InputWakeupService;
import com.summit.lx.workflow.application.lifecycle.*;
import com.summit.lx.workflow.application.pending.*;
import com.summit.lx.workflow.application.port.SessionEventStream;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.UUID;

/**
 * 会话聊天编排：负责"会话 → 工作空间（运行环境）"的解析与续接。
 *
 * <p><b>HC-2 执行身份前置</b>：必须先 {@link RequestPreparer#prepare} 解析出确定的会话
 * （新建会话也在此步落库），再 {@code beginRoot} 注册运行与订阅 SSE。原先「先 beginRoot
 * 后 prepare」会让新建会话的首次对话把 null 注册进运行表，停止链路对着空气取消。</p>
 */
@RequiredArgsConstructor
@Service
@Slf4j
public class ChatServiceImpl implements ChatService {

    private final SessionEventStream sseEventPublisher;
    private final RequestPreparer requestPreparer;
    /** 生命周期统一编排：暂停与恢复都从它走，ChatServiceImpl 不再直接碰控制信号。 */
    private final ExecutionLifecycleOrchestrator lifecycle;
    private final SessionRepository sessionRepository;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final ExecutionLocator executionLocator;
    /** 已受理上下文的执行协作：模型调用与运行资格收尾都在它那里。 */
    private final PreparedChatExecutor chatExecutor;
    private final InputWakeupService inputWakeups;
    /** 受理脚本：普通发送与重发共用，事务与启动失败口径只有一份。 */
    private final ChatAcceptanceScript acceptance;
    /** 受理准入的唯一判定点：与派发器、立即执行入口共用同一份判据。 */
    private final RootAdmission rootAdmission;
    /** 幂等判重读的是轮次表里的命令身份，不读前端状态。 */
    private final ChatTurnService chatTurns;
    /** 重发目标的定位与校验；重发脚本本身只负责顺序。 */
    private final ResendTargetResolver resendTargetResolver;
    /** 重发回滚：把被改写的那条提问及其之后的整段历史从库里作废。 */
    private final ConversationRollbackService conversationRollbackService;
    private final SessionExecutionStopper executionStopper;
    /** 待发送队列的唯一权威在库里，进程内只剩「正在派发」这类运行时标记。 */
    private final PendingTaskService pendingTasks;
    /** 用户点「继续」之后要立刻试着发出去，不能等下一轮兜底扫描。 */
    private final PendingTaskDispatcher pendingDispatcher;

    @Override
    public Result<String> chat(ChatCommand command) {
        RuntimeContext context = requestPreparer.prepare(command);
        // 单飞校验前置到请求线程，且**先于用户消息落库**：冲突时执行尚未开始，
        // 用户消息也还没写进历史，不会留下「有提问、无执行、无错误」的孤行。
        beginRoot(context.executionContext().rootSessionId(), context.executionContext().executionId());
        Execution execution = executePrepared(context, command.commandId());
        return Result.success(execution == null ? "" : execution.getMessages().toString());
    }

    /**
     * 挂载 / 重挂会话事件流。
     *
     * <p>只订阅，不执行：不 prepare、不注册运行、不写任何会话状态，因此可以随时重复调用。
     * 会话标识按根会话解析，与 {@code AgentEventListener} 的推送路由同一口径 ——
     * 否则子会话订阅到的流会永远收不到事件。</p>
     *
     * <p>不回放历史：切走期间的缺口由前端回查会话历史补齐，本流只保证「挂上之后」的实时性。</p>
     */
    @Override
    public SseEmitter subscribeSession(Long sessionId) {
        // 入口校验：0 是「自身即根」的哨兵（Session.ROOT_SESSION_ID），不是合法会话主键。
        // 非正数必须在这里拒成业务错误，否则会落进 resolveRootSessionId 抛
        // IllegalStateException → 兜底 handler 报 HTTP 500「系统繁忙」。
        throwIf(sessionId == null || sessionId <= 0, "会话标识不合法");
        long rootSessionId = executionLocator.resolveRootSessionId(sessionId);
        return sseEventPublisher.connect(rootSessionId);
    }

    @Override
    public Result<ChatAcceptanceVO> acceptCommand(ChatCommand command) {
        throwIf(command == null, "聊天请求不能为空");

        // 幂等回放：同一命令重试直接返回原轮次，绝不再落第二份用户消息。
        ChatAcceptanceVO replayed = replayAccepted(command);
        if (replayed != null) {
            log.info("重复命令命中已受理轮次: commandId={}, turnId={}", command.commandId(), replayed.getTurnId());
            return Result.success(replayed);
        }

        RuntimeContext context;
        if (command.sessionId() == null || command.sessionId() <= 0) {
            // 新会话没有并发竞争者，且根会话标识要解析后才知道，只能先解析再登记。
            context = requestPreparer.prepare(command);
            beginRoot(context.executionContext().rootSessionId(), context.executionContext().executionId());
        } else {
            long sessionId = command.sessionId();
            // 闸门内只做「判定 + 占位」：执行标识是纯生成动作，而解析上下文很重
            // （会话、模型、工具、记忆、系统提示词）。把解析留在闸门外，
            // 用户点停止时才不用排队等一次完整的解析跑完。
            String executionId = nextExecutionId();
            synchronized (ExecutionCoordination.monitor("control:" + sessionId)) {
                AdmissionResult admission = rootAdmission.check(sessionId);
                if (!admission.allowed() || pendingTasks.hasPending(sessionId)) {
                    return Result.success(enqueueCommand(sessionId, command));
                }
                sessionExecutionRegistry.beginRoot(sessionId, executionId);
            }
            context = prepareOccupied(sessionId, command, executionId);
        }
        return Result.success(commitAndSubmit(context, command.commandId()));
    }

    @Override
    public PendingTaskSnapshot pendingCommands(long sessionId) {
        requireQueueSession(sessionId);
        return pendingTasks.snapshot(sessionId);
    }

    @Override
    public void cancelPendingCommand(long sessionId, String pendingId) {
        requireQueueSession(sessionId);
        Long deferredExecutionId = pendingTasks.cancel(sessionId, pendingId);
        if (deferredExecutionId != null) inputWakeups.resumeIfInputPending(deferredExecutionId);
    }

    /**
     * 立即发送队头：复用停止的取消链路，但<b>不</b>暂停队列。
     *
     * <p>前置判据先行：队头不可派发（已被派发 / 待确认 / 已暂停）就直接拒绝，
     * 绝不能先打断正在跑的一轮、再发现没有能接上的消息。</p>
     *
     * <p>取消是异步的：这里的 {@code relay} 只在会话已经空闲时真的派发；
     * 执行还活着时准入会拒绝，接续由轮次收尾的接力完成（{@code PendingTurnPostEndListener}）。</p>
     */
    @Override
    public void dispatchPendingCommandNow(long sessionId) {
        requireQueueSession(sessionId);
        throwIf(!pendingTasks.hasDispatchableHead(sessionId), "当前没有可以立即发送的排队消息");
        executionStopper.interrupt(sessionId);
        pendingDispatcher.relay(sessionId);
    }

    /** 用户点「继续」：待确认 / 失败暂停的那条回到队列，并立刻试一次派发（不等兜底扫描）。 */
    @Override
    public void resumePendingCommands(long sessionId) {
        requireQueueSession(sessionId);
        synchronized (ExecutionCoordination.monitor("control:" + sessionId)) {
            pendingTasks.resume(sessionId);
        }
        pendingDispatcher.relay(sessionId);
    }

    /**
     * 重排队列：只改顺序，不触发派发。
     *
     * <p>与 {@link #resumePendingCommands} 的分界：恢复改变了「队头可不可派发」，
     * 所以要在锁内改完立刻试一次接力；重排只换位置，可派发这件事没有变化，
     * 在途的派发由轮次结束事件与兜底扫描各自接管。</p>
     */
    @Override
    public void reorderPendingCommands(long sessionId, List<String> orderedIds) {
        requireQueueSession(sessionId);
        pendingTasks.reorder(sessionId, orderedIds);
    }

    /**
     * 单条「继续」：与队列级恢复同口径，只是精确到某一条，避免把别的失败任务一起放行。
     *
     * <p>派发在锁外触发：{@code confirm} 只改任务行，运行资格与 {@code session:} 锁由派发器自己取。</p>
     */
    @Override
    public void confirmPendingCommand(long sessionId, String pendingId) {
        requireQueueSession(sessionId);
        pendingTasks.confirm(sessionId, pendingId);
        pendingDispatcher.relay(sessionId);
    }

    @Override
    public void updatePendingCommand(long sessionId, String pendingId, PendingTaskUpdate update) {
        requireQueueSession(sessionId);
        pendingTasks.update(sessionId, pendingId, update);
    }

    @Override
    public PendingAttachmentContent readPendingAttachment(long sessionId, String pendingId, String attachmentId) {
        requireQueueSession(sessionId);
        return pendingTasks.readAttachment(sessionId, pendingId, attachmentId);
    }

    /**
     * 重发：按 checkpoint 编辑当时那条提问的正文与附件后重跑一轮，该轮及其之后的历史全部作废。
     *
     * <p>顺序不能动：回滚必须在取到运行资格之后（否则并发重发各砍一遍历史），
     * 且必须在 {@code commitUserMessage} 之前（否则新提问会被自己删掉）。</p>
     *
     * <p>新上传的附件先于回滚落盘；受理没走成（忙碌、停止意图、事务回滚）时连字节一起回收，
     * 不能把它们留在会话附件目录里当无主文件。</p>
     *
     * <p>与 {@link #acceptCommand} 同形态：同步受理、异步执行、不建 emitter。</p>
     */
    @Override
    public Result<ChatAcceptanceVO> resend(ResendCommand command) {
        ResendTarget target = resendTargetResolver.resolve(command);

        // 上下文取目标轮次的历史基线与当时的上下文规格，附件取「保留的原附件 + 本次新上传」
        RequestPreparer.PreparedResend prepared = requestPreparer.prepareForResend(command, target);
        RuntimeContext context = prepared.context();
        long sessionId = context.executionContext().sessionId();
        boolean committed = false;
        try {
            beginRoot(context.executionContext().rootSessionId(), context.executionContext().executionId());

            // 解析窗口里用户点过停止：这一轮不该进历史，回执如实说「已停止」。
            if (acceptance.stopRequestedByUser(context)) {
                log.info("重发已被停止意图覆盖，本轮不落库: sessionId={}, executionId={}",
                        sessionId, context.executionContext().executionId());
                requestPreparer.discardAttachments(sessionId, prepared.storedAttachmentIds());
                return Result.success(stoppedReceipt(context));
            }

            ResendAdmission admitted = acceptance.admit(context,
                    ctx -> conversationRollbackService.rollbackAndAdmit(ctx, target));
            committed = true;

            // 异步执行晚于整个受理事务提交，避免模型读取到尚未提交的轮次或检查点。
            acceptance.launch(admitted.context());
            return Result.success(ChatAcceptanceVO.builder()
                    .sessionId(admitted.context().executionContext().sessionId()).turnId(admitted.context().turnId())
                    .userAttachments(MessageAttachmentVO.fromList(admitted.context().userAttachments()))
                    .userInputSchemas(ChatInputSchemaVO.fromList(admitted.context().inputSchemas(), sessionId))
                    .historyRevision(admitted.rollback().historyRevision())
                    .invalidatedTurnIds(admitted.rollback().invalidatedTurnIds())
                    .invalidatedExecutionIds(admitted.rollback().invalidatedExecutionIds()).build());
        } catch (RuntimeException | LinkageError failure) {
            // 受理没提交：本次新上传的附件没有任何读者（被丢弃的原附件由回滚事务自行收尾）。
            if (!committed) {
                requestPreparer.discardAttachments(sessionId, prepared.storedAttachmentIds());
            }
            throw failure;
        }
    }

    /**
     * 已拿到运行资格的上下文：请求线程同事务落库并取 turnId，随后异步只跑模型，返回受理回执。
     *
     * <p><b>启动失败不改回执</b>：受理事务一提交，轮次、用户消息与执行行就是既成事实。
     * 此时把「执行没跑起来」报成受理失败，只会诱导前端重发同一条内容 —— 那条消息已经在历史里了。
     * 失败由网关收成执行终态并经事件通道抵达前端，回执照常成功。</p>
     */
    private ChatAcceptanceVO commitAndSubmit(RuntimeContext context, String commandId) {
        // 停止意图必须先于落库判定：解析期间用户点过停止，这一轮进历史就成了「有提问无回答」的孤行。
        if (acceptance.stopRequestedByUser(context)) {
            log.info("受理已被停止意图覆盖，本轮不落库: sessionId={}, executionId={}",
                    context.executionContext().sessionId(), context.executionContext().executionId());
            return stoppedReceipt(context);
        }
        RuntimeContext committed = acceptance.admit(context,
                ctx -> chatExecutor.admit(ctx, resolveCommandId(commandId)));
        acceptance.launch(committed);
        return ChatAcceptanceVO.builder()
                .sessionId(context.executionContext().sessionId())
                .turnId(committed.turnId())
                .userAttachments(MessageAttachmentVO.fromList(committed.userAttachments()))
                .userInputSchemas(ChatInputSchemaVO.fromList(committed.inputSchemas(),
                        context.executionContext().sessionId()))
                .build();
    }

    /** 已被停止的回执：只有会话身份，没有轮次也没有排队项 —— 服务端什么都没落。 */
    private static ChatAcceptanceVO stoppedReceipt(RuntimeContext context) {
        return ChatAcceptanceVO.builder()
                .sessionId(context.executionContext().sessionId())
                .stopped(true)
                .build();
    }

    /**
     * 执行档位：团队 > 单 Agent > 裸模型。
     *
     * <p><b>为什么还留着这一层</b>：同步 {@code chat()} 要把执行结果交回给请求线程
     * （返回消息内容），而受理必须在请求线程同步提交。真正的模型调用与收尾已经搬进
     * {@link PreparedChatExecutor}，这里只保留「提交 → 委托 → 返回」三步。</p>
     */
    private Execution executePrepared(RuntimeContext context, String commandId) {
        // 同步入口拿不到「已停止」这种半成品结果：停止就是业务错误，说清哪里不对。
        if (acceptance.stopRequestedByUser(context)) {
            log.info("同步受理已被停止意图覆盖: sessionId={}, executionId={}",
                    context.executionContext().sessionId(), context.executionContext().executionId());
            throw new ClientException("本轮已被停止，未写入历史");
        }
        // 同步入口不吞启动异常：它要把执行结果交回请求线程，拿不到结果就是真失败。
        return chatExecutor.run(acceptance.admit(context,
                ctx -> chatExecutor.admit(ctx, resolveCommandId(commandId))));
    }

    @Override
    public Result<Void> stop(Long sessionId) {
        Session selected = sessionRepository.findById(sessionId).orElse(null);
        Long rootSessionId = selected != null ? selected.ownerRootSessionId() : sessionId;

        executionStopper.stop(rootSessionId);
        log.info("请求停止会话树: sessionId={}, rootSessionId={}", sessionId, rootSessionId);

        // 不关流：会话流是会话级资源，生命周期跟页面挂载 / 卸载走。停止只取消执行 ——
        // 一旦在这里断开，前端下一次发送前就必须重新挂载，否则那段时间的事件无处可去。
        return Result.success();
    }

    @Override
    public Result<Void> suspend(Long sessionId) {
        throwIf(sessionId == null || sessionId <= 0, "会话标识不合法");
        lifecycle.pauseSessionExecution(String.valueOf(sessionId));
        return Result.success();
    }

    /**
     * 手动恢复：同步预检 → 清挂起痕迹提交 → 交回 loop → 回写上下文。
     *
     * <p>编排、门禁与顺序都在 {@code ExecutionLifecycleOrchestrator} 里，入口只做两件事：
     * 取「被挂起的那个执行」，把门禁给的原因翻成业务错误。这样手动与自动两条恢复路径
     * 不会各养一份门禁判断。</p>
     */
    @Override
    public synchronized Result<String> resume(Long sessionId) {
        String executionId = executionLocator.latestSuspendedExecutionId(sessionId);
        throwIf(executionId == null, "该会话没有可恢复的执行");

        ResumeAcceptResult result = lifecycle.requestResume(
                ResumeRequest.create(executionId, sessionId, ResumeTriggerType.MANUAL_USER_RESUME));
        // 未决工具、用户暂停等原因必须原样回给用户：静默失败会让「点了恢复没反应」无从排查。
        throwIf(result.blocked(), result.reason());

        return Result.success(result.resumed().getMessages().toString());
    }

    /**
     * 立即执行入口的准入：忙就报错，不排队。
     *
     * <p>与受理入口共用 {@link RootAdmission} 的同一份判据，差异只在「忙了怎么办」：
     * 受理入口选择入队，这里选择报错 —— 同步入口与重发都拿不到一个可排队的结果。</p>
     */
    private void beginRoot(long rootSessionId, String executionId) {
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            AdmissionResult admission = rootAdmission.check(rootSessionId);
            throwIf(!admission.allowed(), admission.reason());
            throwIf(pendingTasks.hasPending(rootSessionId), AdmissionBlocker.QUEUED.reason());
            sessionExecutionRegistry.beginRoot(rootSessionId, executionId);
        }
    }

    /** 已占运行资格的解析：失败必须自己释放资格，否则会话被永久锁死在「执行中」。 */
    private RuntimeContext prepareOccupied(long rootSessionId, ChatCommand command, String executionId) {
        try {
            return requestPreparer.prepare(command, executionId);
        } catch (RuntimeException | LinkageError prepareFailure) {
            sessionExecutionRegistry.finishRoot(rootSessionId, executionId);
            throw prepareFailure;
        }
    }

    /** 忙时入队：返回队列标识，执行由派发器在空闲后接力。 */
    private ChatAcceptanceVO enqueueCommand(long sessionId, ChatCommand command) {
        requireQueueSession(sessionId);
        String pendingId = pendingTasks.enqueue(sessionId, command);
        return ChatAcceptanceVO.builder().sessionId(sessionId).pendingId(pendingId).build();
    }

    /**
     * 幂等回放：该命令已受理过就直接返回原轮次。
     *
     * <p>这是「受理成功后执行没跑起来、前端重试」不再落第二条用户消息的关键 ——
     * 判据是轮次表里 {@code command_id} 的唯一索引，不是前端自己的状态。</p>
     */
    private ChatAcceptanceVO replayAccepted(ChatCommand command) {
        String commandId = command.commandId();
        if (commandId == null || commandId.isBlank()) {
            return null;
        }
        ChatTurn turn = chatTurns.findByCommandId(commandId).orElse(null);
        if (turn == null) {
            return null;
        }
        return ChatAcceptanceVO.builder().sessionId(turn.getSessionId()).turnId(turn.getId()).build();
    }

    /** 受理幂等键：调用方没给就现生成一个，保证每次受理都有可判重的身份。 */
    private static String resolveCommandId(String commandId) {
        return commandId == null || commandId.isBlank()
                ? UUID.randomUUID().toString()
                : commandId;
    }

    /** 预占用的执行标识：纯生成，不依赖任何解析结果，因此可以放在闸门内。 */
    private static String nextExecutionId() {
        return String.valueOf(IdUtil.getSnowflakeNextId());
    }

    private void requireQueueSession(long sessionId) {
        Session session = sessionRepository.findById(sessionId).orElseThrow(ClientException::new);
        throwIf(session.isSubSession(), "请在根会话中管理待发送消息");
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

}
