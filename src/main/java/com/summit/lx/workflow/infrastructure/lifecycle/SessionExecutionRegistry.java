package com.summit.lx.workflow.infrastructure.lifecycle;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.ContextWindow;
import com.summit.core.agent.Execution;
import com.summit.core.runtime.loop.ExecutionControlSignal;
import com.summit.lx.shared.event.ContextWindowChangedEvent;
import com.summit.lx.shared.exception.ClientException;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** 根会话统一持有执行槽；挂起释放运行占用，真正结束才移除登记。 */
@Component
public class SessionExecutionRegistry {
    private final Map<Long, RootExecution> roots = new ConcurrentHashMap<>();
    private final Map<String, ExecutionControlSlot> slots = new ConcurrentHashMap<>();
    /** 当前处于运行中的执行实例；进入 execute 时登记、退出 finally 移除，用于运行期同步窗口变更。 */
    private final Map<String, Execution> activeExecutions = new ConcurrentHashMap<>();
    /** 进程内最近一次由外部请求变更后的上下文窗口预算，用于覆盖登记并发窗口及恢复执行。 */
    private volatile Integer latestContextWindowTokens;

    public void beginRoot(Long rootSessionId, String executionId) {
        Objects.requireNonNull(rootSessionId, "登记运行前必须解析根会话标识");
        Objects.requireNonNull(executionId, "登记运行前必须解析执行标识");
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.computeIfAbsent(rootSessionId, ignored -> new RootExecution());
            throwIf(root.admittedExecutionId != null || hasOpenRoot(rootSessionId, root), "该会话正在执行中");
            root.cancelled = false;
            root.admittedExecutionId = executionId;
            root.admittedSequence = ++root.sequence;
            attach(rootSessionId, rootSessionId, executionId, root);
        }
    }

    public boolean isRootRunning(Long rootSessionId) {
        RootExecution root = roots.get(rootSessionId);
        if (root == null) return false;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            return root.admittedExecutionId != null
                    || rootOwnSlots(rootSessionId, root).anyMatch(ExecutionControlSlot::isRunning);
        }
    }

    /** 自动接续不能清除停止意图，只有用户发起的新一轮可以重新开放受理。 */
    public boolean tryBeginAutomaticRoot(Long rootSessionId, String executionId) {
        Objects.requireNonNull(executionId, "登记运行前必须解析执行标识");
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.computeIfAbsent(rootSessionId, ignored -> new RootExecution());
            if (root.admittedExecutionId != null || root.cancelled || hasOpenRoot(rootSessionId, root)) return false;
            root.admittedExecutionId = executionId;
            root.admittedSequence = ++root.sequence;
            attach(rootSessionId, rootSessionId, executionId, root);
            return true;
        }
    }

    /** 按执行身份释放受理资格，迟到的旧收尾不能释放新一轮。 */
    public void finishRoot(Long rootSessionId, String executionId) {
        if (rootSessionId == null) return;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.get(rootSessionId);
            if (root == null || !Objects.equals(root.admittedExecutionId, executionId)) return;
            root.admittedExecutionId = null;
            ExecutionControlSlot slot = root.controls.get(executionId);
            if (slot != null && (!slot.isCommitted() || slot.isFinished()) && !slot.isRunning()) {
                removeSlot(root, slot);
            }
            removeIfFinished(rootSessionId, root);
        }
    }

    /** 请求已有权威执行 ID，提交前即可把排队窗口纳入取消范围。 */
    public boolean registerPendingChild(Long rootSessionId, Long childSessionId, String executionId,
                                        String parentExecutionId) {
        Objects.requireNonNull(rootSessionId, "子执行必须提供根会话标识");
        Objects.requireNonNull(childSessionId, "子执行必须提供会话标识");
        Objects.requireNonNull(executionId, "子执行必须提供执行标识");
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.computeIfAbsent(rootSessionId, ignored -> new RootExecution());
            ExecutionControlSlot parent = parentExecutionId == null ? null : slots.get(parentExecutionId);
            if (root.cancelled || parentExecutionId != null
                    && (parent == null || parent.isCancelled() || parent.isFinished())) return false;
            ExecutionControlSlot existing = slots.get(executionId);
            if (existing != null && existing.isCancelled()) return false;
            throwIf(root.controls.values().stream().anyMatch(slot -> childSessionId.equals(slot.sessionId())
                    && !executionId.equals(slot.executionId()) && !slot.isFinished()), "该子会话正在执行中");
            attach(rootSessionId, childSessionId, executionId, root);
            return true;
        }
    }

    /** 只认提交前的槽位，排队任务不能在停止或撤销后自行重新登记。 */
    public boolean tryStartChild(String executionId) {
        ExecutionControlSlot slot = slots.get(executionId);
        return slot != null && !slot.isCancelled() && !slot.isFinished();
    }

    public void revokeChild(Long rootSessionId, Long childSessionId, String executionId) {
        unregisterChild(rootSessionId, childSessionId, executionId);
    }

    /** 同一子会话可被再次委派，移除必须限定到这次执行。 */
    public boolean unregisterChild(Long rootSessionId, Long childSessionId, String executionId) {
        if (rootSessionId == null || childSessionId == null) return false;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.get(rootSessionId);
            if (root == null) return false;
            ExecutionControlSlot slot = root.controls.get(executionId);
            if (slot != null && childSessionId.equals(slot.sessionId()) && !slot.isRunning()) removeSlot(root, slot);
            boolean empty = !hasChildren(rootSessionId, root);
            removeIfFinished(rootSessionId, root);
            return empty;
        }
    }

    public boolean hasUnfinishedChildren(Long rootSessionId) {
        if (rootSessionId == null) return false;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.get(rootSessionId);
            return root != null && hasChildren(rootSessionId, root);
        }
    }

    /** 先关闭登记，再在同一临界区标记所有槽位；数据库收尾在锁外完成。 */
    public List<String> cancelRoot(Long rootSessionId) {
        if (rootSessionId == null) return List.of();
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.computeIfAbsent(rootSessionId, ignored -> new RootExecution());
            root.cancelled = true;
            // 停止水位抬到「当时已受理那一轮」：解析窗口里到达的停止因此能盖住它。
            if (root.admittedExecutionId != null) {
                root.stoppedThrough = Math.max(root.stoppedThrough, root.admittedSequence);
            }
            root.controls.values().forEach(ExecutionControlSlot::requireCancel);
            return List.copyOf(root.controls.keySet());
        }
    }

    /**
     * 取消指定子会话的登记槽位，返回仍登记的执行标识。
     *
     * <p>与 {@link #cancelRoot} 同一套纪律（锁内先标记、落库在锁外），只是把范围收窄到一个子会话：
     * 返回集合包含「已受理但尚未建行」的待启动窗口，调用方据此在落库前就把它们一并标记，
     * 排队任务随后 {@code tryStartChild} 时会看到取消标记而不再开跑。</p>
     *
     * <p>不设根级 {@code cancelled} 与停止水位：终止一个子代理不代表用户要停掉根会话，
     * 根还得继续推进其它子代理。</p>
     */
    public List<String> cancelChildren(Long rootSessionId, Long childSessionId) {
        if (rootSessionId == null || childSessionId == null) return List.of();
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.get(rootSessionId);
            if (root == null) return List.of();
            List<String> executionIds = root.controls.values().stream()
                    .filter(slot -> childSessionId.equals(slot.sessionId()) && !slot.isFinished())
                    .map(ExecutionControlSlot::executionId)
                    .toList();
            root.controls.values().stream()
                    .filter(slot -> childSessionId.equals(slot.sessionId()))
                    .forEach(ExecutionControlSlot::requireCancel);
            return executionIds;
        }
    }

    /**
     * 该次受理是否已被停止意图覆盖。
     *
     * <p>判据是<b>受理序号</b>而不是 {@code cancelled} 标记：后者会被下一轮 {@code beginRoot} 清掉
     * （新一轮重新开放受理），于是解析窗口里到达的停止被静默洗掉，用户点了取消却照跑。
     * 序号只增不减，水位只盖住「当时已在受理中的那一轮」，之后的新一轮序号更大、天然放过。</p>
     *
     * @param executionId 受理时占位的执行标识；与当前受理不一致说明问的是另一轮，一律不算被停止
     */
    public boolean isAdmissionStopped(Long rootSessionId, String executionId) {
        if (rootSessionId == null || executionId == null) return false;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.get(rootSessionId);
            return root != null
                    && executionId.equals(root.admittedExecutionId)
                    && root.stoppedThrough >= root.admittedSequence;
        }
    }

    public boolean isCancelled(Long rootSessionId) {
        if (rootSessionId == null) return false;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.get(rootSessionId);
            return root != null && root.cancelled;
        }
    }

    public boolean isExecutionCancelled(String executionId) {
        ExecutionControlSlot slot = executionId == null ? null : slots.get(executionId);
        return slot != null && slot.isCancelled();
    }

    /** 冷启动恢复和已提交检查点共用登记口，不从运行线程推测执行关系。 */
    public void restoreExecution(Long rootSessionId, Long sessionId, String executionId) {
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.computeIfAbsent(rootSessionId, ignored -> new RootExecution());
            attach(rootSessionId, sessionId, executionId, root).record(false);
        }
    }

    public void recordExecution(Long rootSessionId, Long sessionId, String executionId, boolean finished) {
        if (rootSessionId == null || sessionId == null) return;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.computeIfAbsent(rootSessionId, ignored -> new RootExecution());
            ExecutionControlSlot slot = attach(rootSessionId, sessionId, executionId, root);
            slot.record(finished);
            detachSettledSlot(root, slot);
            removeIfFinished(rootSessionId, root);
        }
    }

    public ExecutionControlSignal acquire(String executionId) {
        return slots.computeIfAbsent(executionId, ExecutionControlSlot::new).acquire();
    }

    public boolean release(ExecutionControlSignal signal) {
        ExecutionControlSlot slot = slots.get(signal.getExecutionId());
        if (slot == null || !slot.release(signal)) return false;
        cleanupAfterRelease(slot);
        return true;
    }

    /** 线程退出兜底：清理未被框架 unregister 释放的运行占用，避免后续取消误判为仍在运行。 */
    public boolean forceRelease(String executionId) {
        if (executionId == null) return false;
        ExecutionControlSlot slot = slots.get(executionId);
        if (slot == null || slot.forceRelease() == null) return false;
        cleanupAfterRelease(slot);
        return true;
    }

    private void cleanupAfterRelease(ExecutionControlSlot slot) {
        Long rootSessionId = slot.rootSessionId();
        if (rootSessionId == null) {
            if (slot.isFinished()) slots.remove(slot.executionId(), slot);
            return;
        }
        // 释放占用不证明检查点已提交，首次保存失败仍须允许受理入口撤销槽位。
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            RootExecution root = roots.get(rootSessionId);
            if (root != null) {
                detachSettledSlot(root, slot);
                removeIfFinished(rootSessionId, root);
            }
        }
    }

    public boolean isActive(String executionId) {
        ExecutionControlSlot slot = slots.get(executionId);
        return slot != null && slot.isRunning();
    }

    /**
     * 该执行在当前进程里是否仍有登记。
     *
     * <p>冷启动之后登记表是空的，一律返回 {@code false} —— 调用方只能把它当「无从判断」。</p>
     */
    public boolean isRegistered(String executionId) {
        return executionId != null && slots.containsKey(executionId);
    }

    /**
     * 已登记槽位的根会话归属；未登记返回 {@code null}。
     *
     * <p>状态落库后的登记口优先用它拿根会话，省掉一次按会话反查；拿不到再退回会话树解析。</p>
     */
    public Long registeredRootSessionOf(String executionId) {
        ExecutionControlSlot slot = executionId == null ? null : slots.get(executionId);
        return slot == null ? null : slot.rootSessionId();
    }

    /**
     * 投递归属的存活口径：<b>未结束即算持有者</b>。
     *
     * <p>运行中与挂起都算活（挂起期间没有检查点提交，恢复后会继续确认交付）；
     * 已结束、已取消、未登记都算已消失。与 {@link #isActive} 的区别就在「挂起」这一档。</p>
     */
    public boolean isHolderAlive(String executionId) {
        ExecutionControlSlot slot = executionId == null ? null : slots.get(executionId);
        return slot != null && !slot.isFinished() && !slot.isCancelled();
    }

    public boolean requireSuspend(String executionId) {
        ExecutionControlSlot slot = slots.get(executionId);
        return slot != null && slot.requireSuspend();
    }

    public boolean isSuspendRequired(String executionId) {
        ExecutionControlSlot slot = slots.get(executionId);
        return slot != null && slot.isSuspendRequired();
    }

    public boolean requireCancel(String executionId) {
        ExecutionControlSlot slot = slots.get(executionId);
        if (slot == null) return false;
        slot.requireCancel();
        return slot.isRunning();
    }

    /** 登记正在运行中的执行实例；若本进程已有新窗口预算，先同步一次以避免并发遗漏或恢复旧快照。 */
    public void bindActiveExecution(Execution execution) {
        if (execution == null || execution.getId() == null) return;
        activeExecutions.put(execution.getId(), execution);
        Integer latest = this.latestContextWindowTokens;
        if (latest != null) {
            applyContextWindow(execution, latest);
        }
    }

    /** 退出运行循环时移除活跃执行登记；按实例精确移除，避免迟到收尾摘掉新一轮引用。 */
    public void unbindActiveExecution(Execution execution) {
        if (execution == null || execution.getId() == null) return;
        activeExecutions.remove(execution.getId(), execution);
    }

    /** 监听全局上下文窗口档位变更，实时刷新所有运行中执行的内存窗口，供下个检查点生效。 */
    @EventListener
    public void onContextWindowChanged(ContextWindowChangedEvent event) {
        if (event == null || event.inputTokens() <= 0) return;
        updateActiveContextWindow(event.inputTokens());
    }

    /** 将所有运行中执行的输入 token 预算更新为新值，保留各自的压缩阈值与摘要尝试次数。 */
    public void updateActiveContextWindow(int inputTokens) {
        if (inputTokens <= 0) return;
        this.latestContextWindowTokens = inputTokens;
        for (Execution execution : activeExecutions.values()) {
            applyContextWindow(execution, inputTokens);
        }
    }

    private static void applyContextWindow(Execution execution, int inputTokens) {
        AgentRequest request = execution.getAgentRequest();
        ContextSpec spec = request.getContextSpec();
        ContextWindow current = spec.effectiveContextWindow();
        if (current.inputTokens() != inputTokens) {
            spec.setContextWindow(current.toBuilder().inputTokens(inputTokens).build());
        }
    }

    /** 数据库已确认终态，批量补齐读到的旧摘要不能继续占着槽位。 */
    public void forgetFinishedExecution(String executionId) {
        ExecutionControlSlot slot = slots.get(executionId);
        if (slot == null || slot.isRunning()) return;
        Long rootSessionId = slot.rootSessionId();
        if (rootSessionId == null) {
            slots.remove(executionId, slot);
            return;
        }
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            if (slot.isRunning()) return;
            // 根条目可能已被回收（终结槽位早从根视图摘掉），此时也必须把槽位本身清掉。
            RootExecution root = roots.get(rootSessionId);
            if (root != null) {
                root.controls.remove(executionId, slot);
                removeIfFinished(rootSessionId, root);
            }
            slots.remove(executionId, slot);
        }
    }

    private ExecutionControlSlot attach(Long rootSessionId, Long sessionId, String executionId, RootExecution root) {
        Objects.requireNonNull(executionId, "登记运行前必须解析执行标识");
        ExecutionControlSlot slot = slots.computeIfAbsent(executionId, ExecutionControlSlot::new);
        slot.attach(rootSessionId, sessionId);
        if (root.cancelled) slot.requireCancel();
        root.controls.put(executionId, slot);
        return slot;
    }

    /**
     * 根视图里属于「根会话自身」的槽位（排除子执行）。
     *
     * <p>过滤口径只写这一处：{@link #isRootRunning} 与 {@link #hasOpenRoot} 判的是同一批槽位的
     * 不同档位，抄两遍过滤表达式就是给「改一处漏一处」留门。</p>
     */
    private Stream<ExecutionControlSlot> rootOwnSlots(Long rootSessionId, RootExecution root) {
        return root.controls.values().stream().filter(slot -> rootSessionId.equals(slot.sessionId()));
    }

    /**
     * {@code beginRoot} 的占坑判据：根槽位未终结即算占用（含挂起）。
     *
     * <p>比 {@link #isRootRunning} 严格一档：后者只算「正在运行」，用于受理准入的快速内存判定；
     * 这里要防止的是「上一次根执行还没收尾就开出第二次」，挂起同样占坑。</p>
     */
    private boolean hasOpenRoot(Long rootSessionId, RootExecution root) {
        return rootOwnSlots(rootSessionId, root).anyMatch(slot -> !slot.isFinished());
    }

    /**
     * 还有没有未结束的子执行。
     *
     * <p>根视图的不变量是「只留未终结的子槽位」，判据只此一处：已终结的子槽位在
     * {@link #recordExecution} 与释放运行占用时从 {@code root.controls} 摘掉，
     * 因此这里不必再判断结束标记。</p>
     */
    private boolean hasChildren(Long rootSessionId, RootExecution root) {
        return root.controls.values().stream().anyMatch(slot -> !rootSessionId.equals(slot.sessionId()));
    }

    private void removeSlot(RootExecution root, ExecutionControlSlot slot) {
        root.controls.remove(slot.executionId(), slot);
        slots.remove(slot.executionId(), slot);
    }

    /**
     * 把已终结且无运行占用的槽位从根视图摘掉。
     *
     * <p>终态之后仍会提交检查点（如失败执行的待处理输入复查），提交后的终态登记若把已终结子执行
     * 留在 {@code root.controls}，根会永久判定仍有未完成子执行。这里只摘根视图、不销毁槽位：
     * 「本进程知道这个执行」是邮件接管的凭据，槽位回收由 {@link #forgetFinishedExecution} 负责。</p>
     *
     * <p>当前受理的根执行要留到 {@code finishRoot}：那一轮是「刚终结、还没收尾」的过渡窗口，
     * 提前摘掉会让取消与邮件接管在这段窗口里看不到它。</p>
     */
    private void detachSettledSlot(RootExecution root, ExecutionControlSlot slot) {
        if (slot.isFinished() && !slot.isRunning()
                && !slot.executionId().equals(root.admittedExecutionId)) {
            root.controls.remove(slot.executionId(), slot);
        }
    }

    private void removeIfFinished(Long rootSessionId, RootExecution root) {
        if (root.admittedExecutionId == null && !root.cancelled && root.controls.isEmpty()) {
            roots.remove(rootSessionId, root);
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    private static final class RootExecution {
        private String admittedExecutionId;
        /** 当前受理那一轮的序号；与 {@code admittedExecutionId} 同生同灭。 */
        private long admittedSequence;
        /** 根会话受理计数器，只增不减：新一轮永远拿到更大的号。 */
        private long sequence;
        /** 停止水位：用户点过停止的最后一轮序号。永不重置，靠序号递增自然过期。 */
        private long stoppedThrough;
        private boolean cancelled;
        private final Map<String, ExecutionControlSlot> controls = new LinkedHashMap<>();
    }
}
