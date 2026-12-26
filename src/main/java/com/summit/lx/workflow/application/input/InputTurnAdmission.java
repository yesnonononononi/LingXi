package com.summit.lx.workflow.application.input;

import com.summit.core.agent.Execution;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.email.application.vo.EmailMessageVO;
import com.summit.lx.email.domain.repository.EmailMessageReceiptRepository;
import com.summit.lx.email.domain.repository.EmailMessageRepository;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.workflow.application.chat.PreparedChatExecutor;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * 新轮与已投递邮件回执一起提交，重复检查不能创建第二轮。
 *
 * <h2>事务边界（本条是完成态跨轮的正确性核心）</h2>
 *
 * <p>两件事必须在<b>同一个事务</b>里：创建新执行、把这一批邮件的回执落库。
 * 分开提交会出现「轮次建好了但回执没写」—— 下一轮把同一批邮件再注入一次。</p>
 *
 * <p>本地执行由 {@code LocalExecutionRepository#save} 的 flush 在本次事务内补写回执；
 * 外部 ACP 指挥者不落框架检查点，由 {@link #admitExternal} 在同一事务里以随批次回流的认领归属
 * 直接确认交付回执并清理展示态。</p>
 *
 * <h2>顺序不可调换</h2>
 *
 * <p>所有属性/上下文就绪动作必须早于任何一次 {@code save}：检查点一旦落库就是持久事实，
 * 之后补写属性只能靠「下一次保存碰巧发生」来兜底。上一版正是先 {@code save(admitted)}
 * 后搬游标，新执行的检查点里没有游标，于是每轮都把历史邮件重放一遍。</p>
 *
 * <p>幂等由两道判据共同保证：进入时 {@code findByCommandId} 判重（同一批输入只建一轮），
 * 以及回执表本身（同一封邮件只被认领一次）。因此重复调用 {@code admit} 只会返回
 * {@code null}，不会再建一轮。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InputTurnAdmission {
    private final PreparedChatExecutor executor;
    private final ChatTurnRepository turns;
    private final ObjectProvider<ExecutionRepository> executions;
    private final MailInputChannel mailChannel;
    private final EmailMessageReceiptRepository receipts;
    private final EmailMessageRepository messages;

    @Transactional
    public RuntimeContext admit(RuntimeContext context, Execution previous, String commandId,
                                List<EmailMessageVO> mail) {
        if (turns.findByCommandId(commandId).isPresent()) return null;
        RuntimeContext admitted = executor.admit(context, commandId);
        // 属性就绪必须在保存之前：新轮次的自动接续计数要随这份检查点一起落库。
        InputAutomationPolicy.putAttribute(admitted.execution(), InputAutomationPolicy.AUTO_ROUNDS,
                InputAutomationPolicy.autoRounds(previous) + 1);
        // 登记「本批已投递」：回执由保存路径在同一事务里落库，这里不独立提交。
        // 也不再需要「回滚时恢复内存属性」的补偿 —— 权威事实在库里，内存里没有可被半途弄脏的事实。
        mailChannel.markConsumed(previous, mail);
        executions.getObject().save(admitted.execution());
        if (!mail.isEmpty()) {
            // 旧执行的回执清单必须落库：否则下一轮会把同一批再注入一次。
            executions.getObject().save(previous);
        }
        return admitted;
    }

    /**
     * 外部 ACP 指挥者自动续跑受理：在同一事务内创建新轮与确认邮件交付回执。
     *
     * <p>回执归属直接取 {@link MailInputChannel.ClaimedMail#claimExecutionId()}（认领阶段写进回执行的那个执行 ID），
     * 不接受第二个入参：归属条件（{@code claim_execution_id = ?}）与认领天然同源。</p>
     */
    @Transactional
    public RuntimeContext admitExternal(RuntimeContext context, MailInputChannel.ClaimedMail mail,
                                        String commandId, long sessionId) {
        if (turns.findByCommandId(commandId).isPresent()) {
            return null;
        }
        RuntimeContext admitted = executor.admit(context, commandId);
        if (!mail.isEmpty()) {
            String claimExecutionId = mail.claimExecutionId();
            List<Long> mailIds = mail.items().stream().map(EmailMessageVO::getId).toList();
            Set<Long> confirmed = receipts.markDelivered(mailIds, claimExecutionId, sessionId, Instant.now());
            if (confirmed.size() < mailIds.size()) {
                log.error("外部指挥者邮件回执归属冲突，部分邮件未确认交付: claimExecutionId={}, expected={}, confirmed={}",
                        claimExecutionId, mailIds, confirmed);
            }
            if (!confirmed.isEmpty()) {
                try {
                    messages.consumeByIds(confirmed);
                } catch (RuntimeException failure) {
                    log.warn("外部指挥者邮件展示态清理失败，回执不受影响: claimExecutionId={}, count={}, error={}",
                            claimExecutionId, confirmed.size(), failure.toString());
                }
            }
        }
        return admitted;
    }
}
