package com.summit.dp.workflow.pending;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.application.pending.PendingQueueChanged;
import com.summit.dp.workflow.domain.pending.model.PendingTask;
import com.summit.dp.workflow.domain.pending.model.PendingTaskStatus;
import com.summit.dp.workflow.domain.pending.repo.PendingTaskRepository;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.*;

/**
 * 待发送队列用例的内存替身。
 *
 * <p><b>不模拟事务语义</b>：这里只保证「读写顺序与仓储一致」，同事务失败回滚由真实事务的
 * 用例验证 —— 用内存替身去验事务，等于自己给自己发合格证。</p>
 */
public final class PendingTaskTestSupport {

    private PendingTaskTestSupport() {
    }

    /** 内存仓储：按 sort_order 升序返回，与磁盘实现的 {@code order by sort_order} 对齐。 */
    public static final class InMemoryRepository implements PendingTaskRepository {
        private final Map<Long, PendingTask> rows = new LinkedHashMap<>();
        /** 顺序列只存在于库里（领域模型不带位置），替身自己留一份，重排才有意义。 */
        private final Map<Long, Long> positions = new LinkedHashMap<>();
        private boolean failOnDelete;

        /** 让删除动作失败，用来验证「删任务行必须在新轮次落库同一事务里」。 */
        public void failOnDelete() {
            this.failOnDelete = true;
        }

        public int size() {
            return rows.size();
        }

        @Override
        public void save(PendingTask entity) {
            rows.put(entity.getId(), entity);
            // 与磁盘实现同口径：新行的顺序初值取 id（排在队尾）；已有行不会被 save 挪位。
            positions.putIfAbsent(entity.getId(), entity.getId());
        }

        @Override
        public void delete(PendingTask entity) {
            if (failOnDelete) {
                throw new ClientException("删除待发送任务失败");
            }
            rows.remove(entity.getId());
            positions.remove(entity.getId());
        }

        @Override
        public Optional<PendingTask> findById(Long id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public void updateById(PendingTask entity) {
            rows.put(entity.getId(), entity);
        }

        @Override
        public void update(Collection<PendingTask> list) {
            list.forEach(this::updateById);
        }

        /** 与磁盘实现同口径：显式整笔覆盖，行不在就报错（不静默插一条）。 */
        @Override
        public void updateEditable(PendingTask entity) {
            if (!rows.containsKey(entity.getId())) {
                throw new ClientException("待发送消息不存在或已发送");
            }
            rows.put(entity.getId(), entity);
        }

        @Override
        public IPage<PendingTask> queryByPage(int current, int size) {
            throw new UnsupportedOperationException("测试替身不支持分页");
        }

        @Override
        public List<PendingTask> findBySession(long sessionId) {
            return rows.values().stream()
                    .filter(task -> task.getSessionId() == sessionId)
                    .sorted(Comparator.comparingLong(task -> positions.getOrDefault(task.getId(), task.getId())))
                    .toList();
        }

        @Override
        public void renumber(long sessionId, List<Long> orderedIds) {
            for (int position = 0; position < orderedIds.size(); position++) {
                positions.put(orderedIds.get(position), (long) position);
            }
        }

        @Override
        public Optional<PendingTask> findDispatchableHead(long sessionId) {
            // 与磁盘实现同口径：队头不可派发就整队停摆，不向后跳。
            return findBySession(sessionId).stream()
                    .findFirst()
                    .filter(PendingTask::dispatchable);
        }

        @Override
        public boolean existsBySession(long sessionId) {
            return rows.values().stream().anyMatch(task -> task.getSessionId() == sessionId);
        }

        @Override
        public int countBySession(long sessionId) {
            return (int) rows.values().stream().filter(task -> task.getSessionId() == sessionId).count();
        }

        @Override
        public int countAll() {
            return rows.size();
        }

        @Override
        public List<Long> findDispatchableSessions() {
            return rows.values().stream().filter(PendingTask::dispatchable)
                    .map(PendingTask::getSessionId).distinct().toList();
        }

        @Override
        public int markLegacyAwaitingConfirm() {
            int changed = 0;
            for (PendingTask task : rows.values()) {
                if (task.getStatus() == PendingTaskStatus.PENDING) {
                    task.markAwaitingConfirm(Instant.now());
                    changed++;
                }
            }
            return changed;
        }

        @Override
        public int deleteBySession(long sessionId) {
            List<Long> doomed = rows.values().stream()
                    .filter(task -> task.getSessionId() == sessionId)
                    .map(PendingTask::getId).toList();
            doomed.forEach(id -> {
                rows.remove(id);
                positions.remove(id);
            });
            return doomed.size();
        }
    }

    /** 事件记录器：钉住「每次写成功都必须通知界面回查」。 */
    public static final class RecordingEvents implements ApplicationEventPublisher {
        private final List<PendingQueueChanged> queueChanges = new ArrayList<>();

        public List<PendingQueueChanged> queueChanges() {
            return List.copyOf(queueChanges);
        }

        @Override
        public void publishEvent(Object event) {
            if (event instanceof PendingQueueChanged changed) {
                queueChanges.add(changed);
            }
        }
    }
}
