package com.summit.lx.workflow.application.chat;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.workflow.application.pending.PendingAttachmentContent;
import com.summit.lx.workflow.application.pending.PendingTaskSnapshot;
import com.summit.lx.workflow.application.pending.PendingTaskUpdate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

public interface ChatService {
    Result<String> chat(ChatCommand command);

    /** 空闲时同步受理并返回轮次 ID，繁忙时返回待发送 ID。 */
    Result<ChatAcceptanceVO> acceptCommand(ChatCommand command);

    PendingTaskSnapshot pendingCommands(long sessionId);

    void cancelPendingCommand(long sessionId, String pendingId);

    /**
     * 立即发送队头：取消本轮正在跑的执行（不暂停队列），队头随后由派发链路发出去。
     *
     * <p>与 {@link #stop(Long)} 的分界就是「队列要不要跟着停」：手停会把队头暂停，
     * 队列停摆等用户处理；立即发送保留可派发的队头，取消收尾时接力派发。</p>
     */
    void dispatchPendingCommandNow(long sessionId);

    /** 用户点「继续」：把待确认 / 失败暂停的那条放回可派发状态，并立刻试一次接力。 */
    void confirmPendingCommand(long sessionId, String pendingId);

    /**
     * 原地修改一条排队消息：文本与附件按补丁处理，模型 / 执行体 / 计划模式整笔覆盖。
     *
     * @see PendingTaskUpdate
     */
    void updatePendingCommand(long sessionId, String pendingId, PendingTaskUpdate update);

    /** 读一条排队附件的字节（缩略图与「回填编辑」）。 */
    PendingAttachmentContent readPendingAttachment(long sessionId, String pendingId, String attachmentId);

    void resumePendingCommands(long sessionId);

    /**
     * 重排队列：入参是本会话队列的全量 id 顺序。
     *
     * <p>只改顺序，不触发派发 —— 它不改变「队头可不可派发」这个事实，需要派发的场合
     * 由轮次结束事件与兜底扫描各自接管。</p>
     */
    void reorderPendingCommands(long sessionId, List<String> orderedIds);

    /**
     * 重发：按 checkpoint（{@code messageId} 指明的历史提问）编辑当时的正文与附件后重跑，
     * 该轮及其之后的历史作废。
     *
     * <p>与 {@link #acceptCommand} 同形态：同步受理、异步执行、不建 emitter。</p>
     *
     * @see ResendCommand
     */
    Result<ChatAcceptanceVO> resend(ResendCommand command);
    /**
     * 订阅会话的实时事件流 —— 纯粹的挂载入口，不产生任何执行。
     *
     * <p>全系统只有这一条实时通道：流属于会话、不属于某一次发送，因此前端在任意时刻
     * （首次进入、切回会话）都能重新挂上或卸载，执行完成 / 失败 / 停止都不会关它。</p>
     *
     * <p>只投递<b>此刻之后</b>的事件，不回放历史 —— 切走期间的缺口由前端回查会话历史对齐
     * （见 {@code SseEventPublisher} 的类注释）。</p>
     *
     * @param sessionId 会话标识；子会话会自动归到它的根会话，与推送路由同一口径
     */
    SseEmitter subscribeSession(Long sessionId);

    /** 不可恢复地终止该根会话当前运行的主 loop 与全部子 loop。 */
    Result<Void> stop(Long sessionId);

    /** 协作式暂停当前正在运行的 loop；已结束的执行不接受暂停。 */
    Result<Void> suspend(Long sessionId);

    /** 恢复必须读取已提交的挂起检查点，不能重建执行身份。 */
    Result<String> resume(Long sessionId);

}
