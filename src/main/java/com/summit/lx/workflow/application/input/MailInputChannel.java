package com.summit.lx.workflow.application.input;

import com.summit.core.agent.Execution;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.email.application.vo.EmailMessageVO;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 邮件通道：协作信箱里到达的消息。
 *
 * <p>两段注入文本（循环内、跨轮次续跑）是给模型看的两份不同话术，只能收到一处，不许改写措辞。</p>
 *
 * <p>消费判据是 {@code email_message_receipt}：待处理 = 本邮箱下没有回执的邮件，与 {@code status}
 * 和 id 大小都无关。用执行私有游标不行 —— 信箱会话级共享、执行每轮新建，新建/重发/旧检查点都没有
 * 该属性会重放历史；{@code max(mailId)} 也不是提交顺序，小 id 晚提交会被永久挡住。</p>
 *
 * <p>本类只把「本轮已投递」记进 {@link ExecutionAttributes#DELIVERED_MAIL_IDS}（随检查点持久化）
 * 供同轮去重；权威回执由 {@link MailReceiptFlusher} 在检查点提交的同一事务里落库。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MailInputChannel implements PendingInputChannel<EmailMessageVO> {

    /** 邮件晚于恢复补充、早于子执行结果：协作方的新需求先于收尾判定被读到。 */
    public static final int ORDER = -800;

    private final EmailService emails;

    @Override
    public int order() {
        return ORDER;
    }

    /**
     * 邮件由协作方随时投递，本进程无从证明「没有新邮件」，所以永远要查。
     *
     * <p>这里是刻意保守的：若为了省一次查询返回 {@code false}，就会漏掉外部投递。</p>
     */
    @Override
    public boolean mightHavePending(Execution execution) {
        return true;
    }

    @Override
    public List<EmailMessageVO> pollPendingItems(Execution execution) {
        return pollPendingMail(execution).items();
    }

    /**
     * 本轮认领到的邮件批次与其投递归属执行 ID。
     *
     * <p>认领与回执落库必须用同一个归属（{@code markDelivered} 只在 {@code claim_execution_id = ?} 命中时落库），
     * 归属随批次一起回流，落库方因此拿不到第二个可传错的 ID。</p>
     */
    public record ClaimedMail(String claimExecutionId, List<EmailMessageVO> items) {
        public ClaimedMail {
            items = items == null ? List.of() : List.copyOf(items);
        }

        public boolean isEmpty() {
            return items.isEmpty();
        }
    }

    /** 本地执行认领：归属执行 ID 即当前执行，回执由检查点保存路径以同一 ID 落库。 */
    public ClaimedMail pollPendingMail(Execution execution) {
        List<EmailMessageVO> items = undelivered(execution);
        if (items.isEmpty()) {
            return new ClaimedMail(execution.getId(), List.of());
        }
        Long mailbox = ExecutionAttributes.mailboxSessionId(InputAutomationPolicy.attributes(execution));
        Long ownerSessionId = ExecutionAttributes.mailboxOwnerSessionId(InputAutomationPolicy.attributes(execution));
        return claimItems(mailbox, ownerSessionId, items, execution.getId());
    }

    /**
     * 外部 ACP 指挥者根会话的邮件认领入口：不依赖框架 {@link Execution} 检查点，
     * 按根会话邮箱拉取未交付邮件，并以 {@code claimExecutionId} 逐条认领投递权。
     */
    public ClaimedMail pollPendingMail(long rootSessionId, String claimExecutionId) {
        List<EmailMessageVO> items = emails.pendingItemsUndelivered(rootSessionId, rootSessionId);
        if (items == null || items.isEmpty()) {
            return new ClaimedMail(claimExecutionId, List.of());
        }
        return claimItems(rootSessionId, rootSessionId, items, claimExecutionId);
    }

    private ClaimedMail claimItems(Long mailbox, Long ownerSessionId,
                                  List<EmailMessageVO> items, String claimExecutionId) {
        List<EmailMessageVO> claimed = new ArrayList<>();
        for (EmailMessageVO item : items) {
            if (item == null || item.getId() == null) {
                continue;
            }
            // 逐条认领：拿不到投递权（已交付，或别人持有有效租约）就绝不注入，避免两份上下文各投一次。
            if (emails.claimDelivery(item.getId(), claimExecutionId)) {
                claimed.add(item);
            }
        }
        log.debug("邮件认领结果: mailbox={}, ownerSession={}, 候选={}, 取得={}",
                mailbox, ownerSessionId, items.size(), claimed.size());
        return new ClaimedMail(claimExecutionId, claimed);
    }

    /** 只读探测：给出本邮箱里还没有交付回执的邮件，不认领。 */
    @Override
    public List<EmailMessageVO> peekPendingItems(Execution execution) {
        return undelivered(execution);
    }

    /** 本邮箱（本执行所在会话）下没有已交付回执、且不在本轮已注入清单里的邮件（按 create_at, id 稳定排序）。 */
    private List<EmailMessageVO> undelivered(Execution execution) {
        Long mailbox = ExecutionAttributes.mailboxSessionId(InputAutomationPolicy.attributes(execution));
        Long ownerSessionId = ExecutionAttributes.mailboxOwnerSessionId(InputAutomationPolicy.attributes(execution));
        if (mailbox == null || ownerSessionId == null) {
            return List.of();
        }
        List<EmailMessageVO> items = emails.pendingItemsUndelivered(mailbox, ownerSessionId);
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        // 同一轮内的去重：回执要等检查点提交才落库，这之前靠执行属性挡住重复注入。
        Set<Long> deliveredInRound = new LinkedHashSet<>(ExecutionAttributes.readLongs(
                InputAutomationPolicy.attributes(execution), ExecutionAttributes.DELIVERED_MAIL_IDS));
        if (deliveredInRound.isEmpty()) {
            return items;
        }
        return items.stream()
                .filter(item -> item.getId() == null || !deliveredInRound.contains(item.getId()))
                .toList();
    }

    /**
     * 等待主理人回信的开放异步依赖：本执行登记的请求邮件还没有被回应。
     *
     * <p>这是「等回信」作为邮件通道开放异步依赖的唯一实现点，收尾判定（{@link InputResolver}）
     * 因此一行不用改。判据本体在 {@link EmailService#isAwaitingReply}：请求邮件的
     * {@code await_reply_execution_id} 登记了本执行，且尚无回应。</p>
     *
     * <p><b>查询异常必须向外抛</b>：取信失败的口径是「让整轮失败」，不能静默当成「没在等」——
     * 后者会让正在等回信的执行无答复地正常收尾，之后再也没有东西会叫醒它。</p>
     */
    @Override
    public boolean hasOpenAsyncDependency(Execution execution) {
        Long executionId = ExecutionIdentity.numericOrNull(execution.getId());
        if (executionId == null) {
            // 等待位落在数值列上，非数字执行 id 不可能登记过等待（框架缺省时回落 UUID）。
            return false;
        }
        Collection<Long> deliveredInRound = ExecutionAttributes.readLongs(
                InputAutomationPolicy.attributes(execution), ExecutionAttributes.DELIVERED_MAIL_IDS);
        return emails.isAwaitingReply(executionId, deliveredInRound);
    }

    @Override
    public List<String> formatForModelContext(Execution execution, List<EmailMessageVO> items, InputInjectionStage stage) {
        // 收件对象是角色展示（@agentId / 当前主对话），不是路由身份
        Long recipientRole = ExecutionAttributes.mailboxRoleId(InputAutomationPolicy.attributes(execution));
        return items.stream().map(item -> stage == InputInjectionStage.CONTINUATION
                ? continuationText(item)
                : loopText(item, recipientRole)).toList();
    }

    /**
     * 只登记「本轮已投递」的 id，不写库。
     *
     * <p>写库（回执 + 状态清理）必须与检查点同一事务，见 {@link MailReceiptFlusher}；
     * 在这里独立提交一次会造成「回执已落库、检查点没落库」的永久丢输入窗口。</p>
     */
    @Override
    public void markConsumed(Execution execution, List<EmailMessageVO> items) {
        if (items.isEmpty()) {
            return;
        }
        Set<Long> delivered = new LinkedHashSet<>(ExecutionAttributes.readLongs(
                InputAutomationPolicy.attributes(execution), ExecutionAttributes.DELIVERED_MAIL_IDS));
        List<Long> merged = new ArrayList<>(delivered);
        for (EmailMessageVO item : items) {
            if (item.getId() != null && delivered.add(item.getId())) {
                merged.add(item.getId());
            }
        }
        InputAutomationPolicy.putAttribute(execution, ExecutionAttributes.DELIVERED_MAIL_IDS, List.copyOf(merged));
    }

    /** 循环内话术：发信方带出它的 subSessionId（模型回信就填它），其余措辞与改造前逐字一致。 */
    private String loopText(EmailMessageVO item, Long recipientRoleId) {
        return String.format("""
                @%s (subSessionId %s) 发来协作消息: \n
                %s
                收件对象: @%s \n
                注意事项: 此邮件仅补充背景，不替代当前执行的委派任务。处理或回复邮件后，请继续完成当前委派；仅回复邮件不代表委派完成。
                """, item.getSenderId(), item.getSenderSessionId(), item.getContent(), recipientRoleId);
    }

    /** 跨轮次续跑话术：本地与外部指挥者共用这一份唯一实现，发信方带出 subSessionId。 */
    public static String continuationText(EmailMessageVO item) {
        return "成员 @" + item.getSenderId() + " (subSessionId " + item.getSenderSessionId() + ") 发来消息：\n"
                + item.getContent() + "\n";
    }
}
