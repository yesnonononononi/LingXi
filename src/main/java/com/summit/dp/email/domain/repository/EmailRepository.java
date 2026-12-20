package com.summit.dp.email.domain.repository;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.email.domain.model.Email;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Email 领域仓储。
 */
public interface EmailRepository extends RepositoryTemplate<Email, Long> {

    /**
     * 按标识集合批量查询（供应用层 queryIn 使用）。
     */
    Collection<Email> findList(Collection<Long> ids);

    /**
     * 分页查询，支持按收件 Agent / 团队快照过滤（任一为 null 表示不过滤该维度）。
     *
     * <p>收件 Agent 是<b>角色快照</b>的筛选维度（运维视角）。投递与消费不认它，只认
     * {@link #findByBusinessKey(Long, Long)} 的收件会话。</p>
     *
     * @param current          页码（从 1 开始）
     * @param size             页大小
     * @param recipientAgentId 收件 Agent，null 不过滤
     * @param teamId           团队快照，null 不过滤
     * @return 分页结果
     */
    IPage<Email> queryByPage(int current, int size, Long recipientAgentId, Long teamId);

    /**
     * 按邮箱业务键精确查询：{@code workflow_execution_id = ? AND recipient_session_id = ?}。
     *
     * <p>这是投递与消费的唯一入口条件：邮箱属于<b>收件会话</b>（主理人 / 裸根取根会话，子执行取它
     * 所在的子会话），所以同根同 Agent 的多路并行子会话各有一把邮箱，不会互抢。</p>
     *
     * @param workflowExecutionId 协作根会话 ID（列名保持历史命名，语义已是根会话）
     * @param recipientSessionId   收件会话 ID
     * @return 邮箱；任一参数为 null 或无命中返回 {@link Optional#empty()}
     */
    Optional<Email> findByBusinessKey(Long workflowExecutionId, Long recipientSessionId);

    /**
     * 「尚有未消费消息」的邮箱所属会话 id 集合（去重）。
     *
     * <p>启动自检的候选来源之二：有待消费邮件的会话才可能被唤醒，其余历史会话一律不进入候选，
     * 启动开销由此与会话总数脱钩。</p>
     *
     * @return 去重后的会话 id；无候选返回空列表
     */
    List<Long> findPendingMailboxSessionIds();

    /**
     * 按业务键精确查询并加行锁（{@code SELECT ... FOR UPDATE}）。
     *
     * <p>专供「并发首次建箱冲突后的回查」这一条路径：锁定读不依赖隔离级别假设 ——
     * READ COMMITTED（本库默认）下普通 {@code SELECT} 也读得到竞争方刚提交的行，
     * 但隔离级别一旦收紧为可重复读，读快照就会把它挡住，只有当前读才读得到；
     * 统一用锁定读，避免「误判回查失败 → 回滚整次投递」随隔离级别漂移复发。</p>
     *
     * <p>只在这条冲突路径上使用，避免在正常投递路径上引入间隙锁与额外死锁面。</p>
     *
     * @return 邮箱；任一参数为 null 或无命中返回 {@link Optional#empty()}
     */
    Optional<Email> findByBusinessKeyForUpdate(Long workflowExecutionId, Long recipientSessionId);
}
