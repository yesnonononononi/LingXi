package com.summit.dp.session.application.service;

import com.summit.core.conversation.message.Message;
import com.summit.dp.session.application.port.SessionContextInflightStore;
import com.summit.dp.session.application.port.SessionContextStore;
import com.summit.dp.session.domain.model.SessionContext;
import com.summit.dp.session.domain.repo.SessionContextRepository;
import com.summit.dp.shared.persistence.TransactionRetryTemplate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 会话的模型推理上下文：正文写 JSONL 文件，库内只留正文标识。
 *
 * <p>与对话记录无关：压缩只重写这份上下文，不动 {@code session_message} 里的一行。</p>
 */
@Service
@Slf4j
public class ModelContextService {

    /** 重试器动作名，只用于日志与指标区分。 */
    private static final String RETRY_OPERATION = "替换会话模型上下文";

    private final SessionContextRepository repository;
    private final SessionContextStore store;
    /** 运行中 WAL 存储端口；直接 {@code new} 的老用例缺省为 {@code null}。 */
    private final SessionContextInflightStore inflightStore;

    /** 预建重试器：构造期建一次、之后是 final 读；每次重试都是一个全新事务。 */
    private final TransactionRetryTemplate replaceRetry;

    /** 同会话替换锁的固定分桶（按会话标识哈希取模），不随会话数量增长。 */
    private final Object[] replaceLocks = createReplaceLocks();

    private static Object[] createReplaceLocks() {
        Object[] locks = new Object[64];
        for (int index = 0; index < locks.length; index++) {
            locks[index] = new Object();
        }
        return locks;
    }

    /**
     * @param repository   上下文仓储
     * @param store        正文存储端口
     * @param transactions 事务管理器；可为 {@code null}（直接 new 的用例没有事务基础设施，只跑一次）
     */
    public ModelContextService(SessionContextRepository repository, SessionContextStore store,
                               ObjectProvider<PlatformTransactionManager> transactions) {
        this(repository, store, transactions, null);
    }

    /** 生产构造器：注入可选的运行中上下文 WAL 存储端口，权威提交后自动清理对应会话 WAL。 */
    @Autowired
    public ModelContextService(SessionContextRepository repository, SessionContextStore store,
                               ObjectProvider<PlatformTransactionManager> transactions,
                               ObjectProvider<SessionContextInflightStore> inflightStore) {
        this.repository = repository;
        this.store = store;
        this.inflightStore = inflightStore == null ? null : inflightStore.getIfAvailable();
        this.replaceRetry = new TransactionRetryTemplate(transactions == null ? null : transactions.getIfAvailable(),
                RETRY_OPERATION);
    }

    /**
     * 读取当前上下文。
     *
     * @return 行不存在返回 {@code Optional.empty()}；行存在但正文标识为空（历史行尚未迁移）同样返回空，
     *         由调用方按「没有历史」起跑
     */
    public Optional<List<Message>> find(Long sessionId) {
        if (sessionId == null) {
            return Optional.empty();
        }
        Optional<SessionContext> summary = repository.findSummary(sessionId);
        if (summary.isEmpty()) {
            return Optional.empty();
        }
        SessionContext context = summary.get();
        if (context.getSnapshotFile() == null || context.getSnapshotFile().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(store.read(sessionId, context.getSnapshotFile()));
    }

    /**
     * 替换整份上下文。
     *
     * <p><b>顺序不能反</b>：先落盘拿到新正文标识，再在事务里换引用。反过来会留下「引用指向不存在的文件」
     * 的窗口，而这份上下文正是下一轮模型调用的输入。</p>
     *
     * <p><b>为什么每次都是新文件</b>：多数调用点本身就跑在外层事务里（回滚、审批落定、决策落库），
     * 恒定文件名一旦回滚就会变成「库内引用旧、磁盘内容新」。换新标识后旧文件仍是权威内容，
     * 新文件按事务结果回收：提交后删旧份，回滚后删新份。</p>
     */
    public void replace(Long sessionId, List<Message> messages) {
        if (sessionId == null) {
            throw new IllegalArgumentException("会话 ID 不能为空");
        }
        if (messages == null) {
            throw new IllegalArgumentException("模型上下文不能为空: sessionId=" + sessionId);
        }
        // 同一会话的替换必须串行。决策线程与恢复线程会同时对同一会话写上下文，
        // 而「写新文件 → 读摘要换引用 → 删旧份」不是原子的：
        // 交错时会算出过期的 previous，把另一边刚被引用的文件删掉，
        // 之后读上下文就撞上「库里引用存在但文件没了」。锁只按会话分桶，不做全局串行。
        synchronized (replaceLockFor(sessionId)) {
            // 落盘放在事务与重试之外：重试只重放「读摘要 → 换引用」，不重复写文件。
            String bodyId = store.write(sessionId, messages);
            String previous;
            try {
                previous = replaceRetry.execute(() -> upsert(sessionId, bodyId));
            } catch (RuntimeException failure) {
                // 库内引用没换成，这份新文件永远不会被读到，当场删掉。
                store.delete(sessionId, bodyId);
                throw failure;
            }
            scheduleCleanup(sessionId, bodyId, previous);
        }
    }
    /**
     * 事务外预写正文，返回待绑定的正文标识，配合 {@link #attachStaged} 使用。
     *
     * <p>为什么把落盘单独拆出来：调用方常常已经在一个批量插入的事务里（会话分叉一次写几百行），
     * 让 JSONL 写盘 + fsync + 原子改名夹在两次插入之间，会把数据库写锁的持有时长放大到磁盘 IO 级别。</p>
     *
     * <p>预写出来的文件在没人绑定、或绑定它的 {@link #attachStaged} 失败时，由 {@link #discardStaged}
     * 或事务回滚回调回收。</p>
     */
    public String stage(Long sessionId, List<Message> messages) {
        if (sessionId == null) {
            throw new IllegalArgumentException("会话 ID 不能为空");
        }
        if (messages == null || messages.isEmpty()) {
            throw new IllegalArgumentException("模型上下文不能为空: sessionId=" + sessionId);
        }
        return store.write(sessionId, messages);
    }

    /**
     * 在调用方事务内绑定 {@link #stage} 预写好的正文：只换库内引用，不碰磁盘写。
     *
     * <p>回滚时删掉这份没人引用的文件，提交后回收被替换的旧份 —— 与 {@link #replace} 同一口径，
     * 区别只在于正文已经落盘。</p>
     */
    public void attachStaged(Long sessionId, String bodyId) {
        if (sessionId == null || bodyId == null || bodyId.isBlank()) {
            throw new IllegalArgumentException("待绑定的上下文正文标识不能为空");
        }
        synchronized (replaceLockFor(sessionId)) {
            String previous;
            try {
                previous = replaceRetry.execute(() -> upsert(sessionId, bodyId));
            } catch (RuntimeException failure) {
                // 引用没换成，这份预写文件永远不会被读到。
                store.delete(sessionId, bodyId);
                throw failure;
            }
            scheduleCleanup(sessionId, bodyId, previous);
        }
    }

    /** 丢弃预写但没绑定的正文（调用方在事务开始前就失败了）。文件可能已随回滚被删，删除本身幂等。 */
    public void discardStaged(Long sessionId, String bodyId) {
        if (sessionId == null || bodyId == null || bodyId.isBlank()) {
            return;
        }
        store.delete(sessionId, bodyId);
    }

    /** 按会话标识分桶的替换锁：桶数固定，不会随会话数量增长。 */
    private Object replaceLockFor(Long sessionId) {
        return replaceLocks[(int) Math.floorMod(sessionId.hashCode(), replaceLocks.length)];
    }

    /**
     * 换引用：命中就改，没命中就建第一行。
     *
     * <p>用轻量摘要判命中，绝不读旧正文 —— 替换是覆盖写，旧正文既不用来合并也不用来校验。</p>
     *
     * @return 被替换掉的旧正文标识，可空
     */
    private String upsert(Long sessionId, String bodyId) {
        Optional<SessionContext> summary = repository.findSummary(sessionId);
        SessionContext context = summary.orElseGet(() -> SessionContext.create(sessionId));
        String previous = context.getSnapshotFile();
        context.changeSnapshot(bodyId);
        if (summary.isPresent()) {
            repository.updateById(context);
        } else {
            repository.save(context);
        }
        return previous;
    }

    /**
     * 按事务结果回收文件：提交后删旧份，回滚后删本次新份。
     *
     * <p>没有活动事务（直接 new 的用例、或事务基础设施缺省）时同步删旧份 —— 此时 upsert 已经生效。</p>
     */
    private void scheduleCleanup(Long sessionId, String bodyId, String previous) {
        boolean hasPrevious = previous != null && !previous.isBlank() && !Objects.equals(previous, bodyId);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            if (hasPrevious) {
                store.delete(sessionId, previous);
            }
            clearInflight(sessionId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                if (hasPrevious) {
                    store.delete(sessionId, previous);
                }
                clearInflight(sessionId);
            }

            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    // 回滚了：本次新文件没有任何引用，留着就是垃圾。
                    store.delete(sessionId, bodyId);
                }
            }
        });
    }

    /** 权威正文已提交后清理运行中 WAL；清理失败只记告警，绝不反噬已提交事务。 */
    private void clearInflight(long sessionId) {
        if (inflightStore == null) {
            return;
        }
        try {
            inflightStore.deleteAllForSession(sessionId);
        } catch (RuntimeException failure) {
            log.warn("清理会话运行中上下文 WAL 失败，留待后续清理: sessionId={}, error={}",
                    sessionId, failure.toString());
        }
    }

    /** 会话树删除：先删库行，提交后再删文件（库是权威，文件删不掉只是垃圾）。 */
    @Transactional
    public void deleteBySessionIds(List<Long> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return;
        }
        repository.batchDeleteBySessionIds(sessionIds);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            store.deleteSessions(sessionIds);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                store.deleteSessions(sessionIds);
            }
        });
    }

}
