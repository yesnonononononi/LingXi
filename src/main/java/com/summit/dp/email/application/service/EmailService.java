package com.summit.dp.email.application.service;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.email.application.command.EmailMessageCommand;
import com.summit.dp.email.application.command.MailRecipient;
import com.summit.dp.email.application.command.MailSendContext;
import com.summit.dp.email.application.vo.EmailMessageVO;
import com.summit.dp.email.application.vo.EmailVO;

import java.util.Collection;
import java.util.List;

/**
 * Email 应用层服务。
 *
 * <p>邮箱是「一次协作轮次里、一个收件会话的邮箱」，业务键为
 * {@code (workflowExecutionId, recipientSessionId)}。对外意图收敛为两个动作：
 * {@link #sendMail(MailRecipient, String, MailSendContext)}（按收件会话投递，邮箱不存在则创建）与
 * {@link #consumePending(Long, Long)}（按业务键精确消费）。</p>
 *
 * <p>校验失败与业务冲突一律抛 {@code ClientException}，由全局异常处理器统一返回错误；
 * 成功路径返回 {@code Result.success}。</p>
 */
public interface EmailService {

    /**
     * 按 id 查邮箱（装载聚合内全部消息）；id 为空或不存在抛 ClientException。
     */
    Result<EmailVO> findById(Long id);

    /**
     * 分页查询邮箱（不装载消息，避免 N+1），支持按收件 Agent / 团队快照过滤。
     */
    Result<PageResult<EmailVO>> findPage(Integer page, Integer pageSize, Long recipientAgentId, Long teamId);

    /**
     * 删除邮箱：事务内先级联删除该邮箱全部消息，再删除邮箱本身；id 为空或不存在抛 ClientException。
     */
    Result<Void> delById(Long id);

    /**
     * 按标识集合批量查询（不装载消息）；null/空集合返回空列表（空是合法查询结果）。
     */
    Result<List<EmailVO>> queryIn(Collection<Long> ids);

    /**
     * 投递一封邮件给指定收件会话。
     *
     * <p>以 {@code (context.workflowExecutionId(), recipient.sessionId())} 获取或创建邮箱，随后在同一事务内
     * 写入一条 {@code PENDING} 消息。并发首次建箱由唯一索引裁决，失败方回查已存在邮箱。</p>
     *
     * @param recipient 收件人：会话定路由，Agent id 只作角色快照
     * @param content   邮件正文（必填、非空白）
     * @param context   受控发信上下文（协作根会话、发件角色与会话、团队快照）
     * @return 新写入的消息
     */
    Result<EmailMessageVO> sendMail(MailRecipient recipient, String content, MailSendContext context);

    /** 同一业务键只投递一次；重复调用保留原消息及消费状态。 */
    Result<EmailMessageVO> sendMailOnce(MailRecipient recipient, String content, MailSendContext context, String dedupKey);

    /**
     * 按业务键精确消费待处理消息：{@code workflow_execution_id = ? AND recipient_session_id = ?}。
     *
     * <p>邮箱不存在或无 PENDING 消息时返回空列表（空是合法结果）。事务内以条件更新
     * （仅 PENDING 可置 CONSUMED）消除 check-then-act 竞态，并核对生效行数；
     * 并发窗口内有消息被抢先消费时整体回滚并抛 ClientException，重试只取仍 PENDING 的消息。</p>
     *
     * @param workflowExecutionId 协作根会话 ID（邮箱业务键的一半；列名保持历史命名）
     * @param recipientSessionId  收件会话 ID
     * @return 本次成功消费的消息（按 createAt, id 升序）
     */
    Result<List<EmailMessageVO>> consumePending(Long workflowExecutionId, Long recipientSessionId);

    /** 判断与注入统一读取本批待处理项，不在查询中消费。 */
    List<EmailMessageVO> pendingItems(Long workflowExecutionId, Long recipientSessionId);

    /**
     * 按「本邮箱下还没有投递回执」取协作消息。
     *
     * <p>判据是回执，不是消息 {@code status}，也不是 id 游标：status 只是展示态，
     * id 大小不代表提交顺序。两者都当判据会分别导致「窗口里丢输入」和「小 id 被永久挡住」。</p>
     *
     * @param workflowExecutionId 邮箱归属的根会话 id
     * @param recipientSessionId  收件会话 id
     */
    List<EmailMessageVO> pendingItemsUndelivered(Long workflowExecutionId, Long recipientSessionId);

    /**
     * 逐条认领一条邮件消息的投递权（短事务，不跨模型调用持锁）。
     *
     * <p>返回 {@code false} 时调用方<b>不得</b>把该邮件注入上下文：它已交付，或正被别的执行持有有效租约。</p>
     *
     * @param messageId   消息 id
     * @param executionId 申请认领的执行 id
     * @return 本执行是否取得投递权
     */
    boolean claimDelivery(Long messageId, String executionId);

    /** 只确认本批查询结果，期间新到的消息留给下一轮。 */
    void consumePendingItems(List<EmailMessageVO> items);

    /**
     * 是否还有未处理的协作输入（只读，<b>不消费</b>）。
     *
     * <p>供「根代理收尾前驻留」判定使用：收尾判定只允许读、不允许消费，消费只发生在
     * {@code AgenticLoopInterceptor.onBeforeModelInvoke}（新一轮模型调用前）。两者合并会让邮件
     * 在还没进入模型上下文前就被判定掉。</p>
     *
     * @param workflowExecutionId 协作根会话 ID（邮箱业务键的一半）
     * @param recipientSessionId  收件会话 ID
     * @return 存在 PENDING 消息返回 {@code true}；邮箱不存在 / 参数缺失返回 {@code false}
     */
    boolean hasPending(Long workflowExecutionId, Long recipientSessionId);

    /**
     * 该执行是否仍在等主理人的回信。
     *
     * <p>等待判据的唯一入口，供邮件输入通道的收尾判定调用：存在一封由本次执行发出、登记了等待
     * 且尚未被回应的请求邮件即算在等。查询异常<b>向外抛</b> —— 取信失败的口径是让整轮失败，
     * 静默当成「没在等」会让等待中的执行无答复地正常收尾。</p>
     *
     * @param executionId      等待回信的执行 id
     * @param deliveredInRound 本执行本轮已注入的邮件 id；空集合只省略「本轮已注入」那一支
     * @return 仍在等回信返回 {@code true}
     */
    boolean isAwaitingReply(Long executionId, Collection<Long> deliveredInRound);

    /**
     * 低层受控操作：向已存在的邮箱追加一条 PENDING 消息（校验邮箱存在，避免悬挂消息）。
     */
    Result<EmailMessageVO> addMessage(EmailMessageCommand command);

    /**
     * 查询某个邮箱的全部消息，按 createAt, id 升序。
     */
    Result<List<EmailMessageVO>> listMessages(Long emailId);

    /**
     * 修订消息内容（走领域 updateContent，维护 updateAt）。
     */
    Result<EmailMessageVO> updateMessageContent(Long id, String content);

    /**
     * 消费单条消息：条件更新仅 PENDING 可消费；不存在或已 CONSUMED 抛 ClientException（「该消息已消费」）。
     */
    Result<EmailMessageVO> consumeMessage(Long id);
}
